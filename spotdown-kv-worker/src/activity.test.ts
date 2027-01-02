import { afterEach, expect, test } from 'bun:test';
import { Database } from 'bun:sqlite';
import { readFileSync } from 'fs';
import { PAGE, activity, importNext, reportsQuery, syncActivity, syncStep } from './activity';
import { account } from './account';
import { claimInstalls } from './wrapped';

const DAY = 86_400_000;
const NOW = Date.UTC(2027, 0, 2, 12);
const ME = 'me@x.com';
const ALBUM = 'a'.repeat(22);

function fakeEnv() {
    const db = new Database(':memory:');
    for (const f of ['0004_accounts.sql', '0005_wrapped_cache.sql', '0006_wrapped_claims.sql', '0009_activity.sql']) db.exec(readFileSync(new URL(`../migrations/${f}`, import.meta.url), 'utf8'));
    const stmt = (sql: string, args: unknown[] = []): any => ({
        bind: (...a: unknown[]) => stmt(sql, a),
        first: async () => db.query(sql).get(...(args as any[])) ?? null,
        all: async () => ({ results: db.query(sql).all(...(args as any[])) }),
        run: async () => ({ meta: { changes: db.query(sql).run(...(args as any[])).changes } }),
        now: () => db.query(sql).run(...(args as any[])),
    });
    const kv = new Map<string, string>([['spotify', JSON.stringify({ token: 't', exp: Date.now() + 3_000_000 })]]);
    return {
        db, APP_SECRET: 's', POSTHOG_API_HOST: 'https://ph', POSTHOG_PROJECT_ID: '1', POSTHOG_PERSONAL_API_KEY: 'k', ACTIVITY_IMPORT: 'all',
        // D1 runs a batch as one transaction
        DB: { prepare: (sql: string) => stmt(sql), batch: async (list: any[]) => db.transaction(() => list.map(s => s.now()))() },
        KV: { get: async (k: string, t?: string) => (kv.has(k) ? (t === 'json' ? JSON.parse(kv.get(k)!) : kv.get(k)) : null), put: async () => {} },
    } as any;
}

async function login(env: any): Promise<{ token: string; user: { id: string; email: string } }> {
    const res = await account(new Request('https://x/account/register', { method: 'POST', headers: { 'X-App-Secret': 's' }, body: JSON.stringify({ email: ME, key: '1'.repeat(64) }) }), env, 'register');
    return { token: (await res.json() as any).token, user: env.db.query('SELECT id, email FROM users').get() };
}
const auth = (token: string) => ({ 'X-App-Secret': 's', Authorization: `Bearer ${token}` });
const get = async (env: any, token: string, q: string, now = NOW) =>
    (await activity(new Request('https://x/account/activity?' + q, { headers: auth(token) }), env, now)).json() as Promise<any>;

interface Ev { n: number; at: number; day: string; ms?: number; songs?: unknown[] }
const uuid = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
const song = (title: string, ms: number, plays = 1, artists = ['A']) => [title, artists, 'sp-' + title, ALBUM, ms, plays];

/** PostHog stand-in that really filters, orders and limits the reports the way the query asks. */
function stub(o: { events: Ev[]; first?: string; est?: (from: string, until: string) => unknown[][]; fail?: boolean }) {
    const sent: string[] = [];
    globalThis.fetch = (async (url: any, init: any) => {
        if (String(url).includes('/albums')) return Response.json({ albums: [{ id: ALBUM, name: 'Album', images: [{ url: 'cover', width: 300 }] }] });
        if (!String(url).startsWith('https://ph/')) throw new Error('unexpected ' + url);
        const sql: string = JSON.parse(init.body).query.query;
        sent.push(sql);
        if (o.fail) return new Response('no', { status: 400 });
        if (sql.includes('argMax')) return Response.json({ results: [[o.first ? 1 : 0, o.first ?? '1970-01-01', 'Asia/Kolkata']] });
        if (sql.includes('sumForEach')) {
            const from = /day >= toDate\('(.*?)'\)/.exec(sql)![1], until = /day < toDate\('(.*?)'\)/.exec(sql)![1];
            return Response.json({ results: o.est?.(from, until) ?? [] });
        }
        const page = /> (\d+) OR .*? > '(.*?)'\)/.exec(sql), since = /created_at\) >= (\d+)/.exec(sql);
        const hit = o.events.filter(e => page ? e.at > +page[1] || (e.at === +page[1] && uuid(e.n) > page[2]) : e.at >= +since![1])
            .sort((a, b) => a.at - b.at || a.n - b.n).slice(0, PAGE);
        return Response.json({ results: hit.map(e => [uuid(e.n), e.at, e.day, 'Asia/Kolkata', e.ms ?? 60000, 2, 1,
            JSON.stringify(Array.from({ length: 24 }, (_, i) => i === 20 ? e.ms ?? 60000 : 0)), JSON.stringify(e.songs ?? [song('x', e.ms ?? 60000, 2)])]) });
    }) as any;
    return sent;
}
const realFetch = globalThis.fetch;
afterEach(() => { globalThis.fetch = realFetch; });

const us = (iso: string) => Date.parse(iso) * 1000;
async function drain(env: any, user: any, now = NOW) {
    let steps = 0;
    for (;;) {
        const s = await syncStep(env, user, now);
        expect(s).not.toBeNull();
        if (!s!.more) return steps + 1;
        if (++steps > 50) throw new Error('never finished');
    }
}
const count = (env: any, where = '1') => env.db.query(`SELECT count(*) AS n FROM activity_reports WHERE ${where}`).get().n;

test('a report that arrives weeks late is still picked up, and nothing is fetched or counted twice', async () => {
    const env = fakeEnv(); const { token, user } = await login(env);
    const events: Ev[] = [{ n: 1, at: us('2026-12-30T10:00:00Z'), day: '2026-12-29' }];
    const sent = stub({ events });
    await drain(env, user);
    // Covers a day long before the last sync, but arrived after it.
    events.push({ n: 2, at: us('2027-01-02T13:00:00Z'), day: '2026-12-14', ms: 120000 });
    const later = NOW + 2 * 3600_000;
    sent.length = 0;
    await drain(env, user, later);
    expect(sent[0]).toContain(`>= ${us('2026-12-30T09:00:00Z')}`); // an hour before the newest report, not the whole history
    const r = await get(env, token, 'from=2026-12-01&to=2026-12-31', later);
    expect(r.days).toEqual([{ day: '2026-12-14', ms: 120000, plays: 2 }, { day: '2026-12-29', ms: 60000, plays: 2 }]);
    expect(r.ms).toBe(180000);
    expect(r.stale).toBe(false);
});

test('reads every page when more reports arrive at one moment than fit on a page', async () => {
    const env = fakeEnv(); const { user } = await login(env);
    const at = us('2026-12-30T10:00:00Z');
    stub({ events: Array.from({ length: PAGE * 2 + 5 }, (_, i) => ({ n: i + 1, at, day: '2026-12-01' })) });
    await drain(env, user);
    expect(count(env)).toBe(PAGE * 2 + 5);
});

test('two reports for one day add up, and songs, artists, albums and hours are totalled', async () => {
    const env = fakeEnv(); const { token, user } = await login(env);
    stub({ events: [
        { n: 1, at: 1e15, day: '2026-12-29', ms: 60000, songs: [song('x', 40000, 1, ['A', 'B']), song('y', 20000)] },
        { n: 2, at: 1.1e15, day: '2026-12-29', ms: 30000, songs: [song('X', 30000, 1, ['a', 'b'])] },
        { n: 3, at: 1.2e15, day: '2026-12-22', ms: 50000 },
    ] });
    await drain(env, user);
    const r = await get(env, token, 'from=2026-12-28&to=2027-01-03&prev_from=2026-12-21&prev_to=2026-12-27');
    expect(r.days).toEqual([{ day: '2026-12-29', ms: 90000, plays: 4 }]);
    expect(r.songs).toBe(2);
    expect(r.top_songs[0]).toMatchObject({ ms: 70000, plays: 2, image: 'cover' });
    expect(r.top_songs[0].artist.toLowerCase()).toBe('a, b');
    expect(r.top_artists.map((a: any) => [a.name.toLowerCase(), a.ms])).toEqual([['a', 90000], ['b', 70000]]);
    expect(r.top_albums).toEqual([{ id: ALBUM, name: 'Album', image: 'cover', ms: 90000, plays: 3 }]);
    expect(r.hours[20]).toBe(90000);
    expect(r.prev).toEqual({ ms: 50000, plays: 2 });
});

const estimate = (from: string, until: string) => {
    const out: unknown[][] = [];
    for (let t = Date.parse(from); t < Date.parse(until); t += DAY) out.push([new Date(t).toISOString().slice(0, 10), 1000, 1, new Array(24).fill(0), JSON.stringify([song('old', 1000)])]);
    return out;
};

test('estimates every day before the first report, month by month, and never past it', async () => {
    const env = fakeEnv(); const { token, user } = await login(env);
    const sent = stub({ events: [{ n: 1, at: 1e15, day: '2026-11-23' }], first: '2026-09-10', est: estimate });
    await drain(env, user);
    expect(env.db.query('SELECT min(day) AS a, max(day) AS b, count(*) AS n FROM activity_reports WHERE estimated = 1').get())
        .toEqual({ a: '2026-09-09', b: '2026-11-22', n: 75 });
    expect(sent.filter(s => s.includes('argMax')).length).toBe(1);
    const r = await get(env, token, 'from=2026-09-01&to=2026-12-31');
    expect(r.estimated_before).toBe('2026-11-23');
    expect(r.first_day).toBe('2026-09-09');
    expect(r.ms).toBe(75 * 1000 + 60000);
    expect(r.importing).toBe(false);
});

test('a measured day that turns up inside the estimated period replaces the estimates from there on', async () => {
    const env = fakeEnv(); const { token, user } = await login(env);
    const events: Ev[] = [{ n: 1, at: 1e15, day: '2026-11-23' }];
    stub({ events, first: '2026-11-15', est: estimate });
    await drain(env, user);
    events.push({ n: 2, at: 1.1e15, day: '2026-11-20', ms: 7000 });
    await drain(env, user, NOW + DAY);
    const r = await get(env, token, 'from=2026-11-19&to=2026-11-23', NOW + DAY);
    expect(r.days.map((d: any) => [d.day, d.ms])).toEqual([['2026-11-19', 1000], ['2026-11-20', 7000], ['2026-11-23', 60000]]);
});

test('without reports the estimate follows along, then closes the gap once the first report arrives', async () => {
    const env = fakeEnv(); const { user } = await login(env);
    const events: Ev[] = [];
    const none = fakeEnv(); const other = await login(none); // an account that never played anything
    globalThis.fetch = (async (_: any, i: any) => Response.json({ results: i.body.includes('argMax') ? [[0, '1970-01-01', null]] : [] })) as any;
    await drain(none, other.user);
    expect(none.db.query('SELECT tz FROM activity_sync').get().tz).toBeNull();
    stub({ events, first: '2026-12-20', est: estimate });
    await drain(env, user);
    expect(env.db.query('SELECT max(day) AS d FROM activity_reports').get().d).toBe('2026-12-30');
    events.push({ n: 1, at: us('2027-01-10T00:00:00Z'), day: '2027-01-09' });
    await drain(env, user, NOW + 8 * DAY);
    expect(env.db.query('SELECT max(day) AS d FROM activity_reports WHERE estimated = 1').get().d).toBe('2027-01-08');
});

test('a PostHog failure changes nothing', async () => {
    const env = fakeEnv(); const { token, user } = await login(env);
    stub({ events: [{ n: 1, at: 1e15, day: '2026-12-29' }] });
    await drain(env, user);
    const before = env.db.query('SELECT * FROM activity_sync').get();
    stub({ events: [], fail: true });
    expect(await syncStep(env, user, NOW + DAY)).toBeNull();
    expect(env.db.query('SELECT * FROM activity_sync').get()).toEqual(before);
    const res = await syncActivity(new Request('https://x/account/activity/sync', { method: 'POST', headers: auth(token) }), env, NOW + DAY);
    expect(res.status).toBe(502);
    expect((await get(env, token, 'from=2026-12-29&to=2026-12-29')).ms).toBe(60000);
});

test('asking again within two minutes sends nothing to PostHog', async () => {
    const env = fakeEnv(); const { user } = await login(env);
    const sent = stub({ events: [{ n: 1, at: 1e15, day: '2026-12-29' }] });
    await drain(env, user);
    sent.length = 0;
    expect(await syncStep(env, user, NOW + 60_000)).toEqual({ more: false, added: 0 });
    expect(sent.length).toBe(0);
});

test('a newly claimed install id restarts the copy, even while a sync is running', async () => {
    const env = fakeEnv(); const { token, user } = await login(env);
    const events: Ev[] = [{ n: 1, at: 2e15, day: '2026-12-29' }];
    stub({ events });
    await drain(env, user);
    const claim = () => claimInstalls(new Request('https://x/account/installs', { method: 'POST', headers: auth(token), body: JSON.stringify({ ids: [uuid(77)] }) }), env);
    // The claim lands between this sync's read and its write.
    const inner = globalThis.fetch;
    let claimed = false;
    globalThis.fetch = (async (u: any, i: any) => { const r = await inner(u, i); if (!claimed) { claimed = true; await claim(); } return r; }) as any;
    await syncStep(env, user, NOW + DAY);
    expect(env.db.query('SELECT cursor_us, checked_at, rev FROM activity_sync').get()).toEqual({ cursor_us: 0, checked_at: 0, rev: 1 });
    events.push({ n: 2, at: 1e15, day: '2026-12-02' }); // old event, now visible through the claimed id
    await drain(env, user, NOW + DAY);
    expect(count(env, 'estimated = 0')).toBe(2);
});

test('estimates do not shrink when PostHog has forgotten part of a day', async () => {
    const env = fakeEnv(); const { user } = await login(env);
    const first = '2026-12-20';
    stub({ events: [], first, est: () => [['2026-12-25', 9000, 9, [], '[]']] });
    await drain(env, user);
    env.db.query('UPDATE activity_sync SET est_through = NULL').run();
    stub({ events: [], first, est: () => [['2026-12-25', 3000, 3, [], '[]']] });
    await drain(env, user);
    expect(env.db.query("SELECT ms FROM activity_reports WHERE id = 'est:2026-12-25'").get().ms).toBe(9000);
});

test('bad JSON or a bad date in a report does not break the account', async () => {
    const env = fakeEnv(); const { token, user } = await login(env);
    globalThis.fetch = (async (_: any, init: any) => Response.json({ results: JSON.parse(init.body).query.query.includes('arrayMap(t') ? [
        [uuid(1), 1e15, 'yesterday', '', 5, 1, 0, '[]', '[]'],
        [uuid(2), 1.1e15, '2026-12-29', "x'; DROP", 5000, 1, 0, 'nope', '{broken'],
    ] : [[0, '1970-01-01', '']] })) as any;
    await drain(env, user);
    const r = await get(env, token, 'from=2026-12-29&to=2026-12-29');
    expect([r.ms, r.songs, r.top_songs]).toEqual([5000, 0, []]);
});

test('accounts are kept apart, and a deleted account leaves nothing behind', async () => {
    const env = fakeEnv(); const { token, user } = await login(env);
    stub({ events: [{ n: 1, at: 1e15, day: '2026-12-29' }] });
    await drain(env, user);
    env.db.query("INSERT INTO activity_reports VALUES ('other', 'z', '2026-12-29', 0, 5, 1, 0, '[]', '[]')").run();
    expect((await get(env, token, 'from=2026-12-29&to=2026-12-29')).ms).toBe(60000);
    await account(new Request('https://x/account/delete', { method: 'POST', headers: auth(token), body: JSON.stringify({ key: '1'.repeat(64) }) }), env, 'delete');
    await syncStep(env, user, NOW + DAY); // a sync that was still running
    expect(count(env, "user_id != 'other'")).toBe(0);
    expect(env.db.query('SELECT count(*) AS n FROM activity_sync').get().n).toBe(0);
});

test('needs the app secret, a login and real dates', async () => {
    const env = fakeEnv(); const { token } = await login(env);
    const q = '?from=2026-12-01&to=2026-12-02';
    expect((await activity(new Request('https://x/a' + q), env)).status).toBe(401);
    expect((await activity(new Request('https://x/a' + q, { headers: { 'X-App-Secret': 's' } }), env)).status).toBe(401);
    for (const bad of ['', '?from=2026-12-02&to=2026-12-01', '?from=2026-02-30&to=2026-03-01', '?from=1900-01-01&to=2026-12-01'])
        expect((await activity(new Request('https://x/a' + bad, { headers: auth(token) }), env)).status).toBe(400);
});

test('the cron finishes a long import over several runs, then leaves the account alone for a week', async () => {
    const env = fakeEnv(); await login(env);
    const sent = stub({ events: [{ n: 1, at: 1e15, day: '2026-11-23' }], first: '2026-01-05', est: estimate });
    for (let i = 0; i < 8; i++) await importNext(env, NOW + i * 600_000);
    expect(count(env, 'estimated = 1')).toBe((Date.parse('2026-11-23') - Date.parse('2026-01-04')) / DAY);
    sent.length = 0;
    await importNext(env, NOW + DAY);
    expect(sent.length).toBe(0);
    await importNext(env, NOW + 9 * DAY);
    expect(sent.length).toBeGreaterThan(0);
});

test('the cron copies only the account it is limited to, and nothing when off or unset', async () => {
    const env = fakeEnv(); const { user } = await login(env);
    for (let i = 0; i < 8; i++) env.db.query("INSERT INTO users VALUES (?, ?, '', '', '', 0, 0, 0)").run('u' + i, `u${i}@x.com`);
    const sent = stub({ events: [{ n: 1, at: 1e15, day: '2026-12-29' }] });
    for (const off of ['off', undefined, '', 'nobody']) { env.ACTIVITY_IMPORT = off; await importNext(env, NOW); }
    expect(sent.length).toBe(0);
    env.ACTIVITY_IMPORT = user.id;
    for (let i = 0; i < 5; i++) await importNext(env, NOW);
    expect(env.db.query('SELECT user_id FROM activity_sync').all()).toEqual([{ user_id: user.id }]);
});

test('the query holds only this account and escapes the email', () => {
    const q = reportsQuery("o'brien@x.com", [uuid(5), "bad' OR 1"], { cursor_us: 0, page_us: null, page_id: null });
    expect(q).toContain("'o\\'brien@x.com'");
    expect(q).toContain(uuid(5));
    expect(q).not.toContain('OR 1');
});
