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

`kind` is `feature` or `bug`. `has_image` is true when the user attached a screenshot. Requests filed before 18 Dec 2026 have no `description`: read their GitHub issue (`issue`). Logs are never returned; for a bug the owner reads them with the wrangler command in the issue.

## Screenshot

```bash
curl -s -H "Authorization: Bearer $ADMIN_API_KEY" "$BASE/admin/requests/<id>/image" -o shot.jpg
```

A JPEG (at most 600 KB, longer side 1280 px), 404 if the request has none. Screenshots are private: they are never put on the public GitHub issue, which only says "Screenshot attached (private)". They are deleted with the request after 30 days. Treat them as personal data: don't paste them into issues, replies or other tools, and don't repeat what is visible in them.

## Reply

```bash
curl -s -X POST -H "Authorization: Bearer $ADMIN_API_KEY" -H "Content-Type: application/json" \
  -d '{"body":"Open the playlist and tap Save Playlist Offline under its header."}' "$BASE/admin/requests/<id>/reply"
```

Plain text, up to 2000 characters, trimmed. Posting again to the same `id` replaces the reply and shows it again. Write to one person: short, concrete, with the exact buttons to tap in the app. Do not put emails, keys or other users' details in a reply.

## What the user sees

Home's lightbulb opens **Help & feedback** with three tabs: Request, Report a bug and Answers. Both forms file a GitHub issue through `POST /report`, which now returns `{ "issue": 49, "id": "<request id>" }`; the phone keeps the question and the id. A dot on the lightbulb says an answer has not been looked at yet. The Answers tab lists answers newest first, with the new ones marked, and questions still waiting for an answer below them. Answers are stored on the phone (the latest 50), so they stay readable after the server forgets them.

The phone fetches with `GET /report/replies` (app secret plus the install ID) on app open and when the sheet opens, only if it has filed a request. The server keeps requests 30 days, like reports; a question still waiting after that is dropped from the list, and a reply to a request older than 30 days has nowhere to go.
