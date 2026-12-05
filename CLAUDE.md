# CLAUDE.md

Project notes for Claude Code. Keep this short and current.

## Next task: Wrapped screen (2026-12-06)

Build the in-app Wrapped screen. The server side already exists and is on `beta`.

- **Server:** `GET /account/wrapped?year=` in `spotdown-kv-worker/src/wrapped.ts`. Read `docs/WRAPPED.md` first.
- **Data source:** `daily_listening_report` events from the phone (`app/src/main/java/com/example/juke/analytics/DailyReport.kt`). The Worker reads the current account's PostHog person only.
- **Fields to show:** plays, skips and skip rate, minutes, active days, longest streak, distinct songs, top 5 songs, top 5 artists, top 5 albums, top 5 genres, minutes by hour, minutes by weekday, minutes by source.

### Known issues to settle before or during the build

1. **Pre-login listening (settled 2026-12-05).** Old install IDs are claimed per account in D1 `wrapped_claims`, not merged in PostHog. The period before the first daily report is estimated from `song_played`. The response's `estimated_before` marks where measured data starts; the screen must label the earlier part as estimated. See `docs/WRAPPED.md`.
2. **Skip rate (settled).** The Worker computes skips and the skip rate from measured reports only. Show them with "from <estimated_before>".
3. **Genres depend on Spotify.** If Spotify returns no genres, the genre section must show an empty state, not a blank card.
4. **December is partial.** PostHog data ended 4 Dec 2026 when this note was written. Mark the current year as "so far".

### Chat reference

The planning chat for the Wrapped work (data checks, design questions, and the numbers above) is in this transcript:

`/Users/rajeet/.claude/projects/-Users-rajeet-StudioProjects-JUKES/3f74c901-70eb-4789-8102-a1d376602217.jsonl`

Read it for context before changing the Wrapped data model. Do not copy its contents into the repo.

### Done when

- The screen loads `/account/wrapped` for the signed-in user and shows every field above.
- Empty and partial-year states are handled.
- `./gradlew :app:testDebugUnitTest` passes for any changed module.
- No Claude attribution in commits or PR text.
