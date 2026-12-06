// Stage 4 node tree (spec 3.6, 6): one walker serves the client view (analyzeV2, mirrored by the Kotlin
// decoder through the layouts-v2 corpus) and the authoring check (validateLayoutV2).
import {
    actionError, badSection, gated, httpsImage, ID, instant, int, knownSource, MAX_BYTES, MAX_DEPTH, MAX_NODES, MAX_SECTIONS, obj, shapeOk, TYPES,
} from './validate';

export const MAX_CHILDREN = 50;
const V1_BOUND = TYPES.filter((t) => t !== 'banner'); // source-bound v1 shapes
const CONTAINERS = ['shelf', 'box', 'row', 'column'];
const NEW_TYPES = ['shelf', 'tile', 'wide_card', 'hero', 'chip', 'text_block', 'banner', 'chips', 'spun_card', 'box', 'row', 'column', 'text', 'image', 'spacer', 'button'];
const ITEM_TYPES = ['tile', 'wide_card']; // what a source-bound shelf may draw its items as
// Required data field per type (strings, <= 500 chars; titles <= 120).
const REQUIRED: Record<string, string> = { tile: 'title', wide_card: 'title', hero: 'title', chip: 'label', text_block: 'body', banner: 'title', text: 'text', image: 'url', button: 'label' };
const IMAGE_KEYS = ['image', 'url'];

// Style tokens by name only (renderer visual spec section 1, 34 tokens). Unknown token or key = renderer default; never raw hex or dp.
export const TOKENS: Record<string, string[]> = {
    text: ['display', 'title.lg', 'title.md', 'body', 'caption', 'label'],
    weight: ['semibold', 'bold'],
    color: ['on_surface', 'muted', 'accent'],
    surface: ['plain', 'glass.thin', 'glass', 'glass.raised'],
    padding: ['xs', 's', 'm', 'l', 'xl'],
    gap: ['xs', 's', 'm', 'l', 'xl'],
    size: ['xs', 's', 'm', 'l', 'xl', 'thumb', 'art', 'cover', 'fill'], // spacing (spacer) and image sizes
    corner: ['card', 'art', 'pill', 'none'],
    aspect: ['1_1'],
    align: ['start', 'center', 'end'],
    max_lines: ['1', '2', '3', '4', '5', '6'],
    kind: ['pill', 'text'],
};
const LAYOUTS = ['row', 'grid2', 'list'];

export type Analysis = {
    rejected: boolean;
    surviving: string[]; // node paths: ids joined by "/"
    image_omitted: string[];
    style_dropped: string[]; // "<path>:<key>"
    no_action: string[]; // node renders, not clickable
    problems: string[]; // dropped nodes and other client-visible faults, for authors
    authoring: string[]; // authoring-only complaints
};

// A surviving node as the card rules see it: valid style tokens only, surviving children only.
type Kept = { type: string; style: Record<string, string>; text: boolean; kids: Kept[] };
type Ctx = { app: number; now: number; all: boolean; nodes: number; res: Analysis; kept: Map<string, Kept> };
const SHELF_ONLY = ['wide_card', 'chip']; // chip and wide_card only make sense as a shelf's direct child
const PRIMITIVE_ROOTS = ['box', 'row', 'column'];

/**
 * Structure limits of a primitive card (visual spec 3.2), on the surviving tree; mirrored by Kotlin `CardRules`.
 * A card that breaks one is dropped whole. Null = fine, and every non-primitive root is fine.
 */
export function cardProblem(root: Kept): string | null {
    if (!PRIMITIVE_ROOTS.includes(root.type)) return null;
    let pills = 0, images = 0, text = false, found: string | null = null;
    const walk = (n: Kept, depth: number) => {
        if (found) return;
        if (depth > 4) { found = 'deeper than 4 levels'; return; }
        if (depth > 0 && n.style.surface !== undefined) { found = 'surface below the root'; return; }
        if (n.type === 'button' && (n.style.kind ?? 'pill') === 'pill') pills++;
        if (n.type === 'image') images++;
        if (n.type === 'text' && n.text) text = true;
        const max = n.type === 'shelf' ? 20 : 12;
        if (n.kids.length > max) { found = `more than ${max} children`; return; }
        n.kids.forEach((c) => walk(c, depth + 1));
    };
    walk(root, 0);
    return found ?? (pills > 1 ? 'more than 1 pill button' : images > 2 ? 'more than 2 images' : !text ? 'no text' : null);
}

type Mark = [number, number, number, number, number];
const mark = (ctx: Ctx): Mark => [ctx.res.surviving.length, ctx.res.image_omitted.length, ctx.res.style_dropped.length, ctx.res.no_action.length, ctx.nodes];
/** Undo everything reported and counted since `m`, and forget the kept tree under `path`. */
function rollback(ctx: Ctx, m: Mark, path: string): void {
    const r = ctx.res;
    r.surviving.length = m[0]; r.image_omitted.length = m[1]; r.style_dropped.length = m[2]; r.no_action.length = m[3]; ctx.nodes = m[4];
    for (const k of [...ctx.kept.keys()]) if (k === path || k.startsWith(`${path}/`)) ctx.kept.delete(k);
}

function node(n: unknown, parent: string, depth: number, top: boolean, ctx: Ctx, at: string, parentType?: string): void {
    const { res } = ctx;
    if (!obj(n)) return void res.problems.push(`${at}: not an object`);
    if (typeof n.id !== 'string' || !ID.test(n.id)) return void res.problems.push(`${at}: bad id`);
    const path = parent ? `${parent}/${n.id}` : n.id;
    const bad = (why: string) => void res.problems.push(`${path}: ${why}`);
    const type = n.type;
    if (typeof type !== 'string') return bad('bad type');
    const v1 = top && V1_BOUND.includes(type);
    if (!v1 && !NEW_TYPES.includes(type)) return bad(`unknown type ${type}`);
    for (const k of ['min_app', 'max_app']) if (n[k] !== undefined && !int(n[k], 1)) return bad(`bad ${k}`);
    for (const k of ['start', 'end']) if (n[k] !== undefined && !instant(n[k])) return bad(`bad ${k}`);
    if (!ctx.all && gated(n, ctx.app, ctx.now)) return;
    if (SHELF_ONLY.includes(type) && parentType !== 'shelf') return bad(`${type} only inside a shelf`);
    if (top && !V1_BOUND.includes(type) && n.min_app === undefined) res.authoring.push(`${path}: ${type} needs min_app`);
    if (depth > MAX_DEPTH) return bad(`deeper than ${MAX_DEPTH}`);

    if (v1) { // today's source-bound shapes, v1 rules
        const b = badSection(n);
        if (b) return bad(b);
        if (!knownSource(n.source as string) || !shapeOk(type, n.source as string)) return bad('unknown source or shape');
    } else {
        if (n.title !== undefined && !(typeof n.title === 'string' && n.title.length <= 120)) return bad('bad title');
        if (n.min_items !== undefined && !int(n.min_items, 1, 50)) return bad('bad min_items');
        if (n.source !== undefined && !(typeof n.source === 'string' && n.source.length <= 40)) return bad('bad source');
        if (n.action !== undefined && !(typeof n.action === 'string' && n.action.startsWith('juke://') && n.action.length <= 1000)) return bad('bad action');
        if (n.params !== undefined) {
            if (!obj(n.params)) return bad('bad params');
            for (const [k, v] of Object.entries(n.params)) if (!['string', 'number', 'boolean'].includes(typeof v)) return bad(`bad params.${k}`);
        }
        if (n.style !== undefined && !obj(n.style)) return bad('bad style');
        const d = n.data;
        if (d !== undefined && !obj(d)) return bad('bad data');
        for (const [k, v] of Object.entries(d ?? {})) if (!(['string', 'number', 'boolean'].includes(typeof v) && String(v).length <= 500)) return bad(`bad data.${k}`);
        const need = REQUIRED[type];
        if (need && !(typeof (d as any)?.[need] === 'string' && (d as any)[need])) return bad(`data.${need} required`);
        if (typeof (d as any)?.title === 'string' && (d as any).title.length > 120) return bad('data.title too long');
        if (type === 'hero' && !httpsImage((d as any)?.image)) return bad('hero needs an image on an allowed host');
        const kids = n.children;
        if (kids !== undefined && !Array.isArray(kids)) return bad('bad children');
        if (kids && !CONTAINERS.includes(type)) return bad(`${type} cannot have children`);
        if (type === 'shelf') {
            if ((n.source === undefined) === (kids === undefined)) return bad('shelf needs exactly one of source or children');
            if (typeof n.source === 'string' && (n.source === 'ytm_moods' || !knownSource(n.source))) return bad(`unknown source ${n.source}`);
            const item = (n.params as any)?.item;
            if (item !== undefined && !ITEM_TYPES.includes(item)) return bad(`unknown params.item ${item}`);
            if ((n.params as any)?.layout !== undefined && !LAYOUTS.includes((n.params as any).layout)) res.authoring.push(`${path}: unknown params.layout`);
        }
        if (type === 'chips' && n.source !== 'ytm_moods') return bad('chips needs source ytm_moods');
    }

    const own = mark(ctx);
    if (++ctx.nodes > MAX_NODES) return;
    res.surviving.push(path);

    // Per-node defaults, never fatal
    const kept: Kept = { type, style: {}, text: typeof (n.data as any)?.text === 'string' && (n.data as any).text.trim() !== '', kids: [] };
    ctx.kept.set(path, kept);
    if (!v1) {
        for (const [k, v] of Object.entries((n.style as object) ?? {})) {
            if (!(k in TOKENS)) { res.authoring.push(`${path}: unknown style key ${k}`); continue; }
            if (!TOKENS[k].includes(v as string)) { res.style_dropped.push(`${path}:${k}`); res.authoring.push(`${path}: style.${k} token ${JSON.stringify(v)} is not in the vocabulary`); continue; }
            if (k === 'text' && v === 'display') { res.style_dropped.push(`${path}:${k}`); res.authoring.push(`${path}: style.text display is reserved for the Home greeting`); continue; }
            kept.style[k] = v as string;
        }
        for (const k of IMAGE_KEYS) {
            const u = (n.data as any)?.[k];
            if (u !== undefined && !(k === 'url' && type !== 'image') && !httpsImage(u)) res.image_omitted.push(path);
        }
        if (typeof n.action === 'string') {
            const e = actionError(n.action);
            if (e) { res.no_action.push(path); res.authoring.push(`${path}: action: ${e}`); }
        }
    }
    if (Array.isArray(n.children) && !v1) {
        if (n.children.length > MAX_CHILDREN) res.authoring.push(`${path}: more than ${MAX_CHILDREN} children`);
        const seen = new Set<string>();
        n.children.slice(0, MAX_CHILDREN).forEach((c, i) => {
            const cid = obj(c) ? c.id : undefined;
            if (typeof cid === 'string' && seen.has(cid)) return void res.problems.push(`${path}/${cid}: duplicate id`);
            const before = mark(ctx);
            node(c, path, depth + 1, false, ctx, `${path}[${i}]`, type);
            const ck = typeof cid === 'string' ? ctx.kept.get(`${path}/${cid}`) : undefined;
            if (ck && type === 'shelf' && kept.kids.length > 0 && ck.type !== kept.kids[0].type) { // a shelf holds one kind of child
                rollback(ctx, before, `${path}/${cid}`);
                res.problems.push(`${path}/${cid}: shelf children must all be ${kept.kids[0].type}`);
            } else if (ck) kept.kids.push(ck);
            if (typeof cid === 'string' && ID.test(cid)) seen.add(cid); // ids are taken once structurally valid
        });
        if (type === 'shelf' && kept.kids.length < 2) { // a lone card in a row looks broken
            rollback(ctx, own, path);
            return bad('shelf has fewer than 2 children');
        }
    }
}

/**
 * Client view of a v2 document on `app` at `now` (ms). Nodes that are unknown, invalid, gated or too deep are
 * dropped with their subtree; extras past 50 children are dropped; the document is rejected when it is over 64 KiB,
 * unparseable, over 500 nodes, or no top-level section survives. `all` skips gating (authoring).
 */
export function analyzeV2(text: string, app: number, now: number, all = false): Analysis {
    const res: Analysis = { rejected: true, surviving: [], image_omitted: [], style_dropped: [], no_action: [], problems: [], authoring: [] };
    const stop = (why: string) => (res.problems.push(why), res);
    if (new TextEncoder().encode(text).length > MAX_BYTES) return stop('larger than 64 KiB');
    let doc: unknown;
    try { doc = JSON.parse(text); } catch { return stop('not JSON'); }
    if (!obj(doc) || !Array.isArray(doc.sections)) return stop('no sections array');
    const ctx: Ctx = { app, now, all, nodes: 0, res, kept: new Map() };
    const seen = new Set<string>();
    doc.sections.slice(0, MAX_SECTIONS).forEach((s, i) => {
        const id = obj(s) ? s.id : undefined;
        if (typeof id === 'string' && seen.has(id)) return void res.problems.push(`${id}: duplicate id`);
        const snap = mark(ctx);
        node(s, '', 1, true, ctx, `sections[${i}]`);
        const why = typeof id === 'string' && ctx.kept.has(id) ? cardProblem(ctx.kept.get(id)!) : null;
        if (why) { // the whole card goes, with what it reported and counted
            rollback(ctx, snap, id as string);
            res.problems.push(`${id}: ${why}`);
        }
        if (typeof id === 'string' && ID.test(id)) seen.add(id);
    });
    if (doc.sections.length > MAX_SECTIONS) res.authoring.push(`more than ${MAX_SECTIONS} sections`);
    if (ctx.nodes > MAX_NODES) { res.authoring.push(`more than ${MAX_NODES} nodes`); return { ...res, surviving: [], rejected: true }; }
    res.rejected = res.surviving.length === 0 || !res.surviving.some((p) => !p.includes('/'));
    return res;
}

/** Authoring check for v2 layouts: envelope plus everything the client would drop, default or omit. Returns errors. */
export function validateLayoutV2(x: unknown): string[] {
    if (!obj(x)) return ['layout is not an object'];
    const errs: string[] = [];
    if (x.v !== 2) errs.push('v must be 2');
    if (typeof x.id !== 'string' || !ID.test(x.id)) errs.push('bad layout id');
    if (x.screen !== 'home') errs.push('screen must be "home"');
    const text = JSON.stringify(x);
    if (new TextEncoder().encode(text).length > MAX_BYTES) errs.push('larger than 64 KiB');
    const r = analyzeV2(text.length > 4 * MAX_BYTES ? '{}' : text, Number.MAX_SAFE_INTEGER, 0, true);
    return [...errs, ...r.problems.filter((p) => p !== 'larger than 64 KiB'), ...r.authoring,
        ...r.image_omitted.map((p) => `${p}: image must be https on an allowed host`)];
}
