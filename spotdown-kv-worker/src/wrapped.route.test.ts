import { afterEach, expect, setSystemTime, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { readFileSync } from 'fs';
import { account } from './account';
import { claimInstalls, precompute, wrapped } from './wrapped';

function fakeEnv(extra: Record<string, unknown> = {}) {
    const db = new Database(':memory:');
    for (const f of ['0004_accounts.sql', '0005_wrapped_cache.sql', '0006_wrapped_claims.sql', '0009_activity.sql']) db.exec(readFileSync(new URL(`../migrations/${f}`, import.meta.url), 'utf8'));
    const stmt = (sql: string, args: unknown[] = []) => ({
        bind: (...a: unknown[]) => stmt(sql, a),
        first: async () => db.query(sql).get(...(args as any[])) ?? null,
        all: async () => ({ results: db.query(sql).all(...(args as any[])) }),
        run: async () => ({ meta: { changes: db.query(sql).run(...(args as any[])).changes } }),
    });
    const kv = new Map<string, string>([['spotify', JSON.stringify({ token: 't', exp: Date.now() + 3_000_000 })]]);
    return {
        APP_SECRET: 's',
        DB: { prepare: (sql: string) => stmt(sql), batch: async (list: any[]) => { for (const s of list) await s.run(); } },
        KV: { get: async (k: string, t?: string) => (kv.has(k) ? (t === 'json' ? JSON.parse(kv.get(k)!) : kv.get(k)) : null), put: async (k: string, v: string) => void kv.set(k, v) },
        ...extra,
    } as any;
}
const configured = { POSTHOG_API_HOST: 'https://ph', POSTHOG_PROJECT_ID: '1', POSTHOG_PERSONAL_API_KEY: 'k' };
const K = '1'.repeat(64);

async function login(env: any) {
    const res = await account(new Request('https://x/account/register', { method: 'POST', headers: { 'X-App-Secret': 's' }, body: JSON.stringify({ email: 'Me@X.com', key: K }) }), env, 'register');
    return (await res.json() as any).token as string;
}
const get = (env: any, token: string | null, q = '') =>
    wrapped(new Request('https://x/account/wrapped' + q, { headers: { 'X-App-Secret': 's', ...(token ? { Authorization: `Bearer ${token}` } : {}) } }), env);

const realFetch = globalThis.fetch;
afterEach(() => { globalThis.fetch = realFetch; setSystemTime(); });

/** PostHog stand-in: answers each query by the words in its SQL; counts the calls. */
function stubPostHog(opts: { fail?: boolean; days?: unknown[][]; est?: { small?: unknown[][]; songs?: unknown[][]; artists?: unknown[][] }; search?: Record<string, unknown>; tracks?: Record<string, unknown> } = {}) {
    const sent: string[] = [];
    globalThis.fetch = (async (url: any, init: any) => {
        const u = String(url);
        if (u.startsWith('https://ph/')) {
            if (opts.fail) return new Response('nope', { status: 500 });
            const sql: string = JSON.parse(init.body).query.query;
            sent.push(sql);
            const est = opts.est ?? {};
            const rows =
                sql.includes('multiIf(') ? [[0, '2026-12-01', 5], [0, '2026-12-03', 2]] :
                sql.includes('uniq(lt, la)') ? [[3]] :
                sql.includes("event = 'song_played'") ? (
                    sql.includes("'d' AS kind") ? (est.small ?? []) :
                    sql.includes('splitByChar') ? (est.artists ?? []) : (est.songs ?? [])) :
                sql.includes('GROUP BY day') ? (opts.days ?? [['2026-12-01', 600000, 5, 1, 'Asia/Calcutta']]) :
                sql.includes('listened_ms_by_hour') ? [['h', '20', 600000], ['s', 'playlist', 600000]] :
                sql.includes('GROUP BY song_key') ? [['x - a', 'x', 'a', 'sp', 'al', 600000, 5]] :
                sql.includes('GROUP BY aid') ? [['ar1', 600000]] :
                sql.includes('GROUP BY album') ? [['al1', 600000]] : [];
            return Response.json({ results: rows });
        }
        if (u.includes('/search')) {
            const q = new URL(u).searchParams.get('q') ?? '';
            if (new URL(u).searchParams.get('type') === 'track')
                return Response.json({ tracks: { items: opts.tracks?.[q] ? [opts.tracks[q]] : [] } });
            return Response.json({ artists: { items: opts.search?.[q] ? [opts.search[q]] : [] } });
        }
        if (u.includes('/artists')) return Response.json({ artists: [{ id: 'ar1', name: 'Artist One', genres: ['pop', 'indie'],
            images: [{ url: 'ar1-640', width: 640 }, { url: 'ar1-320', width: 320 }, { url: 'ar1-160', width: 160 }] }] });
        if (u.includes('/albums')) return Response.json({ albums: [{ id: 'al1', name: 'Album One', images: [{ url: 'al1-300', width: 300 }] },
            { id: 'al', name: 'Song Album', images: [{ url: 'al-300', width: 300 }] }] });
        throw new Error('unexpected fetch ' + u);
    }) as any;
    return sent;
}

test('needs the app secret and a login', async () => {
    const env = fakeEnv(configured);
    expect((await wrapped(new Request('https://x/account/wrapped'), env)).status).toBe(401);
    expect((await get(env, null)).status).toBe(401);
});

test('answers 503 until PostHog is configured', async () => {
    const env = fakeEnv();
    expect((await get(env, await login(env))).status).toBe(503);
});

test('rejects years outside the feature', async () => {
    const env = fakeEnv(configured);
    const t = await login(env);
    expect((await get(env, t, '?year=2025')).status).toBe(400);
    expect((await get(env, t, '?year=3000')).status).toBe(400);
    expect((await get(env, t, '?year=abc')).status).toBe(400);
});

test('computes from PostHog, adds Spotify names, then serves the cache', async () => {
    setSystemTime(new Date('2026-12-06T12:00:00Z')); // the stand-in's days are in December 2026
    const env = fakeEnv(configured);
    const t = await login(env);
    const year = new Date().getUTCFullYear();
    const sent = stubPostHog();
    const res = await get(env, t, `?year=${year}`);
    expect(res.status).toBe(200);
    const w = await res.json() as any;
    expect(w.plays).toBe(5);
    expect(w.top_artists[0].name).toBe('Artist One');
    expect(w.top_albums[0].name).toBe('Album One');
    expect(w.top_albums[0].image).toBe('al1-300');
    expect(w.top_artists[0].image).toBe('ar1-320'); // closest to 300 px
    expect(w.top_songs[0].image).toBe('al-300'); // from the song's album id
    expect(w.top_genres.map((g: any) => g.genre)).toEqual(['pop', 'indie']);
    expect(sent.length).toBe(10); // 5 report queries, 3 for the estimate before the first report, distinct songs, song days
    expect(w.top_songs[0].days).toEqual([[334, 5], [336, 2]]);
    expect(sent.every(s => s.includes("distinct_id = 'me@x.com'"))).toBe(true); // the account's own lowercased email
    expect(w.estimated_before).toBeNull(); // no song_played rows: nothing was estimated
    await get(env, t, `?year=${year}`);
    expect(sent.length).toBe(10); // second request came from the cache
});

test('a failing Spotify token fetch only skips the names', async () => {
    // no cached token, and the stub throws on the token request: the numbers must still come back
    const env = fakeEnv({ ...configured, KV: { get: async () => null, put: async () => {} } });
    const t = await login(env);
    stubPostHog();
    const res = await get(env, t, `?year=${new Date().getUTCFullYear()}`);
    expect(res.status).toBe(200);
    const w = await res.json() as any;
    expect(w.plays).toBe(5);
    expect(w.top_artists[0].name).toBe(null);
});

test('an account deleted while its Wrapped is computing does not get its cache back', async () => {
    const env = fakeEnv(configured);
    const t = await login(env);
    stubPostHog();
    const inner = globalThis.fetch;
    let deleted = false;
    globalThis.fetch = (async (url: any, init: any) => {
        if (!deleted && String(url).startsWith('https://ph/')) {
            deleted = true; // the account is deleted while the first PostHog query is in flight
            await env.DB.prepare('DELETE FROM users').run();
            await env.DB.prepare('DELETE FROM wrapped_cache').run();
        }
        return inner(url, init);
    }) as any;
    const res = await get(env, t, `?year=${new Date().getUTCFullYear()}`);
    expect(res.status).toBe(401);
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM wrapped_cache').first()).toEqual({ n: 0 });
});

test('a PostHog failure is a 502, or the old answer when there is one', async () => {
    const env = fakeEnv(configured);
    const t = await login(env);
    stubPostHog({ fail: true });
    expect((await get(env, t)).status).toBe(502);
    const year = new Date().getUTCFullYear();
    await env.DB.prepare('INSERT INTO wrapped_cache (user_id, year, body, computed_at) SELECT id, ?, ?, 0 FROM users').bind(year, JSON.stringify({ plays: 9 })).run();
    const res = await get(env, t, '?refresh=1');
    expect(res.status).toBe(200);
    expect((await res.json() as any).plays).toBe(9);
});

test('a stale snapshot is served at once and flagged; refresh=1 replaces it', async () => {
    setSystemTime(new Date('2026-12-06T12:00:00Z')); // the stand-in's days are in December 2026
    const env = fakeEnv(configured);
    const t = await login(env);
    const sent = stubPostHog();
    const now = Date.now();
    await env.DB.prepare('INSERT INTO wrapped_cache (user_id, year, body, computed_at) SELECT id, ?, ?, ? FROM users')
        .bind(new Date(now).getUTCFullYear(), JSON.stringify({ report: { plays: 2 } }), now - 7 * 3600_000).run();
    const old = await (await get(env, t)).json() as any;
    expect(old).toEqual({ plays: 2, stale: true });
    expect(sent.length).toBe(0); // no PostHog query on the way to the screen

    const fresh = await (await get(env, t, '?refresh=1')).json() as any;
    expect(fresh.plays).toBe(5);
    expect(fresh.stale).toBeUndefined();
    expect(sent.length).toBe(10);
    const again = await (await get(env, t)).json() as any;
    expect(again.plays).toBe(5); // the replaced snapshot, now fresh
    expect(again.stale).toBeUndefined();
});

test('refresh=1 does not recompute a copy made minutes ago', async () => {
    const env = fakeEnv(configured);
    const t = await login(env);
    const sent = stubPostHog();
    const now = Date.now();
    // empty snapshots go stale after an hour; this one is two minutes old, so it is still fresh
    await env.DB.prepare('INSERT INTO wrapped_cache (user_id, year, body, computed_at) SELECT id, ?, ?, ? FROM users')
        .bind(new Date(now).getUTCFullYear(), JSON.stringify({ report: { plays: 0 } }), now - 2 * 60_000).run();
    expect((await (await get(env, t, '?refresh=1')).json() as any).plays).toBe(0);
    expect(sent.length).toBe(0);
});

test('the December precompute fills one due account per run, and only in December', async () => {
    const env = fakeEnv(configured);
    await login(env);
    const sent = stubPostHog();
    const nov = Date.UTC(2026, 10, 30, 20);
    await precompute(env, nov);
    expect(sent.length).toBe(0);

    const dec = Date.UTC(2026, 11, 6, 20);
    await precompute(env, dec);
    expect(sent.length).toBe(10);
    const row = await env.DB.prepare('SELECT year, computed_at FROM wrapped_cache').first() as any;
    expect(row).toEqual({ year: 2026, computed_at: dec });

    await precompute(env, dec + 3600_000); // done tonight: nothing due
    expect(sent.length).toBe(10);
    await precompute(env, dec + 24 * 3600_000); // the next night redoes it
    expect(sent.length).toBe(20);
    expect((await env.DB.prepare('SELECT computed_at FROM wrapped_cache').first() as any).computed_at).toBe(dec + 24 * 3600_000);
});

test('the precompute skips accounts not seen on a phone in the last 30 days', async () => {
    const env = fakeEnv(configured);
    await login(env);
    const sent = stubPostHog();
    const dec = Date.UTC(2026, 11, 6, 20);
    await env.DB.prepare('UPDATE sessions SET seen_at = ?').bind(dec - 31 * 86_400_000).run();
    await precompute(env, dec);
    expect(sent.length).toBe(0);
    await env.DB.prepare('DELETE FROM sessions').run(); // signed out everywhere
    await precompute(env, dec);
    expect(sent.length).toBe(0);
});

test('a year closed only recently is refreshed, then frozen once late uploads have settled', async () => {
    const { isFinal } = await import('./wrapped');
    const jan1 = Date.UTC(2027, 0, 1);
    expect(isFinal(2026, Date.UTC(2026, 11, 20))).toBe(false); // computed in December: partial
    expect(isFinal(2026, jan1 + 3 * 86_400_000)).toBe(false); // days 31 Dec may still be uploading
    expect(isFinal(2026, jan1 + 15 * 86_400_000)).toBe(true);
});

test('a closed year is never recomputed', async () => {
    setSystemTime(new Date('2027-02-02T00:00:00Z'));
    const env = fakeEnv(configured);
    const t = await login(env);
    const sent = stubPostHog();
    await env.DB.prepare('INSERT INTO wrapped_cache (user_id, year, body, computed_at) SELECT id, 2026, ?, ?  FROM users').bind(JSON.stringify({ plays: 4 }), Date.UTC(2027, 1, 1)).run();
    expect((await (await get(env, t, '?year=2026')).json() as any).plays).toBe(4);
    expect(sent.length).toBe(0);
});

test('a December snapshot refreshes after rollover and retains January if it disappears', async () => {
    setSystemTime(new Date('2026-12-31T23:00:00Z'));
    const env = fakeEnv(configured);
    const token = await login(env);
    const january = ['2026-01-01', 120000, 2, 0];
    const december = ['2026-12-31', 180000, 3, 0];
    stubPostHog({ days: [january] });
    expect((await (await get(env, token)).json() as any).plays).toBe(2);

    setSystemTime(new Date('2027-01-01T00:30:00Z'));
    stubPostHog({ days: [january, december] });
    const closed = await (await get(env, token, '?year=2026')).json() as any;
    expect(closed.plays).toBe(5);
    expect(closed.coverage).toBeUndefined();

    setSystemTime(new Date('2027-01-16T00:00:00Z'));
    // The higher total includes late December reports but is missing the previously observed January day.
    stubPostHog({ days: [['2026-12-31', 600000, 10, 0]] });
    expect(await (await get(env, token, '?year=2026')).json()).toEqual(closed);

    setSystemTime(new Date('2027-02-01T00:00:00Z'));
    const sent = stubPostHog();
    expect(await (await get(env, token, '?year=2026')).json()).toEqual(closed);
    expect(sent).toHaveLength(0);
});

test('an old year without a snapshot does not present expired data as a year in review', async () => {
    setSystemTime(new Date('2027-02-01T00:00:00Z'));
    const env = fakeEnv(configured);
    const token = await login(env);
    const sent = stubPostHog();
    expect((await get(env, token, '?year=2026')).status).toBe(410);
    expect(sent).toHaveLength(0);
});

test('a rate limit stops the query sequence and honors Retry-After', async () => {
    const now = new Date('2026-12-14T00:00:00Z');
    setSystemTime(now);
    const env = fakeEnv({ ...configured, POSTHOG_PROJECT_ID: 'throttled' });
    const token = await login(env);
    let requests = 0;
    globalThis.fetch = (async () => {
        requests++;
        return new Response(null, { status: 429, headers: { 'Retry-After': '15' } });
    }) as typeof fetch;
    expect((await get(env, token)).status).toBe(502);
    expect((await get(env, token)).status).toBe(502);
    expect(requests).toBe(1);

    setSystemTime(new Date(now.getTime() + 15_000));
    const sent = stubPostHog();
    expect((await get(env, token)).status).toBe(200);
    expect(sent).toHaveLength(10);
});

test('listening before the first report is estimated from song_played, claimed install ids included', async () => {
    const env = fakeEnv(configured);
    const t = await login(env);
    const claim = '019b5799-3e6a-7ec9-8bec-f341848da9af';
    await env.DB.prepare('INSERT INTO wrapped_claims (distinct_id, user_id, claimed_at) SELECT ?, id, 0 FROM users').bind(claim).run();
    const sent = stubPostHog({
        days: [['2026-11-23', 600000, 10, 4, 'Asia/Calcutta']],
        est: {
            small: [['d', '2026-03-01', 1200000, 6], ['d', '2026-03-02', 600000, 3], ['h', '9', 1800000, 9]],
            songs: [['X', 'A', 1200000, 6], ['Only Old', 'Old Artist', 300000, 2]],
            artists: [['Artist One', 1200000], ['Old Artist', 300000]],
        },
        search: { 'Old Artist': { id: 'ar2', name: 'old artist', genres: ['folk'], images: [{ url: 'ar2', width: 300 }] } },
        tracks: { 'track:Only Old artist:Old Artist': { name: 'Only Old', album: { images: [{ url: 'old-cover', width: 300 }] } } },
    });
    const w = await (await get(env, t, '?year=2026')).json() as any;
    expect(sent.every(s => s.includes(`'${claim}'`))).toBe(true);
    const est = sent.filter(s => s.includes("event = 'song_played'"));
    expect(est.length).toBe(5); // 3 estimate queries, the distinct-songs union and the song days
    expect(est.every(s => s.includes("toTimeZone(timestamp, 'Asia/Calcutta')") && s.includes("day < toDate('2026-11-23')"))).toBe(true);
    expect(w.estimated_before).toBe('2026-11-23');
    expect(w.plays).toBe(19);
    expect(w.minutes).toBe(40);
    expect(w.skips).toBe(4);
    expect(w.skip_rate).toBe(0.4); // over measured plays only
    expect(w.active_days).toBe(3);
    expect(w.first_day).toBe('2026-03-01');
    expect(w.active_dates).toEqual(['2026-03-01', '2026-03-02', '2026-11-23']);
    expect(w.by_hour_minutes[9]).toBe(30);
    expect(w.top_songs[0]).toMatchObject({ title: 'x', spotify_id: 'sp', minutes: 30, plays: 11 }); // same song in both periods
    expect(w.top_artists[0]).toEqual({ id: 'ar1', name: 'Artist One', minutes: 30, image: 'ar1-320' }); // id from reports, name from the estimate
    expect(w.top_artists[1]).toEqual({ id: 'ar2', name: 'Old Artist', minutes: 5, image: 'ar2', song: { title: 'Only Old', artist: 'Old Artist' } }); // found by exact name; its song comes from the estimate
    expect(w.top_songs[1]).toMatchObject({ title: 'Only Old', image: 'old-cover' }); // no album id: found by exact title
    expect(w.top_genres.map((g: any) => g.genre)).toEqual(['pop', 'indie', 'folk']);
});

test('report rows with a malformed date are skipped, and the first good date bounds the estimate', async () => {
    const env = fakeEnv(configured);
    const t = await login(env);
    const sent = stubPostHog({
        days: [["2026-05-01') OR 1=1 --", 600000, 5, 1, 'UTC'], ['2026-11-23', 600000, 10, 4, 'UTC']],
        est: { small: [['d', '2026-03-01', 600000, 3]] },
    });
    const w = await (await get(env, t, '?year=2026')).json() as any;
    expect(w.estimated_before).toBe('2026-11-23');
    expect(w.active_dates).toEqual(['2026-03-01', '2026-11-23']);
    expect(sent.some(s => s.includes('1=1'))).toBe(false);
});

test('a year with no reports at all is estimated end to end in UTC', async () => {
    const env = fakeEnv(configured);
    const t = await login(env);
    const sent = stubPostHog({ days: [], est: { small: [['d', '2026-02-01', 600000, 4]] } });
    const w = await (await get(env, t, '?year=2026')).json() as any;
    expect(sent.some(s => s.includes("toTimeZone(timestamp, 'UTC')") && s.includes("day < toDate('2027-01-01')"))).toBe(true);
    expect(w.plays).toBe(4);
    expect(w.skip_rate).toBe(0);
    expect(w.estimated_before).toBe('2027-01-01');
});

test('a PostHog 504 is retried once, so one slow query does not fail the whole count', async () => {
    setSystemTime(new Date('2026-12-06T12:00:00Z')); // the stand-in's days are in December 2026
    const env = fakeEnv(configured);
    const t = await login(env);
    const sent = stubPostHog();
    const inner = globalThis.fetch;
    let timeouts = 0;
    globalThis.fetch = (async (url: any, init: any) => {
        if (String(url).startsWith('https://ph/') && timeouts === 0) { timeouts++; return new Response('error code: 504', { status: 504 }); }
        return inner(url, init);
    }) as any;
    const res = await get(env, t);
    expect(res.status).toBe(200);
    expect((await res.json() as any).plays).toBe(5);
    expect(timeouts).toBe(1);
    expect(sent.length).toBe(10); // the retried query, then the other nine
});

test('a phone claims its install ids for the signed-in account; the first account keeps an id', async () => {
    const env = fakeEnv(configured);
    const me = await login(env);
    const post = (token: string | null, body: unknown) => claimInstalls(new Request('https://x/account/installs', {
        method: 'POST', headers: { 'X-App-Secret': 's', ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: JSON.stringify(body),
    }), env);
    const a = '019b6a77-43bf-7197-b924-ed31fecdac30', b = 'C0BDDBD8-47E6-4F61-A538-C92B4DAB33AC';
    expect((await post(null, { ids: [a] })).status).toBe(401);
    expect((await post(me, { ids: 'x' })).status).toBe(400);
    expect((await post(me, { ids: Array(21).fill(a) })).status).toBe(400);

    await env.DB.prepare('INSERT INTO wrapped_cache (user_id, year, body, computed_at) SELECT id, ?, ?, ? FROM users').bind(new Date().getUTCFullYear(), '{}', Date.now()).run();
    expect(await (await post(me, { ids: [a, b, 'me@x.com', a] })).json()).toEqual({ claimed: 2 }); // emails and repeats ignored
    const rows = await env.DB.prepare('SELECT distinct_id FROM wrapped_claims ORDER BY distinct_id').all();
    expect(rows.results.map((r: any) => r.distinct_id)).toEqual([a, b.toLowerCase()]);
    expect((await env.DB.prepare('SELECT computed_at FROM wrapped_cache').first() as any).computed_at).toBe(0); // recount on next open

    expect(await (await post(me, { ids: [a] })).json()).toEqual({ claimed: 0 }); // already held

    const other = await (await account(new Request('https://x/account/register', { method: 'POST', headers: { 'X-App-Secret': 's' }, body: JSON.stringify({ email: 'other@x.com', key: K }) }), env, 'register')).json() as any;
    expect(await (await post(other.token, { ids: [a] })).json()).toEqual({ claimed: 0 }); // the first account keeps it
    expect((await env.DB.prepare('SELECT count(*) AS n FROM wrapped_claims').first() as any).n).toBe(2);
});
