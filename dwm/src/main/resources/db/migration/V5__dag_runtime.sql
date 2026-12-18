-- Stage 6: DAG runtime support. V1-V4 stay immutable; all DAG changes land here.

-- Unify failure policy values: STOP_ON_FAILURE (default) / CONTINUE_ON_FAILURE / PAUSE_ON_FAILURE.
ALTER TABLE dwm.dag ALTER COLUMN failure_policy SET DEFAULT 'STOP_ON_FAILURE';
UPDATE dwm.dag SET failure_policy = 'STOP_ON_FAILURE' WHERE failure_policy IS NULL OR failure_policy = 'STOP';

-- Nodes may pin a connection and a script version; both are validated against the team on save.
ALTER TABLE dwm.dag_node
    ADD COLUMN IF NOT EXISTS connection_id BIGINT REFERENCES dwm.cluster_connection(id) ON DELETE SET NULL;
ALTER TABLE dwm.dag_node
    ADD COLUMN IF NOT EXISTS script_version INTEGER;

-- Run timestamps, rerun mode and PARTIAL_SUCCESS.
ALTER TABLE dwm.dag_run
    ADD COLUMN IF NOT EXISTS started_at TIMESTAMPTZ;
ALTER TABLE dwm.dag_run
    ADD COLUMN IF NOT EXISTS finished_at TIMESTAMPTZ;
ALTER TABLE dwm.dag_run
    ADD COLUMN IF NOT EXISTS rerun_mode VARCHAR(32);

ALTER TABLE dwm.dag_run DROP CONSTRAINT IF EXISTS dag_run_status_check;
ALTER TABLE dwm.dag_run ADD CONSTRAINT dag_run_status_check
    CHECK (status IN ('QUEUED', 'RUNNING', 'PAUSED', 'SUCCESS', 'FAILED',
                      'PARTIAL_SUCCESS', 'CANCELLED', 'INTERRUPTED'));

-- Node runtime status aligned with the state machine; legacy values are kept for compatibility.
ALTER TABLE dwm.dag_run_node
    ADD COLUMN IF NOT EXISTS topo_seq INTEGER NOT NULL DEFAULT 0;
ALTER TABLE dwm.dag_run_node
    ADD COLUMN IF NOT EXISTS priority INTEGER NOT NULL DEFAULT 0;
ALTER TABLE dwm.dag_run_node
    ADD COLUMN IF NOT EXISTS queued_at TIMESTAMPTZ;

ALTER TABLE dwm.dag_run_node ALTER COLUMN status SET DEFAULT 'PENDING';
ALTER TABLE dwm.dag_run_node DROP CONSTRAINT IF EXISTS dag_run_node_status_check;
ALTER TABLE dwm.dag_run_node ADD CONSTRAINT dag_run_node_status_check
    CHECK (status IN ('PENDING', 'BLOCKED', 'QUEUED', 'RUNNING', 'SUCCESS', 'FAILED',
                      'SKIPPED', 'CANCELLED', 'INTERRUPTED',
                      'WAITING', 'READY', 'TIMEOUT'));

-- Run history must survive DAG definition edits: graph_snapshot is authoritative and node_id
-- on dag_run_node is a historical identifier, not a cascading foreign key.
ALTER TABLE dwm.dag_run_node DROP CONSTRAINT IF EXISTS dag_run_node_node_id_fkey;
