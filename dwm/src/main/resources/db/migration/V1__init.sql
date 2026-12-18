-- dwm initial schema (PostgreSQL 16)
-- All business tables live in schema dwm; identifiers are snake_case.

CREATE SCHEMA IF NOT EXISTS dwm;
CREATE SEQUENCE IF NOT EXISTS dwm.execution_queue_seq;

-- ---------------------------------------------------------------------------
-- User & team
-- ---------------------------------------------------------------------------

CREATE TABLE dwm.sys_user (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    display_name VARCHAR(128),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    global_role VARCHAR(16) NOT NULL DEFAULT 'USER'
        CHECK (global_role IN ('ADMIN', 'USER')),
    auth_source VARCHAR(32) NOT NULL DEFAULT 'LOCAL',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_by BIGINT,
    updated_by BIGINT,
    CONSTRAINT uq_sys_user_username UNIQUE (username)
);

CREATE TABLE dwm.team (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code VARCHAR(32) NOT NULL CHECK (code ~ '^[a-z][a-z0-9_]{1,20}$'),
    name VARCHAR(128) NOT NULL,
    description TEXT,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_team_code UNIQUE (code)
);

CREATE TABLE dwm.team_member (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    team_id BIGINT NOT NULL REFERENCES dwm.team(id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL REFERENCES dwm.sys_user(id) ON DELETE CASCADE,
    team_role VARCHAR(16) NOT NULL
        CHECK (team_role IN ('OWNER', 'DEVELOPER', 'VIEWER')),
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_team_member_team_user UNIQUE (team_id, user_id)
);

CREATE TABLE dwm.cluster_connection (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    team_id BIGINT NOT NULL REFERENCES dwm.team(id) ON DELETE CASCADE,
    name VARCHAR(128) NOT NULL,
    jdbc_url VARCHAR(512) NOT NULL,
    cluster_ref VARCHAR(255) NOT NULL,
    username VARCHAR(128),
    password_enc TEXT,
    key_version INTEGER NOT NULL DEFAULT 1,
    extra_params JSONB NOT NULL DEFAULT '{}'::jsonb,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    max_concurrency INTEGER NOT NULL DEFAULT 1 CHECK (max_concurrency > 0),
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_cluster_connection_team_name UNIQUE (team_id, name)
);

CREATE INDEX ix_cluster_connection_cluster_ref ON dwm.cluster_connection (cluster_ref);

-- ---------------------------------------------------------------------------
-- Project / requirement / design document / repository
-- ---------------------------------------------------------------------------

CREATE TABLE dwm.project (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    team_id BIGINT NOT NULL REFERENCES dwm.team(id) ON DELETE CASCADE,
    code VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    description TEXT,
    owner_id BIGINT REFERENCES dwm.sys_user(id) ON DELETE SET NULL,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_project_team_code UNIQUE (team_id, code)
);

CREATE TABLE dwm.requirement (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id BIGINT NOT NULL REFERENCES dwm.project(id) ON DELETE CASCADE,
    code VARCHAR(64) NOT NULL,
    title VARCHAR(255) NOT NULL,
    description TEXT,
    status VARCHAR(32) NOT NULL DEFAULT 'OPEN',
    owner_id BIGINT REFERENCES dwm.sys_user(id) ON DELETE SET NULL,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_requirement_project_code UNIQUE (project_id, code)
);

CREATE TABLE dwm.design_doc (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id BIGINT NOT NULL REFERENCES dwm.project(id) ON DELETE CASCADE,
    requirement_id BIGINT REFERENCES dwm.requirement(id) ON DELETE SET NULL,
    title VARCHAR(255) NOT NULL,
    doc_type VARCHAR(32),
    status VARCHAR(32) NOT NULL DEFAULT 'DRAFT',
    owner_id BIGINT REFERENCES dwm.sys_user(id) ON DELETE SET NULL,
    latest_version_no INTEGER NOT NULL DEFAULT 0,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE dwm.design_doc_version (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    design_doc_id BIGINT NOT NULL REFERENCES dwm.design_doc(id) ON DELETE CASCADE,
    version_no INTEGER NOT NULL,
    content TEXT NOT NULL,
    content_format VARCHAR(16) NOT NULL DEFAULT 'MARKDOWN',
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_design_doc_version UNIQUE (design_doc_id, version_no)
);

CREATE TABLE dwm.repository (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    project_id BIGINT NOT NULL REFERENCES dwm.project(id) ON DELETE CASCADE,
    name VARCHAR(128) NOT NULL,
    description TEXT,
    default_connection_id BIGINT REFERENCES dwm.cluster_connection(id) ON DELETE SET NULL,
    layout JSONB NOT NULL DEFAULT '{}'::jsonb,
    deleted_at TIMESTAMPTZ,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_repository_project_name UNIQUE (project_id, name)
);

CREATE TABLE dwm.hql_script (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    repository_id BIGINT NOT NULL REFERENCES dwm.repository(id) ON DELETE CASCADE,
    name VARCHAR(128) NOT NULL,
    description TEXT,
    default_db VARCHAR(128),
    timeout_sec INTEGER NOT NULL DEFAULT 600 CHECK (timeout_sec > 0),
    current_version INTEGER NOT NULL DEFAULT 1,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_hql_script_repository_name UNIQUE (repository_id, name)
);

CREATE TABLE dwm.hql_script_version (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    script_id BIGINT NOT NULL REFERENCES dwm.hql_script(id) ON DELETE CASCADE,
    version_no INTEGER NOT NULL,
    content TEXT NOT NULL,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_hql_script_version UNIQUE (script_id, version_no)
);

CREATE TABLE dwm.repo_table_meta (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    repository_id BIGINT NOT NULL REFERENCES dwm.repository(id) ON DELETE CASCADE,
    connection_id BIGINT REFERENCES dwm.cluster_connection(id) ON DELETE SET NULL,
    db_name VARCHAR(128) NOT NULL,
    table_name VARCHAR(128) NOT NULL,
    "columns" JSONB NOT NULL DEFAULT '[]'::jsonb,
    ddl TEXT,
    partitions JSONB NOT NULL DEFAULT '[]'::jsonb,
    refreshed_at TIMESTAMPTZ,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_repo_table_meta UNIQUE (repository_id, connection_id, db_name, table_name)
);

CREATE TABLE dwm.repo_sample (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    repository_id BIGINT NOT NULL REFERENCES dwm.repository(id) ON DELETE CASCADE,
    connection_id BIGINT REFERENCES dwm.cluster_connection(id) ON DELETE SET NULL,
    db_name VARCHAR(128) NOT NULL,
    table_name VARCHAR(128) NOT NULL,
    sample JSONB NOT NULL DEFAULT '[]'::jsonb,
    row_count BIGINT NOT NULL DEFAULT 0,
    truncated BOOLEAN NOT NULL DEFAULT FALSE,
    refreshed_at TIMESTAMPTZ,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_repo_sample UNIQUE (repository_id, connection_id, db_name, table_name)
);

-- ---------------------------------------------------------------------------
-- DAG definition (created before execution_task so it can be referenced)
-- ---------------------------------------------------------------------------

CREATE TABLE dwm.dag (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    repository_id BIGINT NOT NULL REFERENCES dwm.repository(id) ON DELETE CASCADE,
    team_id BIGINT NOT NULL REFERENCES dwm.team(id) ON DELETE CASCADE,
    name VARCHAR(128) NOT NULL,
    version INTEGER NOT NULL DEFAULT 1,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    failure_policy VARCHAR(32) NOT NULL DEFAULT 'STOP',
    timeout_sec INTEGER,
    max_parallel INTEGER NOT NULL DEFAULT 1 CHECK (max_parallel > 0),
    deleted_at TIMESTAMPTZ,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_dag_team_name_version UNIQUE (team_id, name, version)
);

CREATE TABLE dwm.dag_node (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    dag_id BIGINT NOT NULL REFERENCES dwm.dag(id) ON DELETE CASCADE,
    name VARCHAR(128) NOT NULL,
    node_type VARCHAR(32) NOT NULL DEFAULT 'HQL',
    script_id BIGINT REFERENCES dwm.hql_script(id) ON DELETE SET NULL,
    script_version_id BIGINT,
    sql_text TEXT,
    params JSONB NOT NULL DEFAULT '{}'::jsonb,
    priority INTEGER NOT NULL DEFAULT 0,
    topo_seq INTEGER NOT NULL DEFAULT 0,
    order_index INTEGER NOT NULL DEFAULT 0,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_dag_node_name UNIQUE (dag_id, name)
);

CREATE TABLE dwm.dag_edge (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    dag_id BIGINT NOT NULL REFERENCES dwm.dag(id) ON DELETE CASCADE,
    from_node_id BIGINT NOT NULL REFERENCES dwm.dag_node(id) ON DELETE CASCADE,
    to_node_id BIGINT NOT NULL REFERENCES dwm.dag_node(id) ON DELETE CASCADE,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_dag_edge UNIQUE (dag_id, from_node_id, to_node_id)
);

CREATE TABLE dwm.dag_run (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    dag_id BIGINT NOT NULL REFERENCES dwm.dag(id) ON DELETE CASCADE,
    dag_version INTEGER NOT NULL,
    team_id BIGINT NOT NULL REFERENCES dwm.team(id) ON DELETE CASCADE,
    repository_id BIGINT NOT NULL REFERENCES dwm.repository(id) ON DELETE CASCADE,
    graph_snapshot JSONB NOT NULL DEFAULT '{}'::jsonb,
    status VARCHAR(24) NOT NULL DEFAULT 'QUEUED'
        CHECK (status IN ('QUEUED', 'RUNNING', 'PAUSED', 'SUCCESS', 'FAILED', 'CANCELLED', 'INTERRUPTED')),
    params JSONB NOT NULL DEFAULT '{}'::jsonb,
    triggered_by BIGINT REFERENCES dwm.sys_user(id) ON DELETE SET NULL,
    rerun_of BIGINT REFERENCES dwm.dag_run(id) ON DELETE SET NULL,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_dag_run_dag_status ON dwm.dag_run (dag_id, status);

-- One active run per DAG definition; covers QUEUED/RUNNING/PAUSED as required.
CREATE UNIQUE INDEX uq_dag_run_active_one
    ON dwm.dag_run (dag_id)
    WHERE status IN ('QUEUED', 'RUNNING', 'PAUSED');

-- ---------------------------------------------------------------------------
-- Execution
-- ---------------------------------------------------------------------------

CREATE TABLE dwm.execution_task (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    team_id BIGINT NOT NULL REFERENCES dwm.team(id) ON DELETE CASCADE,
    repository_id BIGINT REFERENCES dwm.repository(id) ON DELETE SET NULL,
    connection_id BIGINT REFERENCES dwm.cluster_connection(id) ON DELETE SET NULL,
    submitter_id BIGINT REFERENCES dwm.sys_user(id) ON DELETE SET NULL,
    sql_text TEXT NOT NULL,
    task_type VARCHAR(8) NOT NULL DEFAULT 'READ' CHECK (task_type IN ('READ', 'WRITE')),
    status VARCHAR(24) NOT NULL DEFAULT 'QUEUED'
        CHECK (status IN ('QUEUED', 'WAITING', 'DISPATCHED', 'RUNNING', 'PAUSED',
                          'SUCCESS', 'FAILED', 'TIMEOUT', 'CANCELLED', 'INTERRUPTED')),
    queue_seq BIGINT NOT NULL DEFAULT nextval('dwm.execution_queue_seq'),
    attempt INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ,
    wait_reason VARCHAR(24)
        CHECK (wait_reason IN ('GLOBAL_SLOT', 'TEAM_QUOTA', 'TEAM_PAUSED', 'LOCK')),
    wait_since TIMESTAMPTZ,
    lock_keys JSONB NOT NULL DEFAULT '[]'::jsonb,
    dag_run_id BIGINT REFERENCES dwm.dag_run(id) ON DELETE SET NULL,
    dag_node_id BIGINT REFERENCES dwm.dag_node(id) ON DELETE SET NULL,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    error_code VARCHAR(64),
    error_message TEXT,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_execution_task_attempt UNIQUE (dag_run_id, dag_node_id, attempt)
);

CREATE INDEX ix_execution_task_queue_seq ON dwm.execution_task (queue_seq);
CREATE INDEX ix_execution_task_status_team ON dwm.execution_task (status, team_id);
CREATE INDEX ix_execution_task_next_attempt ON dwm.execution_task (next_attempt_at);
CREATE INDEX ix_execution_task_submitter ON dwm.execution_task (submitter_id);

CREATE TABLE dwm.execution_result (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    task_id BIGINT NOT NULL REFERENCES dwm.execution_task(id) ON DELETE CASCADE,
    "columns" JSONB NOT NULL DEFAULT '[]'::jsonb,
    rows JSONB NOT NULL DEFAULT '[]'::jsonb,
    truncated BOOLEAN NOT NULL DEFAULT FALSE,
    row_limit INTEGER NOT NULL DEFAULT 5000,
    byte_limit BIGINT NOT NULL DEFAULT 5242880,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_execution_result_task UNIQUE (task_id)
);

CREATE TABLE dwm.execution_lock (
    lock_key VARCHAR(512) PRIMARY KEY,
    mode VARCHAR(8) NOT NULL DEFAULT 'WRITE' CHECK (mode IN ('READ', 'WRITE')),
    holder BIGINT NOT NULL REFERENCES dwm.execution_task(id) ON DELETE CASCADE,
    acquired_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    heartbeat_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_execution_lock_expires_at ON dwm.execution_lock (expires_at);
CREATE INDEX ix_execution_lock_holder ON dwm.execution_lock (holder);

CREATE TABLE dwm.dag_run_node (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    dag_run_id BIGINT NOT NULL REFERENCES dwm.dag_run(id) ON DELETE CASCADE,
    node_id BIGINT NOT NULL REFERENCES dwm.dag_node(id) ON DELETE CASCADE,
    status VARCHAR(24) NOT NULL DEFAULT 'WAITING'
        CHECK (status IN ('WAITING', 'READY', 'RUNNING', 'SUCCESS', 'FAILED', 'TIMEOUT',
                          'CANCELLED', 'SKIPPED', 'INTERRUPTED')),
    attempt INTEGER NOT NULL DEFAULT 0,
    task_id BIGINT REFERENCES dwm.execution_task(id) ON DELETE SET NULL,
    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    error TEXT,
    skip_reason TEXT,
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_dag_run_node_attempt UNIQUE (dag_run_id, node_id, attempt)
);

CREATE INDEX ix_dag_run_node_task ON dwm.dag_run_node (task_id);

-- ---------------------------------------------------------------------------
-- Audit
-- ---------------------------------------------------------------------------

CREATE TABLE dwm.audit_log (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    team_id BIGINT REFERENCES dwm.team(id) ON DELETE SET NULL,
    repository_id BIGINT REFERENCES dwm.repository(id) ON DELETE SET NULL,
    actor_id BIGINT REFERENCES dwm.sys_user(id) ON DELETE SET NULL,
    action VARCHAR(64) NOT NULL,
    resource_type VARCHAR(64),
    resource_id VARCHAR(64),
    severity VARCHAR(16) NOT NULL DEFAULT 'INFO'
        CHECK (severity IN ('INFO', 'WARN', 'ERROR')),
    detail JSONB NOT NULL DEFAULT '{}'::jsonb,
    client_ip VARCHAR(64),
    created_by BIGINT,
    updated_by BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_audit_log_team_created ON dwm.audit_log (team_id, created_at DESC);
CREATE INDEX ix_audit_log_actor_created ON dwm.audit_log (actor_id, created_at DESC);
CREATE INDEX ix_audit_log_resource ON dwm.audit_log (resource_type, resource_id);
