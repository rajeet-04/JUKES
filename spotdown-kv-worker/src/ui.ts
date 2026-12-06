import { LAYOUTS } from './layouts';
import type { Layout } from './layouts/types';

type Cached = { body: string; etag: string };
const memo = new WeakMap<object, Map<string, Cached>>(); // per isolate; the layouts never change under it

async function entry(layouts: Record<string, Layout>, id: string): Promise<Cached | null> {
    if (!Object.hasOwn(layouts, id)) return null;
    let m = memo.get(layouts);
    if (!m) memo.set(layouts, (m = new Map()));
    let hit = m.get(id);
    if (!hit) {
        const body = JSON.stringify(layouts[id]);
        const sum = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(body)));
        const etag = `"${Array.from(sum.slice(0, 8), (b) => b.toString(16).padStart(2, '0')).join('')}"`;
        m.set(id, (hit = { body, etag }));
    }
    return hit;
}

const matches = (header: string | null, etag: string) =>
    header !== null && header.split(',').some((t) => { t = t.trim(); return t === '*' || t.replace(/^W\//, '') === etag; });

/** GET|HEAD /ui/layout/:id. Public and cacheable: the content is UI, not data. */
export async function uiLayout(request: Request, id: string, layouts: Record<string, Layout> = LAYOUTS): Promise<Response> {
    if (request.method !== 'GET' && request.method !== 'HEAD') return new Response('Method Not Allowed', { status: 405 });
    const hit = await entry(layouts, id);
    if (!hit) return Response.json({ error: 'Not Found' }, { status: 404, headers: { 'Cache-Control': 'public, max-age=60' } });
    const headers = { ETag: hit.etag, 'Cache-Control': 'public, max-age=300' };
    if (matches(request.headers.get('If-None-Match'), hit.etag)) return new Response(null, { status: 304, headers });
    return new Response(request.method === 'HEAD' ? null : hit.body, {
        headers: { ...headers, 'Content-Type': 'application/json; charset=utf-8' },
    });
}
