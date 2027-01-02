# Year-end Wrapped

In the app the feature is shown as **Spun** (for example "Spun 2026" and "Spun by JUKES"). The code, the `/account/wrapped` endpoint, the D1 tables, prefs keys and the PostHog event keep the name Wrapped.

How listening gets from the phone to a Wrapped, and how to deploy the Worker side.

## Data flow

1. **Phone, while playing.** The playback service uses `PlayLog` (`services/PlayLog.kt`) to time listening while audio is playing, including when the UI is closed. Each `play_events` row stores a song snapshot, a playback source, and the identity at the start of the listen. That identity is the account email or the anonymous install ID.
2. **Phone, once a local day has closed.** `DailyReportUploader` (`analytics/DailyReport.kt`) sends `daily_listening_report` events directly to PostHog (`POSTHOG_HOST/batch/`) on app open. Each batch freezes its row IDs before sending and uses those same IDs to generate its UUID on retry. After PostHog acknowledges it, the uploader deletes the reported rows before clearing the batch record. Late listens get a separate batch. The uploader only runs when the app is opened, so a day's report arrives on the first open after that day ends, often 1 to 3 days later. A run that fails for a reason that may pass (offline, a 5xx, 408, 429) is retried after 20 s and after 90 s while the app process lives; a day PostHog refuses for good (another 4xx) is skipped so it cannot hold back later days. A run that still fails sends one `daily_report_failed` event a day (`reason`, `attempts`, `days_waiting`, no listening data), so a phone whose reports stop shows why.
3. **Worker, on request.** `GET /account/wrapped?year=` (`src/wrapped.ts`) queries the account's current PostHog person plus any claimed install IDs (see below), aggregates reports in HogQL, estimates the part of the year before the first report from `song_played`, and adds artist and album names, artwork URLs (`image`, about 300 px) and genres from Spotify. A past year refreshes after rollover and can become final after two weeks. The current year is cached as below.

## Cache and nightly precompute

A cold compute takes 25–30 s (nine PostHog queries in a row), so the app never waits for one if any snapshot exists:

- **Nightly.** A December-only cron (`*/5 19-22 * 12 *`, 00:30–04:25 IST) refreshes one account per run: a random active account (a session seen in the last 30 days) whose snapshot is missing or older than 20 hours. Signed-out and idle accounts are skipped, so they cost no PostHog queries. A run with nobody due is a single D1 read. One per run stays under the free plan's 50 outside requests per invocation (one account needs about 22). 48 runs a night cover about 48 accounts; move to more runs or a Queue past that.
- **On open.** A snapshot younger than six hours (one hour if empty) is served as is. An older one is served at once with `"stale": true`. The app then calls `?refresh=1` in the background (170 s timeout), which recomputes and replaces the snapshot. The fresh report takes over in place only while the story's opener is up (it shows no numbers); otherwise the app keeps it for the next open. `refresh=1` on a copy younger than ten minutes returns the copy.
- **No snapshot.** Only then does the request wait for the compute (the loading screen).

A delta cannot be added to this finished summary: distinct songs and the top lists need the whole year's counts, and late uploads land on old dates. Listening activity ([LISTENING_ACTIVITY.md](LISTENING_ACTIVITY.md)) does fetch only what is new, because it stores every day's report and adds them up when asked. Wrapped could read from those rows later.
4. **Delete account.** `/account/delete` also clears the cache and the claims, and deletes the person and their events in PostHog (best effort). Events under claimed install IDs have no person, so PostHog keeps them until retention removes them; the Worker can no longer read them for anyone.

The phone never holds a PostHog read key; the personal key lives only in the Worker.

## Before the first daily report

Daily reports started in late November 2026. Earlier listening exists only as `song_played` events, so the Worker estimates it:

- A play counts as min(song length, time until the next play started on the same install). On days with both kinds of data this reads about 12% high on minutes and 15% high on plays.
- Local dates and hours use the timezone of the account's reports (UTC if there are none).
- Top songs and distinct songs match the two periods by title and artist. Top artists match by name; an estimated-period artist in the top 5 is looked up on Spotify by exact name for its genres.
- Skips, the skip rate, sources and albums come only from the reports. `song_played` before October 2026 has no source, album or Spotify IDs, and no skip events exist before 21 October.

The response field `estimated_before` is the first measured date (null when nothing was estimated). The app should label everything before it as estimated.

## Claimed install IDs

Before identity v2 the app rotated its install ID without telling PostHog, so listening under those IDs is personless and not linked to any account. An account can own such IDs through the D1 table `wrapped_claims`. There is no app or API path to add one: an operator adds it by hand after the account owner confirms the IDs are theirs. Deleting the row undoes it.

```bash
bunx wrangler d1 execute jukes-shares --remote --command \
  "INSERT INTO wrapped_claims (distinct_id, user_id, claimed_at)
   SELECT '<install-id>', id, unixepoch() * 1000 FROM users WHERE email = '<email>'"
bunx wrangler d1 execute jukes-shares --remote --command \
  "DELETE FROM wrapped_cache WHERE user_id = (SELECT id FROM users WHERE email = '<email>')"   # recompute now
bunx wrangler d1 execute jukes-shares --remote --command \
  "UPDATE activity_sync SET cursor_us = 0, page_us = NULL, page_id = NULL, est_through = NULL, checked_at = 0, rev = rev + 1
   WHERE user_id = (SELECT id FROM users WHERE email = '<email>')"   # copy listening activity again, with the new ID
```

Why IDs went missing: the identity v2 migration (3.2.3) gave every install a fresh ID and threw the old one away, so only the new one was merged at the next login; reinstalls (beta to stable) and builds before 3.2 (which never identify at all) did the same. On almost every phone the old ID's last play is seconds to minutes before the first event under the new ID or the email, usually at the 3.2.3 update, and the server's `sessions.device` gives the phone model at login. Those two clues found the old IDs of every account in December 2026.

From the build after that, the app claims its own IDs: `AnalyticsManager` keeps the ID the migration replaces (never across a logout or account switch, which clear the list), and while logged in sends the current and kept IDs to `POST /account/installs`. The Worker stores them in `wrapped_claims` (UUIDs only, 20 per call, 60 per account; the first account to claim an ID keeps it) and marks the account's snapshots stale so they are recounted. A reinstall still starts a new ID the app cannot know about; those need a hand claim as above.

## The app screen

`app/src/main/java/com/example/juke/wrapped/` holds the whole screen. Its only public surface is `WrappedHomeCard()`, called once from `HomeScreen`. The card shows from 5 to 31 December (local date) when logged in, and makes no network call until it is opened. The story is a full-screen dialog over the app. Everything before `estimated_before` is labelled as estimated, and skips, sources and albums carry "from <date>".

**Milestones.** The different-songs number and the minutes wheels count up in stages, modelled on a recording of Spotify's counter. Each run to the next named mark takes 600 ms: it picks up speed quickly, then coasts into the mark and rests there 200 ms, so the count reads as slowing, never stopping, before it moves on. The marks run from Opening Act at 100 to Living Library at 10,000 for songs, and from Pressed Play at 100 to Never Off at 100,000 for minutes. The tag is plain words above the number, with no pill or badge. It crossfades in 160 ms while the count slows into a mark (at 90% of the run), and the number's colour blends to that level's colour along the run. Each counter wheel rolls from its start digit to its end digit with the run, and spins once round instead of flickering through more than 20 digits. After the final landing, a soft glow comes up behind the number, then a line names the next mark and how far off it is. While a count runs it rattles sideways, harder the faster it goes (Spotify's centred number gets the same look from proportional digits; ours is left-aligned, so the rattle is explicit). The minutes panel works like a slot machine: at each mark it takes a sharp jolt (`jolt`, 380 ms). The minutes also heat the whole screen from cold to hot (`W.Heat`: ice blue below the first mark, then cyan, teal, lime, yellow, amber, orange, red, magenta, white heat at Never Off). The tint is a wash plus a glow round the number, stronger the hotter it runs, with a brief flare at each mark (`heatTint`, drawn from `CardBody` under everything on the card). The card stays until the count lands. The lists are `SongMilestones` and `MinuteMilestones` in `WrappedLogic.kt`.

**Motion.** Every card keeps moving gently while it is on screen: the backdrop art drifts (Ken Burns) and the grain flickers, and each card has its own idle touch (floating headlines, light sweeps, a pulsing ring, drifting artist rows, an equalizer while music plays). One ambient clock drives it, read only while drawing; it is off when the system's animations are off. Helpers are in `WrappedStyle.kt`.

**Music.** The story plays 30 s of a song behind its cards (`WrappedSound.kt`): song #5 (or #4) from the opener, then #3, #2 and #1 on the countdown cards, with #1 running on under the top five. With fewer than four top songs the opener takes an artist's, album's or genre's song outside the top 3 instead. After that come the top artist's and top album's most played song on those cards, and on the genre card the first genre song not heard yet. Each genre has its own song (the most played song by any fetched artist tagged with it, none shared with a higher genre); tapping a genre plays it and holds the story on that card. Each song plays once; a card without a new song keeps the current one running. The next new song buffers on a second player while the current one plays, so a change is an immediate crossfade. The Worker picks those songs from the 50 most played (`song` on `top_artists`, `top_albums`, `top_genres`). Audio comes from the user's own download or cached stream first, otherwise from the song's Spotify entry (in the market set in Settings) and the JUKES backend's YouTube audio. It plays in its own small player, never the app's queue, so it is not counted as listening; it takes transient audio focus, so the app's player pauses and resumes after. A speaker button mutes it, remembered on the device. When the app goes to the background the music pauses at once, from a lifecycle observer: Compose stops its frame clock in the background, so a composition effect would never run. The story keeps its audio focus while it is open, so the app's own player does not start up in the background either. The music fades back in when the app returns.

**Countdown.** After the persona card come #3, #2 and #1, one card each (`WrappedRank.kt`), then the top five. The design avoids Spotify's cover wall. A rank card opens with a clue: when the song was played (`days` on each top song: one mark per day, taller for more plays) and one fact from those days (`factLine`: weeks in a row, a binge day, a run of days, or the first day). Meanwhile the song plays muffled, as if through a wall: `WrappedTap` is a low-pass filter at 320 Hz on the story's own players. It opens over 520 ms on the song's hook, the line sung most often in its synced lyrics (`hookIndex`), and the clip starts 3 s before it (`hookClip`). The filter counts samples since the clip began, so it opens on the hook's exact sample however far the audio output buffers ahead. Until then the card's rank number stands large in its heat colour (#3 orange, #2 red, #1 white-hot), swelling with the muffled level. At that moment the cover comes in with the number laid over it (#1's cover drops in as slices that shift with the music), the song's name stamps in under it with a knock, and under a rule the hook's words light up as they are sung, then follow the song. Before the name, or with no lyrics, that space holds the song's minutes, plays and days. The cards use the story's own type, colours and left edge; an earlier cream jukebox strip was dropped as out of place. Lyrics come only from the phone's own cache (the song's row in the library, saved when it was played with lyrics), shifted by the user's timing correction for that song, as in the player; Wrapped never fetches lyrics. Timing that `LyricsTrust` rejects is ignored. Without cached lyrics there is no hook and no lyric line: the clip keeps its usual start, nothing is muffled, and the name comes after 1.8 s of music (2.6 s when silent, 7 s at most). With system animations off, everything shows at once and nothing is muffled. The countdown cards show no cover behind them, so the backdrop doesn't give the song away. The top five shows #1 large with its number over the cover, then 2 to 5 as rows with their minutes, the number the list is ranked by (plays can run in a different order). The Worker adds `days` (`[day of year from 0, plays]`) to each top song from the same daily reports and estimate as the totals; snapshots stored before it get `days` at their next recount.

To remove Wrapped from the app, delete that package, `res/font/wrapped_archivo.ttf` (Archivo, OFL) and the one `WrappedHomeCard` line in `HomeScreen`.

## Privacy

- Analytics can be turned off in Power Tools. That stops capture and reports and clears the saved rows.
- Email is the PostHog distinct id when logged in. Logging out resets PostHog and rotates the install id.

## Retention

The PostHog project keeps events for 12 months. A January refresh keeps the latest snapshot that still covers previously observed listening days. Starting February 1, the Worker serves the stored snapshot for the prior year, or returns HTTP 410 if it never saved one. [PostHog retention and cleanup](https://posthog.com/docs/privacy/data-storage#when-expired-events-are-deleted)

## Deploy the Worker

Run from `spotdown-kv-worker/`. Node is not needed.

```bash
bun test                                                        # unit tests
bunx wrangler deploy --dry-run --outdir "$TMPDIR/wr-out"        # bundles and checks bindings, uploads nothing
bunx wrangler d1 migrations list jukes-shares --remote          # what is pending
bunx wrangler d1 migrations apply jukes-shares --remote         # applies 0005_wrapped_cache.sql, 0006_wrapped_claims.sql
bunx wrangler secret put POSTHOG_PERSONAL_API_KEY               # PostHog personal API key, query read + person write
bunx wrangler deploy
```

`POSTHOG_API_HOST` and `POSTHOG_PROJECT_ID` are plain vars in `wrangler.toml`. Until the secret is set, `/account/wrapped` answers 503 and everything else works as before.

Create the personal API key in PostHog under your account settings. It needs read access to queries and persons, and write access to persons only for account deletion. Scope it to the JUKE project.

`wrangler dev` does not work under Bun, so check a deployed route with a real login token:

```bash
curl -s -H "X-App-Secret: $APP_SECRET" -H "Authorization: Bearer $TOKEN" \
  "https://spotdown-kv-worker.meek.workers.dev/account/wrapped?year=2026"
```
