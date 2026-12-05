import { describe, expect, it, test } from 'bun:test';
import { lit } from './posthog';
import { addSongDays, addSongs, estimateQueries, songDaysQuery, filterFor, longestStreak, mergeArtists, queries, shape, songPool, weekday, who } from './wrapped';

test('an email with quotes or backslashes cannot end the HogQL string', () => {
    expect(lit("o'brien@x.com")).toBe("'o\\'brien@x.com'");
    expect(lit('a\\b@x.com')).toBe("'a\\\\b@x.com'");
    expect(filterFor("x'; DROP TABLE events; --@y.com", 2026)).toContain("distinct_id = 'x\\'; DROP TABLE events; --@y.com'");
});

test('every query reads only that account, that event, and that year', () => {
    const q = queries('me@x.com', 2026, ['019b5799-3e6a-7ec9-8bec-f341848da9af']);
    for (const sql of Object.values(q)) {
        expect(sql).toContain("OR distinct_id IN ('019b5799-3e6a-7ec9-8bec-f341848da9af')");
        expect(sql).toContain("event = 'daily_listening_report'");
        expect(sql).toContain("distinct_id = 'me@x.com'");
        expect(sql).toContain("SELECT person_id FROM person_distinct_ids WHERE distinct_id = 'me@x.com'");
        expect(sql).toContain("JSONExtractString(properties, 'date') >= '2026-01-01'");
        expect(sql).toContain("JSONExtractString(properties, 'date') <= '2026-12-31'");
    }
});

test('claimed install ids widen the match, and only well-formed ids get into the SQL', () => {
    const w = who('me@x.com', ['019b5799-3e6a-7ec9-8bec-f341848da9af', "x') OR 1=1 --"]);
    expect(w).toContain("OR distinct_id IN ('019b5799-3e6a-7ec9-8bec-f341848da9af')");
    expect(w).not.toContain('1=1');
    expect(who('me@x.com')).not.toContain('distinct_id IN (');
});

test('estimate queries read only song_played for the account, before the first report, in a safe zone', () => {
    for (const sql of Object.values(estimateQueries('me@x.com', 2026, [], 'Asia/Calcutta', '2026-11-23'))) {
        expect(sql).toContain("event = 'song_played'");
        expect(sql).toContain("distinct_id = 'me@x.com'");
        expect(sql).toContain("day >= toDate('2026-01-01') AND day < toDate('2026-11-23')");
        expect(sql).toContain("toTimeZone(timestamp, 'Asia/Calcutta')");
    }
    expect(estimateQueries('me@x.com', 2026, [], "UTC'); DROP", '2026-11-23').small).toContain("toTimeZone(timestamp, 'UTC')");
});

test('a report date that is not a plain date never reaches a query', () => {
    expect(() => estimateQueries('me@x.com', 2026, [], 'UTC', "2026-05-01') OR 1=1 --")).toThrow();
    expect(() => estimateQueries('me@x.com', 2026, [], 'UTC', '2026-11-23T00:00:00+05:30')).toThrow();
    expect(queries('me@x.com', 2026).days).toContain("JSONExtractString(properties, 'date') AS day"); // not the typed property
});

test('the estimate day rows are limited as a whole, not just the last UNION branch', () => {
    const small = estimateQueries('me@x.com', 2026, [], 'UTC', '2026-11-23').small.replace(/\s+/g, ' ');
    expect(small.startsWith('SELECT kind, k, v, n FROM ( SELECT ')).toBe(true);
    expect(small.endsWith(') LIMIT 500')).toBe(true);
});

test('artists merge by name, keeping the Spotify id, most minutes first', () => {
    expect(mergeArtists([
        { id: 'a1', name: 'Umair', minutes: 10 }, { name: 'umair ', minutes: 5 }, { name: 'JANI', minutes: 12 }, { id: 'a2', name: null, minutes: 1 },
    ])).toEqual([{ id: 'a1', name: 'Umair', minutes: 15 }, { name: 'JANI', minutes: 12 }, { id: 'a2', name: null, minutes: 1 }]);
});

test('longest streak counts consecutive days, across month ends', () => {
    expect(longestStreak([])).toBe(0);
    expect(longestStreak(['2026-12-01'])).toBe(1);
    expect(longestStreak(['2026-01-30', '2026-01-31', '2026-02-01', '2026-02-03', '2026-02-04'])).toBe(3);
    expect(longestStreak(['2026-12-30', '2026-12-31'])).toBe(2);
});

test('weekday is Monday-first from the local date', () => {
    expect(weekday('2026-11-23')).toBe(0); // a Monday
    expect(weekday('2026-11-29')).toBe(6); // a Sunday
});

test('shape folds the query results into the numbers', () => {
    const w = shape(2026, 1, {
        days: [['2026-12-01', 600000, 10, 2], ['2026-12-02', 1200000, 20, 4], ['2026-12-04', 60000, 1, 0]],
        small: [['h', '22', 1800000], ['h', '23', 60000], ['s', 'playlist', 1500000], ['s', 'radio', 100000]],
        songs: [['x - a', 'x', 'a', 'sp1', 'al1', 1800000, 25]],
        artists: [['ar1', 1800000]],
        albums: [['al1', 1800000]],
        distinct: [[7]],
    });
    expect(w.plays).toBe(31);
    expect(w.skips).toBe(6);
    expect(w.skip_rate).toBe(0.194);
    expect(w.minutes).toBe(31);
    expect(w.active_days).toBe(3);
    expect(w.longest_streak).toBe(2);
    expect(w.first_day).toBe('2026-12-01');
    expect(w.last_day).toBe('2026-12-04');
    expect(w.distinct_songs).toBe(7);
    expect(w.by_hour_minutes[22]).toBe(30);
    expect(w.by_hour_minutes[23]).toBe(1);
    expect(w.by_source_minutes).toEqual({ playlist: 25, radio: 2 });
    expect(w.by_weekday_minutes.reduce((a, b) => a + b, 0)).toBe(31);
    expect(w.top_songs[0]).toMatchObject({ title: 'x', minutes: 30, plays: 25 });
    expect(w.top_artists[0]).toEqual({ id: 'ar1', name: null, minutes: 30 });
});

test('shape of an empty year is all zeros, not an error', () => {
    const w = shape(2026, 1, { days: [], small: [], songs: [], artists: [], albums: [], distinct: [[0]] });
    expect(w.plays).toBe(0);
    expect(w.skip_rate).toBe(0);
    expect(w.first_day).toBeNull();
    expect(w.longest_streak).toBe(0);
});

test('each top artist, album and genre gets its most played song for the background music', () => {
    const pool = songPool([
        ['k1', 'Jhol', 'Maanu, Annural Khalid', 'sp1', 'alA', 900000, 30],
        ['k2', 'Bad Habits', 'JANI', 'sp2', 'alB', 600000, 20],
        ['k3', 'Other JANI', 'JANI, Talwiinder', 'sp3', 'alB', 300000, 9],
    ], { until: '2026-11-23', small: [], artists: [], songs: [['Old One', 'JANI', 700000, 40]] });
    const w = shape(2026, 0, { days: [], small: [], songs: [], artists: [], albums: [], distinct: [] });
    w.top_artists = [{ id: 'j', name: 'JANI', minutes: 30 }, { id: 'n', name: 'Nobody', minutes: 3 }];
    w.top_albums = [{ id: 'alB', name: 'B', minutes: 20 }];
    w.top_genres = [{ genre: 'desi hip hop', minutes: 30 }, { genre: 'hindi hip hop', minutes: 20 }, { genre: 'punjabi', minutes: 5 }, { genre: 'jazz', minutes: 1 }];
    // keyed by artist name; Talwiinder isn't a top artist but was fetched with the rest
    addSongs(w, pool, new Map([['jani', ['desi hip hop', 'hindi hip hop']], ['talwiinder', ['punjabi']]]));
    expect(w.top_artists[0].song).toEqual({ title: 'Old One', artist: 'JANI' }); // estimated minutes count too; no id
    expect(w.top_artists[1].song).toBeUndefined();
    expect(w.top_albums[0].song).toEqual({ title: 'Bad Habits', artist: 'JANI', spotify_id: 'sp2' });
    expect(w.top_genres[0].song).toEqual({ title: 'Old One', artist: 'JANI' });
    expect(w.top_genres[1].song).toEqual({ title: 'Bad Habits', artist: 'JANI', spotify_id: 'sp2' }); // not the one above
    expect(w.top_genres[2].song).toEqual({ title: 'Other JANI', artist: 'JANI, Talwiinder', spotify_id: 'sp3' });
    expect(w.top_genres[3].song).toBeUndefined();
});

describe('top song days', () => {
    const top = [{ title: "Woh", artist: 'Khatth' }, { title: "it's O'K", artist: 'A, B' }];
    it('matches the top songs by lowercase title and artist, escaping quotes, in both periods', () => {
        const q = songDaysQuery('me@x.com', 2026, [], top, { tz: 'Asia/Kolkata', until: '2026-11-23' });
        expect(q).toContain("= 'woh' AND");
        expect(q).toContain("'it\\'s o\\'k'");
        expect(q).toContain('UNION ALL');
        expect(q).toMatch(/LIMIT 2000\s*$/);
        expect(songDaysQuery('me@x.com', 2026, [], top, null)).not.toContain('UNION ALL');
    });
    it('puts [day of year, plays] pairs on each song, merging both periods and skipping bad dates', () => {
        const w = { year: 2026, top_songs: [{ title: 'Woh' }, { title: 'x' }] } as any;
        addSongDays(w, [[0, '2026-01-01', 2], [0, '2026-01-03', 1], [0, '2026-01-03', 3], [1, '2026-12-31', 1], [0, 'bad', 9], [5, '2026-02-01', 1], [1, '2025-12-31', 4]]);
        expect(w.top_songs[0].days).toEqual([[0, 2], [2, 4]]);
        expect(w.top_songs[1].days).toEqual([[364, 1]]);
    });
});

