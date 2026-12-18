# Answering in-app requests

Users file feature requests and bug reports from inside JUKES. Each becomes a GitHub issue and a row in D1 `reports`. A reply written here is shown in the app, once, only to the install that asked. Design: `docs/superpowers/specs/2026-12-18-support-replies-design.md`.

## Access

Base URL: `https://j.rajeet.in` (the app's `SHARE_BASE_URL`). Every call needs `Authorization: Bearer <ADMIN_API_KEY>`. The key is a Worker secret; rotate it with `bunx wrangler secret put ADMIN_API_KEY`, no app release needed. Until it is set the routes answer 404. Keep the key out of the repo and out of replies.

## List requests

```bash
curl -s -H "Authorization: Bearer $ADMIN_API_KEY" "$BASE/admin/requests?status=open"
```

`status` is `open` (no reply yet, oldest first, the default), `answered` or `all`; `limit` up to 100. Each item:

```json
{ "id": "ab12cd34ef56ab12", "kind": "feature", "issue": 49, "description": "how do I download a playlist",
  "app": { "version": "3.2.4 (35)", "device": "Xiaomi 24095PCADI", "android": "15 (API 35)" },
  "created_at": 1797000000000, "reply": null, "replied_at": null }
```

`kind` is `feature` or `bug`. Requests filed before 18 Dec 2026 have no `description`: read their GitHub issue (`issue`). Logs are never returned; for a bug the owner reads them with the wrangler command in the issue.

## Reply

```bash
curl -s -X POST -H "Authorization: Bearer $ADMIN_API_KEY" -H "Content-Type: application/json" \
  -d '{"body":"Open the playlist and tap Save Playlist Offline under its header."}' "$BASE/admin/requests/<id>/reply"
```

Plain text, up to 2000 characters, trimmed. Posting again to the same `id` replaces the reply and shows it again. Write to one person: short, concrete, with the exact buttons to tap in the app. Do not put emails, keys or other users' details in a reply.

## What the user sees

On the next app open, a sheet "We answered your request" with the question and the answer. Replies are fetched with `GET /report/replies` (app secret plus the install ID) and are kept 30 days, like the reports. A reply to a request older than 30 days has nowhere to go: those rows are already purged.
