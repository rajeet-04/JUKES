-- Replies to in-app requests and reports: written by hand or by an agent through /admin, shown only to the install that asked.
-- Rows filed before this migration have no text; they show up in /admin with their issue number only.
ALTER TABLE reports ADD COLUMN kind TEXT;
ALTER TABLE reports ADD COLUMN description TEXT;
ALTER TABLE reports ADD COLUMN app TEXT;
ALTER TABLE reports ADD COLUMN reply TEXT;
ALTER TABLE reports ADD COLUMN replied_at INTEGER;
