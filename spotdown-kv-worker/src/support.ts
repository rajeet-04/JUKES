import type { Env } from './index';
import { clip } from './report';

const MAX_REPLY = 2000;
const REPORT_ID = /^[0-9a-f]{16}$/;

/** Constant-time check of the bearer key: both sides are hashed first so lengths never leak. */
async function sameKey(given: string, expected: string): Promise<boolean> {
    const h = async (s: string) => new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(s)));
    const [a, b] = await Promise.all([h(given), h(expected)]);
    let diff = 0;
    for (let i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
    return diff === 0;
}

interface Row {
    id: string; kind: string | null; issue: number | null; description: string | null; app: string | null;
    created_at: number; reply: string | null; replied_at: number | null; has_image?: number;
}

const present = (r: Row) => ({
    id: r.id, kind: r.kind, issue: r.issue, description: r.description,
    app: (() => { try { return r.app ? JSON.parse(r.app) : null; } catch { return null; } })(),
    created_at: r.created_at, reply: r.reply, replied_at: r.replied_at, has_image: !!r.has_image,
});

/** /admin/requests and /admin/requests/:id/reply, for the owner and any agent holding ADMIN_API_KEY. */
export async function admin(request: Request, env: Env, pathname: string): Promise<Response> {
    if (!env.ADMIN_API_KEY) return new Response('Not Found', { status: 404 });
    const bearer = (request.headers.get('Authorization') ?? '').replace(/^Bearer\s+/i, '');
    if (!await sameKey(bearer, env.ADMIN_API_KEY)) return Response.json({ error: 'Unauthorized' }, { status: 401 });

    if (pathname === '/admin/requests' && request.method === 'GET') {
        const q = new URL(request.url).searchParams;
        const status = q.get('status') ?? 'open';
        const limit = Math.min(Math.max(parseInt(q.get('limit') ?? '50', 10) || 50, 1), 100);
        const where = status === 'answered' ? 'WHERE reply IS NOT NULL' : status === 'all' ? '' : 'WHERE reply IS NULL';
        const { results } = await env.DB.prepare(
            `SELECT id, kind, issue, description, app, created_at, reply, replied_at, EXISTS(SELECT 1 FROM report_images i WHERE i.report_id = reports.id) AS has_image FROM reports ${where} ORDER BY created_at ${status === 'open' ? 'ASC' : 'DESC'} LIMIT ?`
        ).bind(limit).all<Row>();
        return Response.json({ requests: results.map(present) });
    }

    const img = pathname.match(/^\/admin\/requests\/([^/]+)\/image$/);
    if (img && request.method === 'GET') {
        if (!REPORT_ID.test(img[1])) return Response.json({ error: 'Bad id' }, { status: 400 });
        const row = await env.DB.prepare('SELECT image FROM report_images WHERE report_id = ?').bind(img[1]).first<{ image: ArrayBuffer | number[] }>();
        if (!row) return new Response('Not Found', { status: 404 });
        const bytes = row.image instanceof ArrayBuffer ? new Uint8Array(row.image) : new Uint8Array(row.image);
        return new Response(bytes, { headers: { 'Content-Type': 'image/jpeg', 'Cache-Control': 'private, no-store' } });
    }

    const m = pathname.match(/^\/admin\/requests\/([^/]+)\/reply$/);
    if (m && request.method === 'POST') {
        if (!REPORT_ID.test(m[1])) return Response.json({ error: 'Bad id' }, { status: 400 });
        let body: { body?: unknown };
        try { body = await request.json(); } catch { return Response.json({ error: 'Bad JSON' }, { status: 400 }); }
        const text = clip(body.body, MAX_REPLY).trim();
        if (!text) return Response.json({ error: 'Empty reply' }, { status: 400 });
        const res = await env.DB.prepare('UPDATE reports SET reply = ?, replied_at = ? WHERE id = ?').bind(text, Date.now(), m[1]).run();
        if (!res.meta.changes) return Response.json({ error: 'No such request' }, { status: 404 });
        return Response.json({ ok: true });
    }
    return new Response('Not Found', { status: 404 });
}

/** The replies written for one install, with its question. The install ID is the only key; it never appears in full on GitHub. */
export async function installReplies(request: Request, env: Env): Promise<Response> {
    if (request.headers.get('X-App-Secret') !== env.APP_SECRET) return Response.json({ error: 'Unauthorized' }, { status: 401 });
    const installId = clip(request.headers.get('X-Install-Id'), 64);
    if (!installId) return Response.json({ error: 'Missing install' }, { status: 400 });
    const { results } = await env.DB.prepare(
        'SELECT id, description, reply, replied_at FROM reports WHERE install_id = ? AND reply IS NOT NULL ORDER BY replied_at DESC LIMIT 20'
    ).bind(installId).all<{ id: string; description: string | null; reply: string; replied_at: number }>();
    return Response.json({ replies: results.map(r => ({ id: r.id, question: r.description, reply: r.reply, replied_at: r.replied_at })) });
}
