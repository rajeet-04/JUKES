import type { Env } from './index';
import { authed } from './account';
import { hogql, lit, posthogReady } from './posthog';
import { spotifyToken } from './spotify';
import { restartActivity } from './activity';

/**
 * Wrapped: the year in listening for one account, read back from the daily_listening_report events the app
 * posts straight to PostHog. The aggregation runs inside PostHog (HogQL), because a free-plan Worker has about
 * 10 ms of CPU and a year of reports is far more JSON than that. Names and genres come from Spotify by id.
 * One row per account and year is cached in D1; past years settle before the result is frozen.
 */

const EVENT = 'daily_listening_report';
const MIN_YEAR = 2026;
const FRESH_MS = 6 * 3600_000;
const EMPTY_FRESH_MS = 3600_000;
/** A refresh the app asks for is skipped if the copy is younger than this, so retries cannot hammer PostHog. */
const MIN_REFRESH_MS = 10 * 60_000;
/** The nightly precompute redoes a snapshot once it is this old: about once a night, wherever in the window it ran. */
const NIGHTLY_AGE_MS = 20 * 3600_000;
/** The precompute counts only accounts signed in on a phone that reached us this recently (sessions.seen_at). */
const ACTIVE_MS = 30 * 86_400_000;
/** Days of a closed year still arrive after it ends (the app uploads a day only once it is over, and on its next open). */
const YEAR_SETTLE_MS = 14 * 86_400_000;

/** A past year's result is final only if it was computed after late uploads had a chance to land. */
export const isFinal = (year: number, computedAt: number) => computedAt >= Date.UTC(year + 1, 0, 1) + YEAR_SETTLE_MS;
// PostHog's 12-month retention drops whole UTC months. January can disappear starting in February.
const retentionCutoff = (year: number) => Date.UTC(year + 1, 1, 1);

const PLAY = 'song_played';
export const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
// An IANA zone name only: it goes into the SQL as a constant (toTimeZone needs one).
export const ZONE = /^[A-Za-z][A-Za-z0-9_+-]*(\/[A-Za-z0-9_+-]+){0,2}$/;
/** A report's local date. The phone writes it, so it is checked before it reaches a query or the calendar. */
export const DATE = /^\d{4}-\d{2}-\d{2}$/;

/**
 * The account's events. It matches the person, not just the email: events sent anonymously before the login
 * were merged into the account's person and keep their old distinct id. Claimed ids are old install ids that
 * PostHog never linked to the person (wrapped_claims).
 */
export function who(email: string, claimed: string[] = []): string {
    const ids = claimed.filter(id => UUID.test(id));
    return `(distinct_id = ${lit(email)}
            OR person_id IN (SELECT person_id FROM person_distinct_ids WHERE distinct_id = ${lit(email)})${ids.length ? `
            OR distinct_id IN (${ids.map(lit).join(', ')})` : ''})`;
}

/** Every report query reads only this account's reports for the year, by the local date each report carries. */
export function filterFor(email: string, year: number, claimed: string[] = []): string {
    return `event = '${EVENT}'
        AND ${who(email, claimed)}
        AND timestamp >= toDateTime('${year}-01-01 00:00:00') - INTERVAL 2 DAY
        AND timestamp < toDateTime('${year + 1}-01-01 00:00:00') + INTERVAL 2 DAY
        AND JSONExtractString(properties, 'date') >= '${year}-01-01' AND JSONExtractString(properties, 'date') <= '${year}-12-31'`;
}

const tracksOf = (f: string) => `(SELECT arrayJoin(JSONExtractArrayRaw(properties, 'tracks')) AS t FROM events WHERE ${f})`;

export const queries = (email: string, year: number, claimed: string[] = []) => {
    const f = filterFor(email, year, claimed);
    return {
        // Sorted by day: the first row is where measured listening starts. tz is the zone the phone reported.
        // The raw string: PostHog may type the date property as a DateTime and return it with a time and offset.
        days: `SELECT JSONExtractString(properties, 'date') AS day, sum(toFloat(properties.total_listened_ms)) AS ms,
                 sum(toInt(properties.plays)) AS plays, sum(toInt(properties.skips)) AS skips,
                 any(toString(properties.timezone)) AS tz
               FROM events WHERE ${f} GROUP BY day ORDER BY day LIMIT 400`,
        // Summed in PostHog over every report (reports are per device and per late batch, so their number is unbounded).
        // Rows are [kind, key, ms]: kind 'h' is an hour of day 0-23, kind 's' a listening source.
        small: `SELECT kind, k, sum(v) AS v FROM (
                  SELECT 'h' AS kind, toString(tupleElement(p, 1)) AS k, tupleElement(p, 2) AS v FROM (
                    SELECT arrayJoin(arrayMap(i -> tuple(i, arrayElement(JSONExtract(properties, 'listened_ms_by_hour', 'Array(Float64)'), i + 1)), range(24))) AS p
                    FROM events WHERE ${f}
                  )
                  UNION ALL
                  SELECT 's', tupleElement(p, 1), tupleElement(p, 2) FROM (
                    SELECT arrayJoin(JSONExtractKeysAndValues(properties, 'listened_ms_by_source', 'Float64')) AS p
                    FROM events WHERE ${f}
                  )
                ) GROUP BY kind, k LIMIT 100`,
        // 50, not 5: these are merged with the estimated period before the top 5 are picked.
        songs: `SELECT song_key, any(t_title) AS title, any(t_artist) AS artist, any(t_spotify) AS spotify_id,
                  any(t_album) AS album_id, sum(ms) AS ms, sum(plays) AS plays, sum(skips) AS skips
                FROM (
                  SELECT JSONExtractString(t, 'song_key') AS song_key, JSONExtractString(t, 'title') AS t_title,
                    JSONExtractString(t, 'artist') AS t_artist, JSONExtractString(t, 'spotify_id') AS t_spotify,
                    JSONExtractString(t, 'album_spotify_id') AS t_album, JSONExtractFloat(t, 'listened_ms') AS ms,
                    JSONExtractInt(t, 'plays') AS plays, JSONExtractInt(t, 'skips') AS skips
                  FROM ${tracksOf(f)}
                ) GROUP BY song_key ORDER BY ms DESC LIMIT 50`,
        artists: `SELECT aid, sum(ms) AS ms FROM (
                    SELECT arrayJoin(JSONExtract(t, 'artist_spotify_ids', 'Array(String)')) AS aid,
                      JSONExtractFloat(t, 'listened_ms') AS ms
                    FROM ${tracksOf(f)}
                  ) WHERE aid != '' GROUP BY aid ORDER BY ms DESC LIMIT 50`,
        albums: `SELECT album, sum(ms) AS ms FROM (
                   SELECT JSONExtractString(t, 'album_spotify_id') AS album, JSONExtractFloat(t, 'listened_ms') AS ms
                   FROM ${tracksOf(f)}
                 ) WHERE album != '' GROUP BY album ORDER BY ms DESC LIMIT 5`,
    };
};

/**
 * Listening before the account's first daily report (`until`, exclusive), estimated from song_played. Those
 * events only say when a song started, its length, title and artist (no source, album, skips or Spotify ids
 * before October 2026). A play counts as min(song length, time until the next play started on that install):
 * against measured days this reads about 12% high.
 */
export function playsBase(email: string, year: number, claimed: string[], tz: string, until: string): string {
    return playsBetween(email, claimed, tz, `${year}-01-01`, until);
}

/** [playsBase] for any run of local days, [from] inclusive to [until] exclusive. */
export function playsBetween(email: string, claimed: string[], tz: string, from: string, until: string): string {
    if (!DATE.test(from) || !DATE.test(until)) throw new Error('bad date');
    const z = lit(ZONE.test(tz) ? tz : 'UTC');
    return `(SELECT day, hour, title, artist, least(dur, if(gap <= 0, dur, gap)) AS ms FROM (
              SELECT toDate(toTimeZone(timestamp, ${z})) AS day, toHour(toTimeZone(timestamp, ${z})) AS hour,
                toString(properties.song_title) AS title, toString(properties.song_artist) AS artist,
                toFloat(properties.song_duration) AS dur,
                toFloat(dateDiff('millisecond', timestamp, leadInFrame(timestamp, 1, timestamp)
                  OVER (PARTITION BY distinct_id ORDER BY timestamp ROWS BETWEEN CURRENT ROW AND 1 FOLLOWING))) AS gap
              FROM events
              WHERE event = '${PLAY}' AND ${who(email, claimed)}
                AND timestamp >= toDateTime('${from} 00:00:00') - INTERVAL 2 DAY
                AND timestamp < toDateTime('${until} 00:00:00') + INTERVAL 2 DAY
            ) WHERE day >= toDate('${from}') AND day < toDate('${until}'))`;
}

/**
 * Plays per day of each of the top songs ([top], matched by lowercase title and artist), as rows [index, local date,
 * plays]: measured from the daily reports' track lists, plus the estimated period's song starts when there is one.
 */
export function songDaysQuery(email: string, year: number, claimed: string[], top: { title: string; artist: string }[],
                              est: { tz: string; until: string } | null): string {
    const which = (t: string, a: string) => `multiIf(${top.map((s, i) =>
        `${t} = ${lit(s.title.trim().toLowerCase())} AND ${a} = ${lit(s.artist.trim().toLowerCase())}, ${i}`).join(', ')}, -1)`;
    const measured = `SELECT ${which("lower(trimBoth(JSONExtractString(t, 'title')))", "lower(trimBoth(JSONExtractString(t, 'artist')))")} AS i,
                        day, toFloat(JSONExtractInt(t, 'plays')) AS p
                      FROM (SELECT JSONExtractString(properties, 'date') AS day, arrayJoin(JSONExtractArrayRaw(properties, 'tracks')) AS t
                            FROM events WHERE ${filterFor(email, year, claimed)})`;
    const estimated = est ? `
                    UNION ALL
                    SELECT ${which('lower(trimBoth(title))', 'lower(trimBoth(artist))')} AS i, toString(day) AS day, toFloat(1) AS p
                    FROM ${playsBase(email, year, claimed, est.tz, est.until)}` : '';
    // The outer SELECT carries the LIMIT: after a bare UNION ALL it would bind to the last branch only.
    return `SELECT i, day, sum(p) AS plays FROM (${measured}${estimated}) WHERE i >= 0 AND p > 0
            GROUP BY i, day ORDER BY i, day LIMIT 2000`;
}

/** Puts [rows] from songDaysQuery on the top songs as [day of the year, plays] pairs, skipping dates outside [w.year]. */
export function addSongDays(w: Wrapped, rows: unknown[][]): void {
    const start = Date.UTC(w.year, 0, 1);
    const per = new Map<number, Map<number, number>>();
    for (const [i, day, plays] of rows) {
        const idx = num(i), d = String(day);
        if (!DATE.test(d) || !w.top_songs[idx] || d.slice(0, 4) !== String(w.year)) continue;
        const doy = Math.round((Date.UTC(+d.slice(0, 4), +d.slice(5, 7) - 1, +d.slice(8, 10)) - start) / 86_400_000);
        const m = per.get(idx) ?? new Map<number, number>();
        m.set(doy, (m.get(doy) ?? 0) + Math.round(num(plays)));
        per.set(idx, m);
    }
    for (const [idx, m] of per) w.top_songs[idx].days = [...m.entries()].sort((a, b) => a[0] - b[0]);
}

export const estimateQueries = (email: string, year: number, claimed: string[], tz: string, until: string) => {
    const b = playsBase(email, year, claimed, tz, until);
    return {
        // Rows are [kind, key, ms, plays]: kind 'd' is a local date, 'h' an hour of day. The outer SELECT carries
        // the LIMIT: after a bare UNION ALL it would bind to the last branch only, and PostHog caps the rest at 100.
        small: `SELECT kind, k, v, n FROM (
                  SELECT 'd' AS kind, toString(day) AS k, sum(ms) AS v, count() AS n FROM ${b} GROUP BY day
                  UNION ALL
                  SELECT 'h', toString(hour), sum(ms), count() FROM ${b} GROUP BY hour
                ) LIMIT 500`,
        songs: `SELECT any(title) AS t, any(artist) AS a, sum(ms) AS m, count() AS plays FROM ${b}
                GROUP BY lower(trimBoth(title)), lower(trimBoth(artist)) ORDER BY m DESC LIMIT 50`,
        // The artist string lists every artist, comma separated.
        artists: `SELECT any(name) AS n, sum(ms) AS m FROM (
                    SELECT trimBoth(arrayJoin(splitByChar(',', artist))) AS name, ms FROM ${b}
                  ) WHERE name != '' GROUP BY lower(name) ORDER BY m DESC LIMIT 50`,
    };
};

/** Distinct songs over the whole year, by title and artist, so a song heard in both periods counts once. */
export function distinctQuery(email: string, year: number, claimed: string[], est: { tz: string; until: string } | null): string {
    const reports = `SELECT lower(trimBoth(JSONExtractString(t, 'title'))) AS lt, lower(trimBoth(JSONExtractString(t, 'artist'))) AS la
                     FROM ${tracksOf(filterFor(email, year, claimed))}`;
    const plays = est ? `
                     UNION ALL
                     SELECT lower(trimBoth(title)), lower(trimBoth(artist)) FROM ${playsBase(email, year, claimed, est.tz, est.until)}` : '';
    return `SELECT uniq(lt, la) AS songs FROM (${reports}${plays})`;
}

const num = (v: unknown) => { const n = Number(v); return Number.isFinite(n) ? n : 0; };
const minutes = (ms: number) => Math.round(ms / 60000);

/** Longest run of consecutive calendar days in a sorted list of yyyy-mm-dd dates. */
export function longestStreak(dates: string[]): number {
    let best = 0, run = 0, prev = NaN;
    for (const d of dates) {
        const t = Date.parse(d + 'T00:00:00Z');
        if (Number.isNaN(t)) continue;
        run = t - prev === 86400_000 ? run + 1 : 1;
        prev = t;
        best = Math.max(best, run);
    }
    return best;
}

/** Monday = 0 ... Sunday = 6, for a local yyyy-mm-dd date. */
export const weekday = (date: string) => (new Date(date + 'T12:00:00Z').getUTCDay() + 6) % 7;


/** A song the app plays behind a card. */
export interface SongRef { title: string; artist: string; spotify_id?: string }
export interface Ranked {
    id?: string; name: string | null; minutes: number; /** Spotify artwork URL, about 300 px. */ image?: string;
    /** The artist's or album's most played song, when it is among the 50 most played. */ song?: SongRef;
}
export interface Wrapped {
    year: number; generated_at: number;
    plays: number; skips: number; skip_rate: number; minutes: number; active_days: number; longest_streak: number;
    first_day: string | null; last_day: string | null; distinct_songs: number;
    /** Every local date with listening, sorted (estimated and measured), for the calendar. */
    active_dates: string[];
    top_songs: {
        song_key: string; title: string; artist: string; spotify_id: string; album_id: string; minutes: number; plays: number; image?: string;
        /** [day of the year from 0, plays that day] for every day the song was played, sorted. Measured and estimated. */
        days?: [number, number][];
    }[];
    top_artists: Ranked[]; top_albums: Ranked[];
    /** song: the most played song of the top artist with this genre. */
    top_genres: { genre: string; minutes: number; song?: SongRef }[];
    by_hour_minutes: number[]; by_weekday_minutes: number[]; by_source_minutes: Record<string, number>;
    /**
     * Listening before this local date is estimated from when songs started, not measured. Skips, the skip rate,
     * sources and albums count only from this date. Null when the whole year is measured.
     */
    estimated_before: string | null;
}

/** The estimated period's query results: [kind, key, ms, plays] rows, songs [title, artist, ms, plays], artists [name, ms]. */
export interface Estimate { until: string; small: unknown[][]; songs: unknown[][]; artists: unknown[][] }

const songKey = (title: unknown, artist: unknown) => `${String(title).trim().toLowerCase()}|${String(artist).trim().toLowerCase()}`;

/** One entry per artist: by name when it is known, else by Spotify id. Most minutes first. */
export function mergeArtists(list: Ranked[]): Ranked[] {
    const by = new Map<string, Ranked>();
    for (const a of list) {
        const key = a.name ? 'n:' + a.name.trim().toLowerCase() : 'i:' + a.id;
        const hit = by.get(key);
        if (!hit) by.set(key, { ...a });
        else { hit.minutes += a.minutes; hit.id ??= a.id; hit.image ??= a.image; }
    }
    return [...by.values()].sort((x, y) => y.minutes - x.minutes);
}

/**
 * The query results folded into the numbers; names and genres are added afterwards. Estimated days all come
 * before the first measured day, so the two periods never overlap. top_artists is left long and unmerged
 * (Spotify ids from reports, names from the estimate): addNames merges them once ids have names.
 */
export function shape(year: number, now: number, r: {
    days: unknown[][]; small: unknown[][]; songs: unknown[][]; artists: unknown[][]; albums: unknown[][]; distinct: unknown[][];
}, est: Estimate | null = null): Wrapped {
    const byWeekday = new Array(7).fill(0), byHour = new Array(24).fill(0), bySource: Record<string, number> = {};
    let plays = 0, skips = 0, ms = 0, estDays = 0;
    const dates: string[] = [];
    for (const [day, m, p, s] of r.days) {
        const d = String(day);
        if (!DATE.test(d)) continue;
        dates.push(d);
        ms += num(m); plays += num(p); skips += num(s);
        byWeekday[weekday(d)] += num(m);
    }
    const measuredPlays = plays;
    for (const [kind, key, v] of r.small) {
        if (kind === 'h') { const i = num(key); if (i >= 0 && i < 24) byHour[i] += num(v); }
        else if (kind === 's') bySource[String(key)] = (bySource[String(key)] ?? 0) + num(v);
    }
    for (const [kind, key, v, n] of est?.small ?? []) {
        if (kind === 'd') {
            const d = String(key);
            dates.push(d); estDays++;
            ms += num(v); plays += num(n);
            byWeekday[weekday(d)] += num(v);
        } else if (kind === 'h') { const i = num(key); if (i >= 0 && i < 24) byHour[i] += num(v); }
    }
    dates.sort();

    const topSongs = songPool(r.songs, est).slice(0, 5).map(({ ms: m, ...song }) => ({ ...song, minutes: minutes(m) }));

    return {
        year, generated_at: now, plays, skips, skip_rate: measuredPlays ? Math.round((skips / measuredPlays) * 1000) / 1000 : 0,
        minutes: minutes(ms), active_days: dates.length, longest_streak: longestStreak(dates),
        first_day: dates[0] ?? null, last_day: dates[dates.length - 1] ?? null, distinct_songs: num(r.distinct[0]?.[0]),
        active_dates: dates,
        top_songs: topSongs,
        top_artists: [
            ...r.artists.map(([id, m]) => ({ id: String(id), name: null, minutes: minutes(num(m)) })),
            ...(est?.artists ?? []).map(([name, m]) => ({ name: String(name), minutes: minutes(num(m)) })),
        ],
        top_albums: r.albums.map(([id, m]) => ({ id: String(id), name: null, minutes: minutes(num(m)) })),
        top_genres: [],
        by_hour_minutes: byHour.map(minutes), by_weekday_minutes: byWeekday.map(minutes),
        by_source_minutes: Object.fromEntries(Object.entries(bySource).map(([k, v]) => [k, minutes(v)])),
        estimated_before: est && estDays ? est.until : null,
    };
}

export type PoolSong = Wrapped['top_songs'][number] & { ms: number };

/** The measured and estimated song rows as one list, most listened first (up to 50 measured plus the estimate's). */
export function songPool(rows: unknown[][], est: Estimate | null): PoolSong[] {
    const songs = new Map<string, PoolSong>();
    for (const [song_key, title, artist, spotify_id, album_id, m, p] of rows) {
        songs.set(songKey(title, artist), {
            song_key: String(song_key), title: String(title), artist: String(artist),
            spotify_id: String(spotify_id), album_id: String(album_id), ms: num(m), minutes: 0, plays: num(p),
        });
    }
    for (const [title, artist, m, p] of est?.songs ?? []) {
        const k = songKey(title, artist), hit = songs.get(k);
        if (hit) { hit.ms += num(m); hit.plays += num(p); }
        else songs.set(k, { song_key: k, title: String(title), artist: String(artist), spotify_id: '', album_id: '', ms: num(m), minutes: 0, plays: num(p) });
    }
    return [...songs.values()].sort((a, b) => b.ms - a.ms);
}

const artistsOf = (artist: string) => artist.split(',').map(a => a.trim().toLowerCase()).filter(Boolean);
const refOf = (s: PoolSong): SongRef => ({ title: s.title, artist: s.artist, ...(s.spotify_id ? { spotify_id: s.spotify_id } : {}) });

/**
 * The song the app plays behind each top artist, album and genre: the most played song in [pool] by that artist
 * (matched by name, so it runs after addNames), on that album, or by any artist tagged with that genre. [genres] is
 * keyed by lowercase artist name. Each genre gets a song no higher genre has, when there is one, so tapping
 * through the genres plays something different each time.
 */
export function addSongs(w: Wrapped, pool: PoolSong[], genres: Map<string, string[]>): void {
    for (const a of w.top_artists) {
        const name = a.name?.trim().toLowerCase();
        const hit = name ? pool.find(s => artistsOf(s.artist).includes(name)) : undefined;
        if (hit) a.song = refOf(hit);
    }
    for (const al of w.top_albums) {
        const hit = al.id ? pool.find(s => s.album_id === al.id) : undefined;
        if (hit) al.song = refOf(hit);
    }
    const taken = new Set<string>();
    for (const g of w.top_genres) {
        const fits = pool.filter(s => artistsOf(s.artist).some(n => genres.get(n)?.includes(g.genre)));
        const hit = fits.find(s => !taken.has(s.song_key)) ?? fits[0];
        if (hit) { g.song = refOf(hit); taken.add(hit.song_key); }
    }
}

type SpotifyImage = { url: string; width?: number | null };
type SpotifyArtist = { id: string; name: string; genres?: string[]; images?: SpotifyImage[] };

/** The image closest to 300 px wide: big enough for a full-width card, small enough to load fast. */
export function pickImage(images: SpotifyImage[] | undefined): string | undefined {
    if (!images?.length) return undefined;
    return [...images].sort((a, b) => Math.abs((a.width ?? 300) - 300) - Math.abs((b.width ?? 300) - 300))[0].url;
}

/**
 * Artist and album names from Spotify, then one artist list over both periods (merged by name), then the genres
 * of the top artists weighted by listening. An estimated-period artist in the top 5 is looked up by exact name.
 * Artwork comes from the same calls; a top song without an album id is looked up once by exact title.
 * Spotify is optional: on any failure the names stay null and the lists are still cut to 5.
 */
async function addNames(env: Env, w: Wrapped): Promise<Map<string, string[]>> {
    const finish = () => { w.top_artists = mergeArtists(w.top_artists).slice(0, 5); };
    let tok: Awaited<ReturnType<typeof spotifyToken>> = null;
    try { tok = await spotifyToken(env); } catch { /* the names are optional: a failed token fetch must not fail the route */ }
    if (!tok) { finish(); return new Map(); }
    const get = async <T>(path: string): Promise<T | null> => {
        try {
            const res = await fetch('https://api.spotify.com/v1' + path, { headers: { Authorization: 'Bearer ' + tok.token } });
            if (res.ok) return await res.json<T>();
            console.warn(`spotify ${path.split('?')[0]} failed: HTTP ${res.status}`);
            return null;
        } catch (e) {
            console.warn(`spotify ${path.split('?')[0]} failed: ${e instanceof Error ? e.name : 'error'}`);
            return null;
        }
    };
    const artistIds = w.top_artists.map(a => a.id).filter(Boolean).slice(0, 50) as string[];
    const albumIds = [...new Set([...w.top_albums.map(a => a.id), ...w.top_songs.map(t => t.album_id)].filter(Boolean))].slice(0, 20) as string[];
    const [artists, albums] = await Promise.all([
        artistIds.length ? get<{ artists: (SpotifyArtist | null)[] }>(`/artists?ids=${artistIds.join(',')}`) : null,
        albumIds.length ? get<{ albums: ({ id: string; name: string; images?: SpotifyImage[] } | null)[] }>(`/albums?ids=${albumIds.join(',')}`) : null,
    ]);
    const genres = new Map<string, string[]>();
    const byName = new Map<string, string[]>(); // every fetched artist, not only the top 5: for the genre songs
    for (const a of artists?.artists ?? []) {
        if (!a) continue;
        genres.set(a.id, a.genres ?? []);
        byName.set(a.name.trim().toLowerCase(), a.genres ?? []);
        for (const row of w.top_artists) if (row.id === a.id) { row.name = a.name; row.image = pickImage(a.images); }
    }
    for (const a of albums?.albums ?? []) {
        if (!a) continue;
        const row = w.top_albums.find(x => x.id === a.id);
        if (row) { row.name = a.name; row.image = pickImage(a.images); }
        for (const t of w.top_songs) if (t.album_id === a.id) t.image = pickImage(a.images);
    }
    finish();
    await Promise.all([...w.top_artists.filter(a => !a.id && a.name).map(async row => {
        const found = await get<{ artists?: { items?: SpotifyArtist[] } }>(`/search?type=artist&limit=1&q=${encodeURIComponent(row.name!)}`);
        const hit = found?.artists?.items?.[0];
        if (hit && hit.name.trim().toLowerCase() === row.name!.trim().toLowerCase()) {
            row.id = hit.id; row.image ??= pickImage(hit.images); genres.set(hit.id, hit.genres ?? []);
            byName.set(hit.name.trim().toLowerCase(), hit.genres ?? []);
        }
    }), ...w.top_songs.filter(t => !t.image && t.title).map(async t => {
        const q = `track:${t.title} artist:${t.artist.split(',')[0]}`;
        const found = await get<{ tracks?: { items?: { name: string; album?: { images?: SpotifyImage[] } }[] } }>(`/search?type=track&limit=1&q=${encodeURIComponent(q)}`);
        const hit = found?.tracks?.items?.[0];
        if (hit && hit.name.trim().toLowerCase() === t.title.trim().toLowerCase()) t.image = pickImage(hit.album?.images);
    })]);
    const genreMinutes: Record<string, number> = {};
    for (const row of w.top_artists) for (const g of (row.id && genres.get(row.id)) || []) genreMinutes[g] = (genreMinutes[g] ?? 0) + row.minutes;
    w.top_genres = Object.entries(genreMinutes).sort((a, b) => b[1] - a[1]).slice(0, 5).map(([genre, m]) => ({ genre, minutes: m }));
    return byName;
}

type Coverage = Record<string, { plays: number; ms: number }>;
type Snapshot = { report: Wrapped; coverage?: Coverage };

function decodeSnapshot(body: string): Snapshot {
    const old = JSON.parse(body) as Snapshot | Wrapped;
    return 'report' in old ? old : { report: old };
}

/** A refresh can add listening but must preserve every previously observed day. */
function lostCoverage(before: Snapshot, after: Snapshot): boolean {
    if (before.coverage && after.coverage) {
        const coverage = after.coverage;
        return Object.entries(before.coverage).some(([day, total]) =>
            !coverage[day] || coverage[day].plays < total.plays || coverage[day].ms < total.ms);
    }
    // Compatibility with existing cached bodies that don't have per-day totals.
    return after.report.plays < before.report.plays ||
        after.report.minutes < before.report.minutes ||
        after.report.active_days < before.report.active_days ||
        (!!before.report.first_day && (!after.report.first_day || after.report.first_day > before.report.first_day));
}

async function compute(env: Env, userId: string, email: string, year: number, now: number): Promise<Snapshot | null> {
    const { results: claims } = await env.DB.prepare('SELECT distinct_id FROM wrapped_claims WHERE user_id = ?')
        .bind(userId).all<{ distinct_id: string }>();
    const claimed = (claims ?? []).map(c => c.distinct_id);
    // One at a time: PostHog limits how many queries a personal key may run at once, and this is cached.
    const runAll = async (list: string[]) => {
        const out: unknown[][][] = [];
        for (const [i, sql] of list.entries()) {
            const rows = await hogql(env, sql);
            if (!rows) { console.warn(`wrapped: query ${i + 1} of ${list.length} failed`); return null; }
            out.push(rows);
        }
        return out;
    };
    const q = queries(email, year, claimed);
    const measured = await runAll([q.days, q.small, q.songs, q.artists, q.albums]);
    if (!measured) return null;
    const [days, small, songs, artists, albums] = measured;

    // Everything before the first daily report is estimated from song_played, in the zone the reports use.
    const until = days.map(d => String(d[0])).find(d => DATE.test(d)) ?? `${year + 1}-01-01`;
    const tz = String(days.find(d => ZONE.test(String(d[4] ?? '')))?.[4] ?? 'UTC');
    let est: Estimate | null = null;
    if (until > `${year}-01-01`) {
        const e = estimateQueries(email, year, claimed, tz, until);
        const rows = await runAll([e.small, e.songs, e.artists]);
        if (!rows) return null;
        est = { until, small: rows[0], songs: rows[1], artists: rows[2] };
    }
    const distinct = await hogql(env, distinctQuery(email, year, claimed, est ? { tz, until } : null));
    if (!distinct) return null;

    const w = shape(year, now, { days, small, songs, artists, albums, distinct }, est);
    // The days each top song was played, for the countdown's ribbon and facts. Optional: a failure leaves them out.
    if (w.top_songs.length) {
        const rows = await hogql(env, songDaysQuery(email, year, claimed, w.top_songs, est ? { tz, until } : null));
        if (rows) addSongDays(w, rows);
    }
    if (w.plays) addSongs(w, songPool(songs, est), await addNames(env, w));
    const coverage: Coverage = Object.fromEntries(days.map(([day, ms, plays]) => [String(day), { ms: num(ms), plays: num(plays) }]));
    for (const [kind, day, ms, plays] of est?.small ?? []) if (kind === 'd') coverage[String(day)] = { ms: num(ms), plays: num(plays) };
    return { report: w, coverage };
}

const err = (error: string, status: number) => Response.json({ error }, { status });

type Row = { body: string; computed_at: number };
const loadRow = (env: Env, userId: string, year: number) =>
    env.DB.prepare('SELECT body, computed_at FROM wrapped_cache WHERE user_id = ? AND year = ?').bind(userId, year).first<Row>();

/**
 * Computes the year again and stores it, replacing only [row] (the copy this caller read), so concurrent refreshes
 * cannot regress it. Returns the report to serve, null when PostHog failed, or 'gone' when the account was deleted.
 */
async function refresh(env: Env, userId: string, email: string, year: number, now: number, row: Row | null): Promise<Wrapped | 'gone' | null> {
    const cached = row ? decodeSnapshot(row.body) : null;
    const snapshot = await compute(env, userId, email, year, now);
    if (!snapshot) return null;
    if (year < new Date(now).getUTCFullYear() && cached && lostCoverage(cached, snapshot)) return cached.report;
    // The insert also requires the user to still exist: an account deleted while this was waiting on PostHog must
    // not get its cache row back (wrapped_cache has no foreign key).
    const result = await env.DB.prepare(`INSERT INTO wrapped_cache (user_id, year, body, computed_at)
        SELECT ?, ?, ?, ? WHERE EXISTS (SELECT 1 FROM users WHERE id = ?)
        ON CONFLICT (user_id, year) DO UPDATE
        SET body = excluded.body, computed_at = excluded.computed_at
        WHERE wrapped_cache.computed_at = ? AND wrapped_cache.body = ?`)
        .bind(userId, year, JSON.stringify(snapshot), now, userId, row?.computed_at ?? null, row?.body ?? null).run();
    if (!result.meta.changes) {
        const winner = await loadRow(env, userId, year);
        if (winner) return decodeSnapshot(winner.body).report;
        const still = await env.DB.prepare('SELECT 1 AS ok FROM users WHERE id = ?').bind(userId).first();
        if (!still) return 'gone';
    }
    return snapshot.report;
}

/** At most this many install ids per call, and per account in all. */
const MAX_INSTALLS = 20;
const MAX_CLAIMS = 60;

/**
 * `POST /account/installs` with `{ ids: [...] }`: the signed-in phone's install ids, current and earlier (an install
 * id changes on reinstall and at the identity migration, and PostHog never links the old one to the account). Each is
 * claimed for this account in wrapped_claims; the first account to claim an id keeps it. A new claim marks the
 * account's snapshots stale, so the next open or nightly run recounts with it.
 */
export async function claimInstalls(request: Request, env: Env, now = Date.now()): Promise<Response> {
    if (request.headers.get('X-App-Secret') !== env.APP_SECRET) return err('Unauthorized', 401);
    const me = await authed(request, env);
    if (!me) return err('Logged out. Log in again.', 401);
    const b = await request.json().catch(() => null) as { ids?: unknown } | null;
    const raw = Array.isArray(b?.ids) ? b!.ids : null;
    if (!raw || raw.length > MAX_INSTALLS) return err('Bad install ids', 400);
    const ids = [...new Set(raw.map(x => String(x).toLowerCase()))].filter(id => UUID.test(id));
    if (!ids.length) return Response.json({ claimed: 0 });
    const held = await env.DB.prepare('SELECT count(*) AS n FROM wrapped_claims WHERE user_id = ?').bind(me.userId).first<{ n: number }>();
    if ((held?.n ?? 0) + ids.length > MAX_CLAIMS) return err('Too many install ids', 400);
    let claimed = 0;
    for (const id of ids) {
        const r = await env.DB.prepare('INSERT OR IGNORE INTO wrapped_claims (distinct_id, user_id, claimed_at) VALUES (?, ?, ?)')
            .bind(id, me.userId, now).run();
        claimed += r.meta.changes ?? 0;
    }
    if (claimed) {
        // This year's copy, and last year's while it can still change (January).
        await env.DB.prepare('UPDATE wrapped_cache SET computed_at = 0 WHERE user_id = ? AND year >= ?')
            .bind(me.userId, new Date(now).getUTCFullYear() - 1).run();
        await restartActivity(env, me.userId);
    }
    return Response.json({ claimed });
}

/**
 * `GET /account/wrapped?year=[&refresh=1]`. The current year is served from the snapshot straight away; a copy older
 * than FRESH_MS comes back with `stale: true`, and the app then asks again with `refresh=1` in the background, which
 * computes and replaces the snapshot. Only an account without any snapshot waits for a compute.
 */
export async function wrapped(request: Request, env: Env): Promise<Response> {
    if (request.headers.get('X-App-Secret') !== env.APP_SECRET) return err('Unauthorized', 401);
    const me = await authed(request, env);
    if (!me) return err('Logged out. Log in again.', 401);
    if (!posthogReady(env)) return err('Wrapped is not set up yet', 503);

    const now = Date.now();
    const thisYear = new Date(now).getUTCFullYear();
    const params = new URL(request.url).searchParams;
    const asked = params.get('year');
    const year = asked === null ? thisYear : Number(asked);
    if (!Number.isInteger(year) || year < MIN_YEAR || year > thisYear) return err('Bad year', 400);
    const wantsRefresh = params.get('refresh') === '1';

    const user = await env.DB.prepare('SELECT email FROM users WHERE id = ?').bind(me.userId).first<{ email: string }>();
    if (!user) return err('Logged out. Log in again.', 401);

    const row = await loadRow(env, me.userId, year);
    const cached = row ? decodeSnapshot(row.body) : null;
    const closed = year < thisYear;
    if (row && cached) {
        const age = now - row.computed_at;
        const settled = closed && isFinal(year, row.computed_at);
        const beforeClose = closed && row.computed_at < Date.UTC(year + 1, 0, 1);
        if (settled || (!beforeClose && age < (cached.report.plays ? FRESH_MS : EMPTY_FRESH_MS))) {
            return Response.json(cached.report);
        }
        if (!closed) {
            if (!wantsRefresh) return Response.json({ ...cached.report, stale: true });
            if (age < MIN_REFRESH_MS) return Response.json(cached.report);
        }
    }
    if (now >= retentionCutoff(year)) {
        return cached ? Response.json(cached.report) : err('The source data for this year has expired.', 410);
    }

    const fresh = await refresh(env, me.userId, user.email, year, now, row);
    if (fresh === 'gone') return err('Logged out. Log in again.', 401);
    if (!fresh) return cached ? Response.json(cached.report) : err('Could not read your listening right now. Try again later.', 502);
    return Response.json(fresh);
}

/**
 * Cron, December nights only: refreshes the snapshot of one active account (a session seen within ACTIVE_MS) whose
 * copy is missing or older than NIGHTLY_AGE_MS. Signed-out and idle accounts cost no PostHog queries. One per run keeps a run inside the free plan's 50 outside requests (about 22 per account); the
 * pick is random so an account that keeps failing cannot hold up the rest.
 */
export async function precompute(env: Env, now = Date.now()): Promise<void> {
    const day = new Date(now);
    if (!posthogReady(env) || day.getUTCMonth() !== 11) return;
    const year = day.getUTCFullYear();
    const due = await env.DB.prepare(`SELECT u.id, u.email, c.body, c.computed_at FROM users u
        LEFT JOIN wrapped_cache c ON c.user_id = u.id AND c.year = ?
        WHERE (c.computed_at IS NULL OR c.computed_at < ?)
          AND EXISTS (SELECT 1 FROM sessions s WHERE s.user_id = u.id AND s.seen_at >= ?)
        ORDER BY RANDOM() LIMIT 1`)
        .bind(year, now - NIGHTLY_AGE_MS, now - ACTIVE_MS).first<{ id: string; email: string; body: string | null; computed_at: number | null }>();
    if (!due) return;
    const row = due.body != null && due.computed_at != null ? { body: due.body, computed_at: due.computed_at } : null;
    const out = await refresh(env, due.id, due.email, year, now, row);
    console.log(`wrapped precompute: ${out && out !== 'gone' ? 'stored' : 'failed'} after ${Date.now() - now} ms`);
}
