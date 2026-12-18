-- One optional screenshot per request or report. Private: it is never put on the public GitHub issue and is only
-- readable through /admin/requests/:id/image. Purged with the report (30 days).
CREATE TABLE report_images (
    report_id  TEXT PRIMARY KEY,
    image      BLOB NOT NULL,
    created_at INTEGER NOT NULL
);
CREATE INDEX report_images_created ON report_images (created_at);
