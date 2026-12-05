-- Old anonymous install ids an account owns, for listening PostHog never linked to the account's person.
-- Before identity v2 the app rotated its install id without telling PostHog, so those events stayed personless.
-- Added by hand (see docs/WRAPPED.md); deleting a row undoes it.
CREATE TABLE wrapped_claims (
    distinct_id TEXT PRIMARY KEY,
    user_id     TEXT NOT NULL,
    claimed_at  INTEGER NOT NULL
);
CREATE INDEX wrapped_claims_user ON wrapped_claims (user_id);
