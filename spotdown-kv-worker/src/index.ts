export { JamRoom } from './jam';
export { HandBox } from './hand';
export { ConnectHub } from './connect';
import { createCrash } from './crash';
import { account, authed } from './account';
import { activity, importNext, syncActivity } from './activity';
import { claimInstalls, precompute, wrapped } from './wrapped';
import { spotifyToken } from './spotify';
import { createReport, REPORT_KEEP_MS } from './report';
import { admin, installReplies } from './support';

export interface Env {
    KV: KVNamespace;
    DB: D1Database;
    JAM: DurableObjectNamespace;
    HAND: DurableObjectNamespace;
    CONNECT: DurableObjectNamespace;
    SPOTIFY_CLIENT_ID: string;
    SPOTIFY_CLIENT_SECRET: string;
    APP_SECRET: string;
    GITHUB_TOKEN?: string; // fine-grained PAT, Issues: read and write on the app repo only
    CERT_SHA256?: string; // comma-separated app signing cert fingerprints for assetlinks.json
    POSTHOG_API_HOST?: string; // private query API host, e.g. https://us.posthog.com
    POSTHOG_PROJECT_ID?: string;
    POSTHOG_PERSONAL_API_KEY?: string; // secret: personal API key with query read
    ACTIVITY_IMPORT?: string; // whose listening history the cron copies: "all", one account id, or "off"
    ADMIN_API_KEY?: string; // secret: bearer key for /admin/requests (answering in-app requests); the routes 404 until it is set
}

const SHARE_TTL_S = 7 * 86400;               // sliding: reads push expiry out again
const SHARE_MAX_AGE_MS = 30 * 86400 * 1000;  // ...but never past this from creation
const TOUCH_EVERY_MS = 86400 * 1000;         // at most one expiry push per share per day
const SHARE_MAX_BYTES = 256 * 1024;
const SHARE_MAX_TRACKS = 500;
const ID_CHARS = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz';

const newId = () => Array.from(crypto.getRandomValues(new Uint8Array(10)), b => ID_CHARS[b % 62]).join('');
const esc = (s: string) => s.replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);

interface Share { v: number; kind: string; name: string; tracks: unknown[] }
interface ShareRow { body: string; created_at: number; touched_at: number }

// Expiry slides forward on reads, but at most once a day per share (each push is a D1 write), and never from the landing page.
async function readShare(env: Env, id: string, touch = true): Promise<Share | null> {
    const now = Date.now();
    const row = await env.DB.prepare('SELECT body, created_at, touched_at FROM shares WHERE id = ? AND expires_at > ?')
        .bind(id, now).first<ShareRow>();
    if (!row) return null;
    if (touch && now - row.touched_at > TOUCH_EVERY_MS) {
        const expires = Math.min(now + SHARE_TTL_S * 1000, row.created_at + SHARE_MAX_AGE_MS);
        await env.DB.prepare('UPDATE shares SET touched_at = ?, expires_at = ? WHERE id = ?').bind(now, expires, id).run();
    }
    return JSON.parse(row.body);
}

async function createShare(request: Request, env: Env): Promise<Response> {
    if (request.headers.get('X-App-Secret') !== env.APP_SECRET) return Response.json({ error: 'Unauthorized' }, { status: 401 });
    const raw = await request.text();
    if (raw.length > SHARE_MAX_BYTES) return Response.json({ error: 'Too large' }, { status: 413 });
    let body: Share;
    try { body = JSON.parse(raw); } catch { return Response.json({ error: 'Bad JSON' }, { status: 400 }); }
    if (body.v !== 1 || body.kind !== 'playlist' || typeof body.name !== 'string' || !Array.isArray(body.tracks) || body.tracks.length > SHARE_MAX_TRACKS)
        return Response.json({ error: 'Invalid share' }, { status: 400 });
    const id = newId();
    const now = Date.now();
    await env.DB.prepare('INSERT INTO shares (id, body, created_at, touched_at, expires_at) VALUES (?, ?, ?, ?, ?)')
        .bind(id, JSON.stringify(body), now, now, now + SHARE_TTL_S * 1000).run();
    return Response.json({ id });
}

async function landing(env: Env, id: string): Promise<Response> {
    const share = await readShare(env, id, false);
    const title = share ? esc(share.name) : 'Link expired';
    const sub = share ? `${share.tracks.length} songs` : 'This shared playlist is no longer available.';
    const open = share ? `<a class="b" href="juke://p/${id}">Open in JUKES</a>` : '';
    return new Response(
        `<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${title} · JUKES</title>` +
        `<style>body{font:16px system-ui;background:#111;color:#eee;display:grid;place-items:center;min-height:100vh;margin:0;text-align:center}` +
        `.b{display:inline-block;margin-top:20px;padding:12px 24px;border-radius:24px;background:#1db954;color:#000;text-decoration:none;font-weight:600}</style>` +
        `<div><h1>${title}</h1><p>${sub}</p>${open}</div>`,
        { status: share ? 200 : 404, headers: { 'Content-Type': 'text/html; charset=utf-8' } });
}

// No I, L, O, 0 or 1: codes get read aloud and typed by hand
const CODE_CHARS = 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
const newCode = () => Array.from(crypto.getRandomValues(new Uint8Array(6)), b => CODE_CHARS[b % 31]).join('');
const room = (env: Env, code: string) => env.JAM.get(env.JAM.idFromName(code));

async function createJam(request: Request, env: Env): Promise<Response> {
    if (request.headers.get('X-App-Secret') !== env.APP_SECRET) return Response.json({ error: 'Unauthorized' }, { status: 401 });
    for (let i = 0; i < 5; i++) {
        const code = newCode();
        if ((await room(env, code).fetch('https://jam/init', { method: 'POST' })).ok) return Response.json({ code });
    }
    return Response.json({ error: 'Try again' }, { status: 503 });
}

async function jamLanding(env: Env, code: string): Promise<Response> {
    const info = await (await room(env, code).fetch('https://jam/info')).json<{ exists: boolean; members: number }>();
    const title = info.exists ? 'Join this Jam' : 'Jam ended';
    const sub = info.exists ? `${info.members} listening` : 'This Jam has ended or the code is wrong.';
    const open = info.exists ? `<a class="b" href="juke://j/${code}">Open in JUKES</a>` : '';
    return new Response(
        `<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${title} · JUKES</title>` +
        `<style>body{font:16px system-ui;background:#111;color:#eee;display:grid;place-items:center;min-height:100vh;margin:0;text-align:center}` +
        `.b{display:inline-block;margin-top:20px;padding:12px 24px;border-radius:24px;background:#1db954;color:#000;text-decoration:none;font-weight:600}` +
        `code{font-size:28px;letter-spacing:4px}</style><div><h1>${title}</h1><p><code>${code}</code></p><p>${sub}</p>${open}</div>`,
        { status: info.exists ? 200 : 404, headers: { 'Content-Type': 'text/html; charset=utf-8' } });
}

/** These must match the triggers in wrangler.toml; any other trigger is the Wrapped precompute. */
const DAILY_CRON = '17 3 * * *';
const ACTIVITY_CRON = '*/2 * * * *';

// ponytail: concurrent cold requests may each refresh once; harmless, add a Durable Object if it ever matters
export default {
    async scheduled(event: ScheduledController, env: Env): Promise<void> {
        if (event.cron === ACTIVITY_CRON) return importNext(env);
        if (event.cron !== DAILY_CRON) return precompute(env); // the December-night Wrapped trigger
        await env.DB.prepare('DELETE FROM shares WHERE expires_at < ?').bind(Date.now()).run();
        await env.DB.prepare('DELETE FROM reports WHERE created_at < ?').bind(Date.now() - REPORT_KEEP_MS).run();
        await env.DB.prepare('DELETE FROM report_images WHERE created_at < ?').bind(Date.now() - REPORT_KEEP_MS).run();
    },

    async fetch(request: Request, env: Env): Promise<Response> {
        const { pathname } = new URL(request.url);
        const m = pathname.match(/^\/(share|p)\/([0-9A-Za-z]{10})$/);
        if (pathname === '/share' && request.method === 'POST') return createShare(request, env);
        if (m?.[1] === 'share') {
            const share = await readShare(env, m[2]);
            return share ? Response.json(share) : Response.json({ error: 'Not Found' }, { status: 404 });
        }
        if (m?.[1] === 'p') return landing(env, m[2]);
        if (pathname === '/report' && request.method === 'POST') return createReport(request, env);
        if (pathname === '/report/replies' && request.method === 'GET') return installReplies(request, env);
        if (pathname.startsWith('/admin/requests')) return admin(request, env, pathname);
        if (pathname === '/crash' && request.method === 'POST') return createCrash(request, env);
        if (pathname === '/jam' && request.method === 'POST') return createJam(request, env);
        const jam = pathname.match(/^\/(jam|j)\/([A-HJKMNP-Za-hjkmnp-z2-9]{6})(\/ws)?$/);
        if (jam) {
            const code = jam[2].toUpperCase();
            if (jam[1] === 'j') return jamLanding(env, code);
            return jam[3] ? room(env, code).fetch(request) : room(env, code).fetch('https://jam/info');
        }
        if (pathname === '/connect/ws') { // one live room per account; the login token picks the room
            if (request.headers.get('X-App-Secret') !== env.APP_SECRET) return Response.json({ error: 'Unauthorized' }, { status: 401 });
            const me = await authed(request, env);
            if (!me) return Response.json({ error: 'Logged out' }, { status: 401 });
            return env.CONNECT.get(env.CONNECT.idFromName(me.userId)).fetch(request);
        }
        if (pathname === '/account/wrapped' && request.method === 'GET') return wrapped(request, env);
        if (pathname === '/account/activity' && request.method === 'GET') return activity(request, env);
        if (pathname === '/account/activity/sync' && request.method === 'POST') return syncActivity(request, env);
        if (pathname === '/account/installs' && request.method === 'POST') return claimInstalls(request, env);
        const acct = pathname.match(/^\/account\/(register|login|logout|library|password|delete)$/);
        if (acct) return account(request, env, acct[1]);
        const hand = pathname.match(/^\/hand\/([A-HJKMNP-Za-hjkmnp-z2-9]{6})$/);
        if (hand) {
            if (request.headers.get('X-App-Secret') !== env.APP_SECRET) return Response.json({ error: 'Unauthorized' }, { status: 401 });
            if (request.method !== 'GET' && request.method !== 'PUT') return new Response('Method Not Allowed', { status: 405 });
            return env.HAND.get(env.HAND.idFromName(hand[1].toUpperCase())).fetch(request);
        }
        if (pathname === '/.well-known/assetlinks.json') return Response.json([{
            relation: ['delegate_permission/common.handle_all_urls'],
            target: { namespace: 'android_app', package_name: 'com.example.juke', sha256_cert_fingerprints: (env.CERT_SHA256 ?? '').split(',').filter(Boolean) },
        }]);
        if (pathname !== '/spotify-token') return new Response('Not Found', { status: 404 });
        if (request.headers.get('X-App-Secret') !== env.APP_SECRET) return Response.json({ error: 'Unauthorized' }, { status: 401 });

        const hit = await spotifyToken(env);
        if (!hit) return Response.json({ error: 'spotify refused the token request' }, { status: 502 });
        return Response.json({ access_token: hit.token, expires_in: Math.floor((hit.exp - Date.now()) / 1000) });
    },
};
