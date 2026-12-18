import { expect, test } from 'bun:test';
import { admin, installReplies } from './support';

type Call = { sql: string; args: any[] };
function env(rows: any[] = [], changes = 1) {
    const calls: Call[] = [];
    const db = { prepare: (sql: string) => ({ bind: (...args: any[]) => ({
        all: async () => { calls.push({ sql, args }); return { results: rows }; },
        run: async () => { calls.push({ sql, args }); return { meta: { changes } }; },
        first: async () => { calls.push({ sql, args }); return rows[0] ?? null; },
    }) }) };
    return { e: { ADMIN_API_KEY: 'k'.repeat(32), APP_SECRET: 's', DB: db } as any, calls };
}
const asAdmin = (path: string, init: RequestInit = {}, key = 'k'.repeat(32)) =>
    new Request('https://x' + path, { ...init, headers: { Authorization: `Bearer ${key}`, ...(init.headers ?? {}) } });

test('the admin routes do not exist until the key is set', async () => {
    const res = await admin(asAdmin('/admin/requests'), { DB: {} } as any, '/admin/requests');
    expect(res.status).toBe(404);
});

test('a wrong or missing key is refused', async () => {
    const { e } = env();
    expect((await admin(asAdmin('/admin/requests', {}, 'nope'), e, '/admin/requests')).status).toBe(401);
    expect((await admin(new Request('https://x/admin/requests'), e, '/admin/requests')).status).toBe(401);
});

test('listing open requests returns parsed app info and filters unanswered', async () => {
    const { e, calls } = env([{ id: 'a'.repeat(16), kind: 'feature', issue: 49, description: 'how do I download', app: '{"version":"3.2.4"}', created_at: 1, reply: null, replied_at: null }]);
    const res = await admin(asAdmin('/admin/requests'), e, '/admin/requests');
    const out: any = await res.json();
    expect(out.requests[0]).toMatchObject({ issue: 49, description: 'how do I download', app: { version: '3.2.4' } });
    expect(calls[0].sql).toContain('reply IS NULL');
    expect(calls[0].sql).not.toContain('logs');
});

test('replying stores the text, trimmed and clipped, and 404s for an unknown id', async () => {
    const { e, calls } = env();
    const id = 'ab12cd34ef56ab12';
    const res = await admin(asAdmin(`/admin/requests/${id}/reply`, { method: 'POST', body: JSON.stringify({ body: '  Tap Save Playlist Offline.  ' }) }), e, `/admin/requests/${id}/reply`);
    expect(res.status).toBe(200);
    expect(calls[0].args[0]).toBe('Tap Save Playlist Offline.');
    expect(calls[0].args[2]).toBe(id);
    const long = await admin(asAdmin(`/admin/requests/${id}/reply`, { method: 'POST', body: JSON.stringify({ body: 'x'.repeat(5000) }) }), e, `/admin/requests/${id}/reply`);
    expect(calls[1].args[0].length).toBe(2000);
    expect(long.status).toBe(200);
    const none = env([], 0);
    const missing = await admin(asAdmin(`/admin/requests/${id}/reply`, { method: 'POST', body: JSON.stringify({ body: 'hi' }) }), none.e, `/admin/requests/${id}/reply`);
    expect(missing.status).toBe(404);
});

test('a bad id or an empty reply is rejected', async () => {
    const { e } = env();
    expect((await admin(asAdmin('/admin/requests/zz/reply', { method: 'POST', body: '{"body":"x"}' }), e, '/admin/requests/zz/reply')).status).toBe(400);
    const id = 'ab12cd34ef56ab12';
    expect((await admin(asAdmin(`/admin/requests/${id}/reply`, { method: 'POST', body: '{"body":"  "}' }), e, `/admin/requests/${id}/reply`)).status).toBe(400);
});

test('an install only asks for its own replies, behind the app secret', async () => {
    const { e, calls } = env([{ id: 'r1', description: 'q', reply: 'a', replied_at: 5 }]);
    const denied = await installReplies(new Request('https://x/report/replies', { headers: { 'X-Install-Id': 'abc' } }), e);
    expect(denied.status).toBe(401);
    const res = await installReplies(new Request('https://x/report/replies', { headers: { 'X-App-Secret': 's', 'X-Install-Id': 'abc' } }), e);
    expect(await res.json()).toEqual({ replies: [{ id: 'r1', question: 'q', reply: 'a', replied_at: 5 }] });
    expect(calls[0].args).toEqual(['abc']);
});

test('the admin can fetch a request\'s screenshot, and only with the key', async () => {
    const id = 'ab12cd34ef56ab12';
    const jpeg = new Uint8Array([0xff, 0xd8, 0xff, 1, 2, 3]);
    const { e } = env([{ image: jpeg.buffer }]);
    const denied = await admin(new Request(`https://x/admin/requests/${id}/image`), e, `/admin/requests/${id}/image`);
    expect(denied.status).toBe(401);
    const res = await admin(asAdmin(`/admin/requests/${id}/image`), e, `/admin/requests/${id}/image`);
    expect(res.headers.get('Content-Type')).toBe('image/jpeg');
    expect(new Uint8Array(await res.arrayBuffer())).toEqual(jpeg);
    const none = env([]);
    expect((await admin(asAdmin(`/admin/requests/${id}/image`), none.e, `/admin/requests/${id}/image`)).status).toBe(404);
    expect((await admin(asAdmin('/admin/requests/zz/image'), e, '/admin/requests/zz/image')).status).toBe(400);
});

test('the list says which requests have a screenshot', async () => {
    const { e } = env([{ id: 'a'.repeat(16), kind: 'bug', issue: 1, description: 'd', app: '{}', created_at: 1, reply: null, replied_at: null, has_image: 1 }]);
    const out: any = await (await admin(asAdmin('/admin/requests'), e, '/admin/requests')).json();
    expect(out.requests[0].has_image).toBe(true);
});
