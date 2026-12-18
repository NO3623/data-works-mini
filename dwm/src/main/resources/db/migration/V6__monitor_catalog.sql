-- Stage 7: M7/M8 support. V1-V5 stay immutable.
-- Adds JDBC probe history and a dedicated wait reason for heap-pressure protection.

CREATE TABLE IF NOT EXISTS dwm.probe_log (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    team_id BIGINT NOT NULL REFERENCES dwm.team(id) ON DELETE CASCADE,
    connection_id BIGINT NOT NULL REFERENCES dwm.cluster_connection(id) ON DELETE CASCADE,
    status VARCHAR(16) NOT NULL CHECK (status IN ('UP', 'DOWN')),
    latency_ms BIGINT NOT NULL DEFAULT 0,
    error_summary VARCHAR(512),
    checked_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS ix_probe_log_connection_checked
    ON dwm.probe_log (connection_id, checked_at DESC);
CREATE INDEX IF NOT EXISTS ix_probe_log_team_checked
    ON dwm.probe_log (team_id, checked_at DESC);

-- Heap pressure protection keeps READ tasks queued with an explicit wait reason
-- instead of consuming a slot; WRITE tasks are unaffected.
ALTER TABLE dwm.execution_task DROP CONSTRAINT IF EXISTS execution_task_wait_reason_check;
ALTER TABLE dwm.execution_task ADD CONSTRAINT execution_task_wait_reason_check
    CHECK (wait_reason IN ('GLOBAL_SLOT', 'TEAM_QUOTA', 'TEAM_PAUSED',
                           'REPOSITORY_QUOTA', 'DAG_QUOTA', 'LOCK', 'HEAP_PRESSURE'));
