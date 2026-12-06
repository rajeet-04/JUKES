// Same rules as the Kotlin client (spec 3.2 table), plus authoring rules (spec 5.2).
export const TYPES = ['auto', 'quick_picks', 'speed_dial', 'song_row', 'local_row', 'releases', 'hero_mix', 'ranked', 'banner'];
const NEWER_THAN_V1 = ['banner']; // authoring: these need a min_app
export const ID = /^[a-z0-9_-]{1,40}$/;
const SOURCE = /^[a-z_]+(:[0-9]{1,2})?$/;
const DATE = /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)?(Z|[+-]\d\d:\d\d)$/;
export const MAX_BYTES = 64 * 1024;
export const MAX_SECTIONS = 40;
export const MAX_NODES = 500;
export const MAX_DEPTH = 8;

// Shapes each v1 source may use; `auto` (the source's own default shape) is always allowed.
const RADIO = ['song_row', 'hero_mix', 'quick_picks', 'ranked'];
const SHAPES: Record<string, string[]> = {
    ytm_trending: ['ranked', 'song_row', 'quick_picks'],
    local_speed_dial: ['local_row', 'speed_dial'],
    local_forgotten: ['local_row', 'speed_dial'],
    local_rotation: ['local_row', 'speed_dial'],
    spotify_releases: ['releases'],
};
const sourceName = (s: string) => (/^radio_page:\d{1,2}$/.test(s) ? 'radio' : s);
export const knownSource = (s: string) => sourceName(s) === 'radio' || s in SHAPES;
export const shapeOk = (type: string, source: string) =>
    type === 'auto' || (sourceName(source) === 'radio' ? RADIO : SHAPES[source] ?? []).includes(type);

export const IMAGE_HOSTS = ['i.ytimg.com', 'lh3.googleusercontent.com', 'i.scdn.co', 'j.rajeet.in'];
const URL_HOSTS = ['github.com', 'j.rajeet.in', 'rajeet.in'];
const SCREENS = ['home', 'search', 'library', 'settings', 'spun'];

const VIDEO = /^[A-Za-z0-9_-]{11}$/;
const SPOTIFY = /^[0-9A-Za-z]{22}$/;

/** Spec section 4 grammar, as strict as the app's `parseAction`. Null = parses; the client treats an unparseable action as "card without action". */
export function actionError(uri: string): string | null {
    if (uri.length > 1000 || /[\s<>"{}|\\^`]/.test(uri)) return 'not a valid juke:// uri';
    const m = /^juke:\/\/([a-z]+)(?:\/([^?]*))?(?:\?(.*))?$/.exec(uri);
    if (!m) return 'not a juke:// action';
    const [, verb, arg, query] = m;
    const q = new URLSearchParams(query ?? '');
    const need = (ok: boolean) => (ok ? null : `bad argument for ${verb}`);
    switch (verb) {
        case 'play': case 'queue': return need(VIDEO.test(arg ?? ''));
        case 'album': case 'artist': return need(SPOTIFY.test(arg ?? ''));
        case 'mix': return need(VIDEO.test(q.get('seed') ?? ''));
        case 'mood': try { const t = decodeURIComponent(arg ?? ''); return need(t.length >= 1 && t.length <= 60); } catch { return need(false); }
        case 'p': return need(/^[0-9A-Za-z]{10}$/.test(arg ?? ''));
        case 'j': return need(/^[A-HJKMNP-Za-hjkmnp-z2-9]{6}$/.test(arg ?? ''));
        case 'screen': return need(SCREENS.includes(arg ?? ''));
        case 'url': try {
            const u = new URL(q.get('u') ?? '');
            return need(u.protocol === 'https:' && URL_HOSTS.includes(u.hostname) && !u.username && !u.password);
        } catch { return need(false); }
        default: return `unknown verb ${verb}`;
    }
}

export const httpsImage = (x: unknown) => {
    try { const u = new URL(String(x)); return u.protocol === 'https:' && IMAGE_HOSTS.includes(u.hostname); } catch { return false; }
};

export const obj = (x: unknown): x is Record<string, unknown> => typeof x === 'object' && x !== null && !Array.isArray(x);
export const int = (x: unknown, min: number, max = Infinity) => Number.isInteger(x) && (x as number) >= min && (x as number) <= max;
export const instant = (x: unknown) => typeof x === 'string' && DATE.test(x) && !isNaN(Date.parse(x));

/** Why a section is structurally invalid (the client's `bad_section`), or null. */
export function badSection(s: unknown): string | null {
    if (!obj(s)) return 'not an object';
    if (typeof s.id !== 'string' || !ID.test(s.id)) return 'bad id';
    if (typeof s.type !== 'string') return 'bad type';
    const banner = s.type === 'banner'; // static node: no source
    if (s.source !== undefined || !banner) if (typeof s.source !== 'string' || !SOURCE.test(s.source)) return 'bad source';
    if (s.action !== undefined && !(typeof s.action === 'string' && s.action.startsWith('juke://') && s.action.length <= 1000)) return 'bad action';
    if (banner) {
        const d = s.data;
        if (!obj(d) || typeof d.title !== 'string' || !d.title) return 'bad data';
        for (const [k, v] of Object.entries(d)) if (!(['string', 'number', 'boolean'].includes(typeof v) && String(v).length <= 500)) return `bad data.${k}`;
        if (d.title.length > 120) return 'bad data.title';
        for (const k of ['body', 'image', 'button']) if (d[k] !== undefined && typeof d[k] !== 'string') return `bad data.${k}`;
    }
    if (s.title !== undefined && !(typeof s.title === 'string' && s.title.length <= 120)) return 'bad title';
    if (s.min_items !== undefined && !int(s.min_items, 1, 50)) return 'bad min_items';
    if (s.min_app !== undefined && !int(s.min_app, 1)) return 'bad min_app';
    if (s.max_app !== undefined && !int(s.max_app, 1)) return 'bad max_app';
    for (const k of ['start', 'end']) if (s[k] !== undefined && !instant(s[k])) return `bad ${k}`;
    if (s.params !== undefined) {
        if (!obj(s.params)) return 'bad params';
        for (const [k, v] of Object.entries(s.params)) {
            if (!['string', 'number', 'boolean'].includes(typeof v)) return `bad params.${k}`;
            if (k === 'limit' && !int(v, 1, 50)) return 'bad params.limit';
            if ((k === 'see_all' || k === 'play_all') && typeof v !== 'boolean') return `bad params.${k}`;
        }
    }
    return null;
}

/** True when this app/clock is outside the node's min_app/max_app/start/end window. */
export const gated = (n: Record<string, any>, app: number, now: number) =>
    n.min_app > app || n.max_app < app || (n.start !== undefined && now < Date.parse(n.start)) || (n.end !== undefined && now >= Date.parse(n.end));

/**
 * Client view of a layout document: ids of the sections that survive on `app` at `now` (ms), in order,
 * or null when the whole document is rejected (too big, unparseable, no `sections`, zero survivors).
 * A section's id counts as taken once it is structurally valid, even if gating later skips it.
 */
export function survivingIds(text: string, app: number, now: number): string[] | null {
    if (new TextEncoder().encode(text).length > MAX_BYTES) return null;
    let doc: unknown;
    try { doc = JSON.parse(text); } catch { return null; }
    if (!obj(doc) || !Array.isArray(doc.sections)) return null;
    const seen = new Set<string>();
    const out: string[] = [];
    for (const s of doc.sections.slice(0, MAX_SECTIONS)) {
        if (badSection(s) || seen.has((s as any).id)) continue;
        const n = s as Record<string, any>;
        seen.add(n.id);
        if (!TYPES.includes(n.type)) continue;
        if (n.type !== 'banner' && (!knownSource(n.source) || !shapeOk(n.type, n.source))) continue;
        if (gated(n, app, now)) continue;
        out.push(n.id);
    }
    return out.length ? out : null;
}

/** Authoring check for bundled layouts: strict envelope and sections, unique ids, limits. Returns errors. */
export function validateLayout(x: unknown): string[] {
    if (!obj(x)) return ['layout is not an object'];
    const errs: string[] = [];
    if (x.v !== 1) errs.push('v must be 1');
    if (typeof x.id !== 'string' || !ID.test(x.id)) errs.push('bad layout id');
    if (x.screen !== 'home') errs.push('screen must be "home"');
    if (new TextEncoder().encode(JSON.stringify(x)).length > MAX_BYTES) errs.push('larger than 64 KiB');
    if (!Array.isArray(x.sections)) return [...errs, 'sections must be an array'];
    if (x.sections.length > MAX_SECTIONS) errs.push(`more than ${MAX_SECTIONS} sections`);
    const ids = new Set<string>();
    let nodes = 0;
    const walk = (n: unknown, depth: number) => {
        if (++nodes > MAX_NODES && nodes === MAX_NODES + 1) errs.push(`more than ${MAX_NODES} nodes`);
        if (depth > MAX_DEPTH && depth === MAX_DEPTH + 1) errs.push(`deeper than ${MAX_DEPTH}`);
        if (obj(n) && Array.isArray(n.children)) n.children.forEach((c) => walk(c, depth + 1));
    };
    x.sections.forEach((s, i) => {
        const at = `sections[${i}]`;
        const bad = badSection(s);
        if (bad) return void errs.push(`${at}: ${bad}`);
        const n = s as Record<string, any>;
        if (ids.has(n.id)) errs.push(`${at}: duplicate id ${n.id}`);
        ids.add(n.id);
        if (!TYPES.includes(n.type)) errs.push(`${at}: unknown type ${n.type}`);
        if (NEWER_THAN_V1.includes(n.type) && n.min_app === undefined) errs.push(`${at}: ${n.type} needs min_app`);
        if (n.type === 'banner') {
            if (n.data.image !== undefined && !httpsImage(n.data.image)) errs.push(`${at}: image must be https on an allowed host`);
            const bad = n.action !== undefined && actionError(n.action);
            if (bad) errs.push(`${at}: action: ${bad}`);
        } else if (!knownSource(n.source)) errs.push(`${at}: unknown source ${n.source}`);
        else if (TYPES.includes(n.type) && !shapeOk(n.type, n.source)) errs.push(`${at}: type ${n.type} does not fit source ${n.source}`);
        walk(n, 1);
    });
    return errs;
}
