import { expect, mock, test } from 'bun:test';
import { uiLayout } from './ui';
import type { Layout } from './layouts/types';

const demo: Layout = { v: 1, id: 'demo', screen: 'home', sections: [{ type: 'auto', id: 'radio_0', source: 'radio_page:0' }] };
const layouts = { demo };
const get = (id: string, init: RequestInit = {}) => uiLayout(new Request(`https://x/ui/layout/${id}`, init), id, layouts);

test('200 with body, ETag and cache headers', async () => {
    const res = await get('demo');
    expect(res.status).toBe(200);
    expect(res.headers.get('Content-Type')).toBe('application/json; charset=utf-8');
    expect(res.headers.get('Cache-Control')).toBe('public, max-age=300');
    expect(res.headers.get('ETag')).toMatch(/^"[0-9a-f]{16}"$/);
    expect(await res.json()).toEqual(demo);
});

test('ETag is stable across calls', async () => {
    expect((await get('demo')).headers.get('ETag')).toBe((await get('demo')).headers.get('ETag'));
});

test('304 on matching If-None-Match: plain, weak, list', async () => {
    const etag = (await get('demo')).headers.get('ETag')!;
    for (const inm of [etag, `W/${etag}`, `"0000000000000000", ${etag}`, '*']) {
        const res = await get('demo', { headers: { 'If-None-Match': inm } });
        expect(res.status).toBe(304);
        expect(res.headers.get('ETag')).toBe(etag);
        expect(res.headers.get('Cache-Control')).toBe('public, max-age=300');
        expect(await res.text()).toBe('');
    }
    expect((await get('demo', { headers: { 'If-None-Match': '"deadbeefdeadbeef"' } })).status).toBe(200);
});

test('HEAD returns headers without a body', async () => {
    const res = await get('demo', { method: 'HEAD' });
    expect(res.status).toBe(200);
    expect(res.headers.get('ETag')).toBeTruthy();
    expect(await res.text()).toBe('');
});

test('404 for unknown id and for default, cached 60 s', async () => {
    for (const id of ['nope', 'default']) {
        const res = await get(id);
        expect(res.status).toBe(404);
        expect(res.headers.get('Cache-Control')).toBe('public, max-age=60');
        expect(await res.json()).toEqual({ error: 'Not Found' });
    }
});

test('405 for POST', async () => {
    expect((await get('demo', { method: 'POST' })).status).toBe(405);
});

test('the worker routes /ui/layout/:id; ids failing the regex are 404', async () => {
    mock.module('cloudflare:workers', () => ({ DurableObject: class {} })); // index.ts pulls in the Durable Object classes
    const worker = (await import('./index')).default;
    const ask = (path: string, method = 'GET') => worker.fetch(new Request(`https://x${path}`, { method }), {} as any);
    expect((await ask('/ui/layout/Bad_ID')).status).toBe(404);
    expect((await ask(`/ui/layout/${'a'.repeat(41)}`)).status).toBe(404);
    expect((await ask('/ui/layout/missing')).status).toBe(404);
    expect((await ask('/ui/layout/missing', 'POST')).status).toBe(405);
});
