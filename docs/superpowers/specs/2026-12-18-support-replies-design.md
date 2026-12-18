# Support replies (issue #49)

## Why
A user typed "how do I download a playlist" into the in-app request box. It became a GitHub issue and the answer went there as a comment, which the asker never sees (the app files anonymously). Answers must come back inside the app, visible only to the person who asked. The owner answers by hand, with a second Claude agent checking and answering through a key.

## Goals
- A reply written for a request reaches that install's app and no other.
- The owner or a Claude agent can list open requests and post a reply with a bearer key (a Worker secret, rotatable without an app release).
- Free tier only: D1 plus the existing Worker.

## Non-goals
Threads (a follow-up is a new request), push to one install, automatic answering, a reply UI in the app.

## Approaches
- Delivery: A) the app fetches on open, only for installs that filed a request (chosen); B) a push to a per-install FCM topic (more code and an extra subscription per install; later if wanted).
- Agent access: A) bearer key on `/admin/...` routes (chosen); wrangler D1 commands need the owner's machine and login.

## Design (calls are the author's)
- Migration `0007`: `reports` gains `kind`, `description` (already scrubbed), `app` (scrubbed JSON, clipped), `reply`, `replied_at`. Rows filed before it have no text and show only their issue number. Reports are still purged after 30 days.
- `GET /admin/requests?status=open|answered|all&limit=` and `POST /admin/requests/:id/reply {body}` (max 2000 chars, plain text; a second post edits). Auth: `Authorization: Bearer <ADMIN_API_KEY>`, compared in constant time; the routes answer 404 until the secret is set. Logs are never returned.
- `GET /report/replies` with `X-App-Secret` and `X-Install-Id`: returns that install's replies with the question. The 128-bit install ID is the isolation (GitHub shows 8 characters of it).
- App (revised 2026-12-18): Home's lightbulb opens one Help & feedback sheet with tabs Request, Report a bug and Answers; the startup reply sheet and the Settings card were dropped. `POST /report` also returns the request id, so the phone can list its unanswered questions. A dot on the lightbulb marks unseen answers. Answers are kept on the phone (latest 50); the app fetches on open and when the sheet opens, only if it filed a request (or once after this update, in case it filed earlier).
- `docs/SUPPORT_REPLIES.md` documents the calls for the agent.
