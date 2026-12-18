-- Stage 2: explicit first-login password-change flag.
-- V1 is immutable; this is a forward-only migration.

ALTER TABLE dwm.sys_user
    ADD COLUMN IF NOT EXISTS must_change_password BOOLEAN NOT NULL DEFAULT FALSE;
