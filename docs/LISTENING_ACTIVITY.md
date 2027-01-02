# Listening activity

Settings > Listening activity shows a logged-in account what it played, by week, month, year or in all, with one day or month a tap away. The daily reports behind it are described in [WRAPPED.md](WRAPPED.md).

## How it works

1. PostHog holds `daily_listening_report` events. The Worker (`spotdown-kv-worker/src/activity.ts`) copies them into D1, one trimmed row per report, and never asks for the same one twice.
2. `GET /account/activity?from=&to=[&prev_from=&prev_to=]` adds the rows up in D1 and answers without touching PostHog. `stale: true` means the last check is over an hour old.
3. The app then calls `POST /account/activity/sync` until `more` is false, and loads again. One step is one page of reports, or up to a month of estimated days.
4. The app adds listens that are only on the phone: today's, and days not sent yet (`ActivityLogic.withLocal`).

## Rules that matter

- **The bookmark is the arrival time** (`created_at` in PostHog), not the day a report covers. Phones upload a day when the app is next opened. Of the first 414 reports, half took over 25 hours after noon of their day, and the slowest about 15 days.
- Each sync reads one hour further back than the bookmark. Rows are keyed by the event's uuid, so a repeat changes nothing. Two reports for one day are two rows.
- The bookmark and the rows are saved in one D1 batch. When PostHog fails, nothing moves.
- A newly claimed install ID brings old events, so `claimInstalls` restarts the copy. `rev` stops a sync already running from undoing that.
- **Days before the first report are estimated** from `song_played`, in the time zone of the account's reports. They are stored as `est:<day>` and ignored from the first measured day on. They have no albums or skips.
- PostHog drops events after 12 months. The D1 rows are then the only copy, so they are not a cache to clear. Deleting the account deletes them.

## Import

The `*/2 * * * *` cron works on one account per run, when `ACTIVITY_IMPORT` allows it (`all`, the default in `wrangler.toml`; one account id; or `off`): new, half-imported, or not checked for a week. So history is saved even for people who never open the screen. With nobody due, a run is a single query.

## Limits

- No time per play: reports hold songs per day and minutes per hour.
- Another device's listening appears once that device has sent the day.
- The desktop app sends no reports, so listening there is not counted.

## Deploy

From `spotdown-kv-worker/`, the migration first:

```bash
bun test
bunx wrangler d1 migrations apply jukes-shares --remote   # 0009_activity.sql
bunx wrangler deploy                                       # add --var ACTIVITY_IMPORT:<user id> to import one account only
```
