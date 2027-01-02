import type { Env } from './index';
import { authed } from './account';
import { hogql, lit, posthogReady } from './posthog';
import { spotifyToken } from './spotify';
import { DATE, UUID, ZONE, pickImage, playsBetween, who } from './wrapped';

/**
 * Listening activity: an account's listening per day, for any range of dates. PostHog holds the source events, D1
 * a copy. A sync asks PostHog only for reports that arrived since the last one. It goes by arrival time, not by the
 * day a report covers: phones upload a day when the app is next opened, up to weeks later.
 * Totals are added up in D1, because a free-plan Worker has 10 ms of CPU.
 */

const EVENT = 'daily_listening_report';
/** Reports read per step. A trimmed report is about 5 KB. */
export const PAGE = 30;
/** Each sync reads this far back again, for events PostHog made visible out of order. Repeats replace themselves by id. */
const OVERLAP_US = 3600_000_000;
/** The app is told to sync again when the last check is older than this. */
const STALE_MS = 3600_000;
/** A sync asked for sooner than this after the last one does nothing. */
const MIN_GAP_MS = 2 * 60_000;
/** The cron checks every account this often, so history is copied before PostHog's 12 months are up. */
const IDLE_MS = 7 * 86_400_000;
/** Steps per cron run: each is at most two PostHog queries. */
const CRON_STEPS = 3;
const MAX_RANGE_DAYS = 3700;

const err = (error: string, status: number) => Response.json({ error }, { status });
const num = (v: unknown) => { const n = Number(v); return Number.isFinite(n) ? n : 0; };
const int = (v: unknown) => Math.max(0, Math.round(num(v)));
const addDays = (day: string, n: number) => new Date(Date.parse(day + 'T00:00:00Z') + n * 86_400_000).toISOString().slice(0, 10);
const isDay = (d: string | null): d is string => !!d && DATE.test(d) && !Number.isNaN(Date.parse(d + 'T00:00:00Z')) && addDays(d, 0) === d;

interface State {
    cursor_us: number; page_us: number | null; page_id: string | null; est_through: string | null;
    tz: string | null; checked_at: number; rev: number;
}
const NEW: State = { cursor_us: 0, page_us: null, page_id: null, est_through: null, tz: null, checked_at: 0, rev: 0 };
type Who = { id: string; email: string };

/** Reports in arrival order: after the last one read while paging, else from a little before the cursor. */
export function reportsQuery(email: string, claimed: string[], s: Pick<State, 'cursor_us' | 'page_us' | 'page_id'>): string {
    const at = 'toUnixTimestamp64Micro(created_at)';
    const after = s.page_us != null && UUID.test(s.page_id ?? '')
        ? `(${at} > ${int(s.page_us)} OR (${at} = ${int(s.page_us)} AND toString(uuid) > ${lit(s.page_id!)}))`
        : `${at} >= ${Math.max(0, int(s.cursor_us) - OVERLAP_US)}`;
    // An artist with one Spotify id is one artist, even with a comma in the name ("Tyler, The Creator").
    return `SELECT toString(uuid) AS id, ${at} AS at, JSONExtractString(properties, 'date') AS day,
              JSONExtractString(properties, 'timezone') AS tz, JSONExtractFloat(properties, 'total_listened_ms') AS ms,
              JSONExtractInt(properties, 'plays') AS plays, JSONExtractInt(properties, 'skips') AS skips,
              JSONExtractRaw(properties, 'listened_ms_by_hour') AS hours,
              toJSONString(arrayMap(t -> tuple(JSONExtractString(t, 'title'),
                if(length(JSONExtractArrayRaw(t, 'artist_spotify_ids')) = 1, [JSONExtractString(t, 'artist')],
                  splitByString(', ', JSONExtractString(t, 'artist'))),
                JSONExtractString(t, 'spotify_id'), JSONExtractString(t, 'album_spotify_id'),
                JSONExtractInt(t, 'listened_ms'), JSONExtractInt(t, 'plays')), JSONExtractArrayRaw(properties, 'tracks'))) AS songs
            FROM events WHERE event = '${EVENT}' AND ${who(email, claimed)} AND ${after}
            ORDER BY at, id LIMIT ${PAGE}`;
}

/**
 * One row per estimated day, in the shape of a report. See playsBetween for what the estimate is.
 * Event properties are Nullable, which splitByString and sumForEach refuse. round, not toInt: HogQL's toInt makes a fraction null.
 */
export function estimateQuery(email: string, claimed: string[], tz: string, from: string, until: string): string {
    return `SELECT toString(d) AS day, sum(song_ms) AS ms, sum(n) AS plays, sumForEach(song_hours) AS hours,
              toJSONString(groupArray(tuple(t, splitByString(', ', a), '', '', round(song_ms), n))) AS songs
            FROM (
              SELECT d, ifNull(any(title), '') AS t, ifNull(any(artist), '') AS a, sum(play_ms) AS song_ms, count() AS n, sumForEach(play_hours) AS song_hours
              FROM (SELECT day AS d, title, artist, ifNull(ms, 0.0) AS play_ms, arrayMap(i -> if(i = hour, ifNull(ms, 0.0), 0.0), range(24)) AS play_hours
                    FROM ${playsBetween(email, claimed, tz, from, until)})
              GROUP BY d, lower(trimBoth(title)), lower(trimBoth(artist))
            ) GROUP BY d ORDER BY d LIMIT 100`;
}

/** The first song start PostHog still has, and the newest time zone. One row even with no events. */
export const firstPlayQuery = (email: string, claimed: string[]) =>
    `SELECT count() AS n, toString(toDate(min(timestamp))) AS first, argMax(toString(properties.$timezone), timestamp) AS tz
     FROM events WHERE event = 'song_played' AND ${who(email, claimed)}`;

/** A JSON array as text, or [other] when the phone sent something else: D1's json_each fails on bad JSON. */
function arrayText(v: unknown, other: string): string {
    if (Array.isArray(v)) return JSON.stringify(v);
    try { return Array.isArray(JSON.parse(String(v))) ? String(v) : other; } catch { return other; }
}

type Report = { id: string; day: string; estimated: 0 | 1; ms: number; plays: number; skips: number; hours: string; songs: string };

/** Stores rows and the new state together, so the cursor never moves past a report that was not saved. */
async function save(env: Env, user: string, was: State, next: State, rows: Report[]): Promise<void> {
    const put = env.DB.prepare(`INSERT INTO activity_reports (user_id, id, day, estimated, ms, plays, skips, hours, songs)
        SELECT ?, ?, ?, ?, ?, ?, ?, ?, ? WHERE EXISTS (SELECT 1 FROM users WHERE id = ?)
        ON CONFLICT (user_id, id) DO UPDATE SET ms = excluded.ms, plays = excluded.plays, skips = excluded.skips,
          hours = excluded.hours, songs = excluded.songs
        WHERE excluded.estimated = 1 AND excluded.plays >= activity_reports.plays`);
    // A report never changes. An estimate may grow when an install id is added, but must not shrink as PostHog forgets.
    await env.DB.batch([
        ...rows.map(r => put.bind(user, r.id, r.day, r.estimated, r.ms, r.plays, r.skips, r.hours, r.songs, user)),
        env.DB.prepare(`INSERT INTO activity_sync (user_id, cursor_us, page_us, page_id, est_through, tz, checked_at, rev)
            SELECT ?, ?, ?, ?, ?, ?, ?, ? WHERE EXISTS (SELECT 1 FROM users WHERE id = ?)
            ON CONFLICT (user_id) DO UPDATE SET cursor_us = max(activity_sync.cursor_us, excluded.cursor_us),
              page_us = excluded.page_us, page_id = excluded.page_id, est_through = excluded.est_through,
              tz = excluded.tz, checked_at = excluded.checked_at
            WHERE activity_sync.rev = excluded.rev`)
            .bind(user, next.cursor_us, next.page_us, next.page_id, next.est_through, next.tz, next.checked_at, was.rev, user),
    ]);
}

const loadState = async (env: Env, user: string): Promise<State> =>
    (await env.DB.prepare('SELECT cursor_us, page_us, page_id, est_through, tz, checked_at, rev FROM activity_sync WHERE user_id = ?')
        .bind(user).first<State>()) ?? NEW;

const lastSettled = (now: number) => addDays(new Date(now).toISOString().slice(0, 10), -2);

/** Estimated days are needed up to here (exclusive): the first measured day, or two days ago while there is none. */
async function estimateEnd(env: Env, user: string, now: number): Promise<string> {
    const first = await env.DB.prepare('SELECT min(day) AS day FROM activity_reports WHERE user_id = ? AND estimated = 0')
        .bind(user).first<{ day: string | null }>();
    return first?.day ?? lastSettled(now);
}

/**
 * One step of copying: a page of new reports, or else up to a month of estimated days, oldest first.
 * Returns whether there is more to do, or null when PostHog failed (nothing is changed then).
 */
export async function syncStep(env: Env, user: Who, now: number): Promise<{ more: boolean; added: number } | null> {
    const s = await loadState(env, user.id);
    const { results: claims } = await env.DB.prepare('SELECT distinct_id FROM wrapped_claims WHERE user_id = ?')
        .bind(user.id).all<{ distinct_id: string }>();
    const claimed = (claims ?? []).map(c => c.distinct_id);

    if (s.page_us != null || now - s.checked_at >= MIN_GAP_MS) {
        const rows = await hogql(env, reportsQuery(user.email, claimed, s));
        if (!rows) return null;
        const next: State = { ...s };
        const reports: Report[] = [];
        for (const [id, at, day, tz, ms, plays, skips, hours, songs] of rows) {
            next.cursor_us = Math.max(next.cursor_us, int(at));
            if (tz && ZONE.test(String(tz))) next.tz = String(tz);
            if (!isDay(String(day))) continue;
            reports.push({
                id: String(id), day: String(day), estimated: 0, ms: int(ms), plays: int(plays), skips: int(skips),
                hours: arrayText(hours, '[]'), songs: arrayText(songs, '[]'),
            });
        }
        const last = rows.length >= PAGE ? rows[rows.length - 1] : null;
        next.page_us = last ? int(last[1]) : null;
        next.page_id = last ? String(last[0]) : null;
        if (!last) next.checked_at = now;
        await save(env, user.id, s, next, reports);
        if (last) return { more: true, added: reports.length };
        const end = await estimateEnd(env, user.id, now);
        return { more: !next.est_through || next.est_through < end, added: reports.length };
    }

    const end = await estimateEnd(env, user.id, now);
    if (s.est_through && s.est_through >= end) return { more: false, added: 0 };
    let from = s.est_through, tz = s.tz;
    if (!from) {
        const first = await hogql(env, firstPlayQuery(user.email, claimed));
        if (!first) return null;
        const [n, day, zone] = first[0] ?? [];
        tz ??= zone && ZONE.test(String(zone)) ? String(zone) : null;
        // A day early: the local day can be the one before PostHog's.
        from = num(n) && isDay(String(day)) ? addDays(String(day), -1) : end;
    }
    const month = addDays(from, 31), until = month < end ? month : end;
    let reports: Report[] = [];
    if (from < until) {
        const rows = await hogql(env, estimateQuery(user.email, claimed, tz ?? 'UTC', from, until));
        if (!rows) return null;
        reports = rows.filter(r => isDay(String(r[0]))).map(([day, ms, plays, hours, songs]) => ({
            id: `est:${day}`, day: String(day), estimated: 1, ms: int(ms), plays: int(plays), skips: 0,
            hours: arrayText(hours, '[]'), songs: arrayText(songs, '[]'),
        }));
    }
    const through = from < until ? until : end;
    await save(env, user.id, s, { ...s, tz, est_through: through }, reports);
    return { more: through < end, added: reports.length };
}

/** The account gained install ids, whose events arrived long ago: read everything again. Rows already here stay. */
export async function restartActivity(env: Env, userId: string): Promise<void> {
    await env.DB.prepare(`UPDATE activity_sync SET cursor_us = 0, page_us = NULL, page_id = NULL, est_through = NULL,
        checked_at = 0, rev = rev + 1 WHERE user_id = ?`).bind(userId).run();
}

/**
 * Cron: works on one random account that is new, mid-import, or unchecked for a week. ACTIVITY_IMPORT says whose
 * history it may copy: "all", or one account's id. Anything else, or nothing, is off.
 */
export async function importNext(env: Env, now = Date.now()): Promise<void> {
    const scope = env.ACTIVITY_IMPORT;
    if (!posthogReady(env) || !scope || scope === 'off') return;
    const user = await env.DB.prepare(`SELECT u.id, u.email FROM users u LEFT JOIN activity_sync a ON a.user_id = u.id
        WHERE (?1 = 'all' OR u.id = ?1) AND (a.user_id IS NULL OR a.page_us IS NOT NULL OR a.est_through IS NULL OR a.checked_at < ?2
          OR a.est_through < coalesce((SELECT min(day) FROM activity_reports r WHERE r.user_id = u.id AND r.estimated = 0), ?3))
        ORDER BY RANDOM() LIMIT 1`).bind(scope, now - IDLE_MS, lastSettled(now)).first<Who>();
    if (!user) return;
    let added = 0;
    for (let i = 0; i < CRON_STEPS; i++) {
        const step = await syncStep(env, user, now);
        if (!step) { console.warn('activity import: PostHog failed'); return; }
        added += step.added;
        if (!step.more) break;
    }
    console.log(`activity import: ${added} days stored`);
}

async function signedIn(request: Request, env: Env): Promise<Who | Response> {
    if (request.headers.get('X-App-Secret') !== env.APP_SECRET) return err('Unauthorized', 401);
    const me = await authed(request, env);
    const user = me && await env.DB.prepare('SELECT id, email FROM users WHERE id = ?').bind(me.userId).first<Who>();
    return user || err('Logged out. Log in again.', 401);
}

/** `POST /account/activity/sync`: one step. The app calls again while `more` is true. */
export async function syncActivity(request: Request, env: Env, now = Date.now()): Promise<Response> {
    const user = await signedIn(request, env);
    if (user instanceof Response) return user;
    if (!posthogReady(env)) return err('Listening activity is not set up yet', 503);
    const step = await syncStep(env, user, now);
    return step ? Response.json(step) : err('Could not check for new listening. Try again later.', 502);
}

/** This account's rows between two days. An estimated day counts only before the first measured one. */
const ROWS = `r AS (SELECT * FROM activity_reports WHERE user_id = ?1 AND estimated = 0 AND day BETWEEN ?2 AND ?3
    UNION ALL SELECT * FROM activity_reports WHERE user_id = ?1 AND estimated = 1 AND day BETWEEN ?2 AND ?3
      AND day < coalesce((SELECT min(day) FROM activity_reports WHERE user_id = ?1 AND estimated = 0), '9999'))`;
const SONGS = `${ROWS}, s AS (SELECT json_extract(j.value, '$[0]') AS title, json_extract(j.value, '$[1]') AS artists,
    json_extract(j.value, '$[2]') AS spotify_id, json_extract(j.value, '$[3]') AS album_id,
    json_extract(j.value, '$[4]') AS ms, json_extract(j.value, '$[5]') AS plays FROM r, json_each(r.songs) j)`;

type Album = { id: string; name: string; image: string | null };

/** Names and covers for these albums, from D1, asking Spotify once for the ones not seen before. Optional: may miss some. */
async function albumNames(env: Env, ids: string[]): Promise<Map<string, Album>> {
    const want = [...new Set(ids.filter(id => /^[0-9A-Za-z]{22}$/.test(id)))];
    const out = new Map<string, Album>();
    if (!want.length) return out;
    const { results } = await env.DB.prepare('SELECT id, name, image FROM album_names WHERE id IN (SELECT value FROM json_each(?))')
        .bind(JSON.stringify(want)).all<Album>();
    for (const a of results ?? []) out.set(a.id, a);
    const missing = want.filter(id => !out.has(id)).slice(0, 20); // Spotify's limit for one call
    if (!missing.length) return out;
    try {
        const tok = await spotifyToken(env);
        if (!tok) return out;
        const res = await fetch(`https://api.spotify.com/v1/albums?ids=${missing.join(',')}`, {
            headers: { Authorization: 'Bearer ' + tok.token }, signal: AbortSignal.timeout(4000),
        });
        if (!res.ok) { console.warn(`activity albums: HTTP ${res.status}`); return out; }
        const { albums } = await res.json<{ albums?: ({ id: string; name: string; images?: { url: string; width?: number | null }[] } | null)[] }>();
        const found = (albums ?? []).filter(a => a != null).map(a => ({ id: a.id, name: a.name, image: pickImage(a.images) ?? null }));
        for (const a of found) out.set(a.id, a);
        if (found.length) await env.DB.batch(found.map(a =>
            env.DB.prepare('INSERT OR REPLACE INTO album_names (id, name, image) VALUES (?, ?, ?)').bind(a.id, a.name, a.image)));
    } catch (e) { console.warn(`activity albums: ${e instanceof Error ? e.name : 'error'}`); }
    return out;
}

/**
 * `GET /account/activity?from=&to=[&prev_from=&prev_to=]`, local days, both ends included. Answers from D1 only;
 * `stale` asks the app to sync and load again. `prev` is the total of the second range, for the comparison.
 */
export async function activity(request: Request, env: Env, now = Date.now()): Promise<Response> {
    const user = await signedIn(request, env);
    if (user instanceof Response) return user;
    const q = new URL(request.url).searchParams;
    const from = q.get('from'), to = q.get('to'), prevFrom = q.get('prev_from'), prevTo = q.get('prev_to');
    if (!isDay(from) || !isDay(to) || from > to || addDays(from, MAX_RANGE_DAYS) < to) return err('Bad dates', 400);
    const compare = isDay(prevFrom) && isDay(prevTo) && prevFrom <= prevTo;
    const all = async (sql: string, a = from, b = to) =>
        (await env.DB.prepare(sql).bind(user.id, a, b).all<Record<string, unknown>>()).results ?? [];

    const [state, days, hours, songs, artists, albums, prev, bounds] = await Promise.all([
        loadState(env, user.id),
        all(`WITH ${ROWS} SELECT day, sum(ms) AS ms, sum(plays) AS plays, sum(skips) AS skips, max(estimated) AS estimated FROM r GROUP BY day ORDER BY day`),
        all(`WITH ${ROWS} SELECT j.key AS hour, sum(j.value) AS ms FROM r, json_each(r.hours) j WHERE j.key < 24 GROUP BY j.key`),
        all(`WITH ${SONGS} SELECT title, artists, max(spotify_id) AS spotify_id, max(album_id) AS album_id, sum(ms) AS ms, sum(plays) AS plays,
               count(*) OVER () AS total FROM s GROUP BY lower(trim(title)), lower(artists) ORDER BY ms DESC, title LIMIT 50`),
        all(`WITH ${SONGS} SELECT max(a.value) AS name, sum(s.ms) AS ms, sum(s.plays) AS plays FROM s, json_each(s.artists) a
             WHERE trim(a.value) != '' GROUP BY lower(trim(a.value)) ORDER BY ms DESC, name LIMIT 20`),
        all(`WITH ${SONGS} SELECT album_id AS id, sum(ms) AS ms, sum(plays) AS plays FROM s WHERE album_id != ''
             GROUP BY album_id ORDER BY ms DESC, id LIMIT 10`),
        compare ? all(`WITH ${ROWS} SELECT coalesce(sum(ms), 0) AS ms, coalesce(sum(plays), 0) AS plays FROM r`, prevFrom, prevTo) : [],
        env.DB.prepare(`SELECT (SELECT min(day) FROM activity_reports WHERE user_id = ?1 AND estimated = 0) AS measured,
            (SELECT min(day) FROM activity_reports WHERE user_id = ?1 AND estimated = 1) AS estimated,
            (SELECT max(day) FROM activity_reports WHERE user_id = ?1 AND estimated = 0) AS last`)
            .bind(user.id).first<{ measured: string | null; estimated: string | null; last: string | null }>(),
    ]);
    const names = await albumNames(env, [...albums.map(a => String(a.id)), ...songs.slice(0, 20).map(s => String(s.album_id))]);
    const byHour = new Array(24).fill(0);
    for (const h of hours) byHour[num(h.hour)] = num(h.ms);
    const measured = bounds?.measured ?? null, estimated = bounds?.estimated ?? null;
    const importing = state.page_us != null || !state.est_through || state.est_through < (measured ?? lastSettled(now));
    const sum = (k: string) => days.reduce((t, d) => t + num(d[k]), 0);
    return Response.json({
        from, to, ms: sum('ms'), plays: sum('plays'), skips: sum('skips'), songs: num(songs[0]?.total),
        days: days.map(d => ({ day: d.day, ms: num(d.ms), plays: num(d.plays) })),
        hours: byHour,
        top_songs: songs.map(s => ({
            title: s.title, artist: (JSON.parse(String(s.artists)) as unknown[]).join(', '), spotify_id: s.spotify_id || null,
            image: names.get(String(s.album_id))?.image ?? null, ms: num(s.ms), plays: num(s.plays),
        })),
        top_artists: artists.map(a => ({ name: a.name, ms: num(a.ms), plays: num(a.plays) })),
        top_albums: albums.filter(a => names.has(String(a.id))).map(a => {
            const n = names.get(String(a.id))!;
            return { id: n.id, name: n.name, image: n.image, ms: num(a.ms), plays: num(a.plays) };
        }),
        prev: compare ? { ms: num(prev[0]?.ms), plays: num(prev[0]?.plays) } : null,
        first_day: estimated && measured ? (estimated < measured ? estimated : measured) : estimated ?? measured,
        last_day: bounds?.last ?? null,
        // Days before this are estimated from song starts. With no measured day yet, all of them are.
        estimated_before: estimated && (!measured || estimated < measured) ? measured ?? '9999-12-31' : null,
        synced_at: state.checked_at,
        importing,
        stale: importing || now - state.checked_at > STALE_MS,
    });
}
