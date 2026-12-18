-- Stage 5: execution chain support. V1-V3 stay immutable.
-- Manual retries and DAG node attempts share the unique (source_key, attempt) guard.

ALTER TABLE dwm.execution_task
    ADD COLUMN IF NOT EXISTS source_key VARCHAR(128);

ALTER TABLE dwm.execution_task
    ADD COLUMN IF NOT EXISTS parser_mode VARCHAR(32) NOT NULL DEFAULT 'LEXICAL_FALLBACK';

ALTER TABLE dwm.execution_task DROP CONSTRAINT IF EXISTS execution_task_wait_reason_check;
ALTER TABLE dwm.execution_task ADD CONSTRAINT execution_task_wait_reason_check
    CHECK (wait_reason IN ('GLOBAL_SLOT', 'TEAM_QUOTA', 'TEAM_PAUSED', 'REPOSITORY_QUOTA', 'DAG_QUOTA', 'LOCK'));

CREATE UNIQUE INDEX IF NOT EXISTS uq_execution_task_source_attempt
    ON dwm.execution_task (source_key, attempt)
    WHERE source_key IS NOT NULL;

-- Team suspension only affects its own queue; the scheduler skips paused teams.
ALTER TABLE dwm.team
    ADD COLUMN IF NOT EXISTS paused BOOLEAN NOT NULL DEFAULT FALSE;

-- A lock key needs row-level shared readers and one writer row per holder.
-- V1 has lock_key as PRIMARY KEY and a FK to task; replace both in a forward migration.
ALTER TABLE dwm.execution_lock DROP CONSTRAINT IF EXISTS execution_lock_pkey;
ALTER TABLE dwm.execution_lock DROP CONSTRAINT IF EXISTS execution_lock_holder_fkey;
ALTER TABLE dwm.execution_lock
    ADD CONSTRAINT uq_execution_lock_key_holder UNIQUE (lock_key, holder);

-- Ordinary PostgreSQL row locks on this gate serialize acquisitions without
-- advisory locks or JVM-wide mutexes. Holder 0 is never stored here.
CREATE TABLE IF NOT EXISTS dwm.execution_lock_gate (
    lock_key VARCHAR(512) PRIMARY KEY,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
