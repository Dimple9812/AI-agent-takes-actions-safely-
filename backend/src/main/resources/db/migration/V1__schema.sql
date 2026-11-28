-- Incidents, the agent's step-by-step trace, approvals, a hash-chained audit log, incident memory, evaluation.

CREATE TABLE incidents (
    id              BIGSERIAL PRIMARY KEY,
    public_id       VARCHAR(24)  NOT NULL UNIQUE,          -- unguessable id used in URLs
    approval_key    CHAR(64)     NOT NULL,                 -- sha-256 of the starter's approval secret
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at     TIMESTAMPTZ,
    environment     VARCHAR(16)  NOT NULL,                 -- SIMULATED | RENDER
    scenario_id     VARCHAR(48),
    service         VARCHAR(64)  NOT NULL,
    title           TEXT         NOT NULL,
    alert           TEXT         NOT NULL,
    mode            VARCHAR(16)  NOT NULL,                 -- EXECUTE | DRY_RUN
    scopes          TEXT         NOT NULL,                 -- comma-separated granted scopes
    status          VARCHAR(24)  NOT NULL,                 -- RUNNING | AWAITING_APPROVAL | RESOLVED | ESCALATED | FAILED | STOPPED
    started_by      VARCHAR(16)  NOT NULL,                 -- PUBLIC | ADMIN | EVAL
    client_hash     CHAR(16),
    summary         TEXT,
    root_cause      TEXT,
    conversation    JSONB        NOT NULL DEFAULT '[]',    -- exact provider messages, replayed verbatim on resume
    sim_state       JSONB,                                 -- simulated environment state
    model_calls     INT          NOT NULL DEFAULT 0,
    input_tokens    BIGINT       NOT NULL DEFAULT 0,
    output_tokens   BIGINT       NOT NULL DEFAULT 0,
    cost_usd        NUMERIC(14, 8) NOT NULL DEFAULT 0,
    error           TEXT
);
CREATE INDEX idx_incidents_created ON incidents (created_at DESC);

CREATE TABLE steps (
    id              BIGSERIAL PRIMARY KEY,
    incident_id     BIGINT       NOT NULL REFERENCES incidents (id) ON DELETE CASCADE,
    seq             INT          NOT NULL,
    at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    kind            VARCHAR(24)  NOT NULL,   -- ALERT | THOUGHT | TOOL_CALL | TOOL_RESULT | APPROVAL | FINAL | ERROR
    tool            VARCHAR(48),
    args            JSONB,
    content         TEXT,
    decision        VARCHAR(24),             -- ALLOWED | DRY_RUN | NEEDS_APPROVAL | APPROVED | REJECTED | BLOCKED
    risk            VARCHAR(8),
    flagged         BOOLEAN      NOT NULL DEFAULT false,   -- tool output looked like an instruction (possible prompt injection)
    UNIQUE (incident_id, seq)
);

CREATE TABLE approvals (
    id              BIGSERIAL PRIMARY KEY,
    incident_id     BIGINT       NOT NULL REFERENCES incidents (id) ON DELETE CASCADE,
    tool_call_id    TEXT         NOT NULL,
    tool            VARCHAR(48)  NOT NULL,
    args            JSONB        NOT NULL,
    reason          TEXT,
    status          VARCHAR(16)  NOT NULL,   -- PENDING | APPROVED | REJECTED | EXPIRED
    requested_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    decided_at      TIMESTAMPTZ,
    decided_by      VARCHAR(32),
    note            TEXT
);
CREATE INDEX idx_approvals_pending ON approvals (status) WHERE status = 'PENDING';

-- Append-only. Each row stores the hash of the previous row, so editing or deleting history breaks the chain.
CREATE TABLE audit_log (
    id              BIGSERIAL PRIMARY KEY,
    at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    incident_id     BIGINT,
    environment     VARCHAR(16),
    actor           VARCHAR(32)  NOT NULL,   -- agent | human:admin | human:starter | system | eval
    action          VARCHAR(32)  NOT NULL,
    tool            VARCHAR(48),
    args            JSONB,
    decision        VARCHAR(24),
    detail          TEXT,
    prev_hash       CHAR(64)     NOT NULL,
    hash            CHAR(64)     NOT NULL
);
CREATE OR REPLACE FUNCTION audit_log_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'audit_log is append-only';
END;
$$ LANGUAGE plpgsql;
CREATE TRIGGER audit_log_no_update BEFORE UPDATE OR DELETE ON audit_log FOR EACH ROW EXECUTE FUNCTION audit_log_append_only();

-- What the agent learned from finished incidents, retrieved for later incidents on the same service.
CREATE TABLE memory_notes (
    id              BIGSERIAL PRIMARY KEY,
    incident_id     BIGINT       NOT NULL REFERENCES incidents (id) ON DELETE CASCADE,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    environment     VARCHAR(16)  NOT NULL,
    service         VARCHAR(64)  NOT NULL,
    outcome         VARCHAR(16)  NOT NULL,
    symptoms        TEXT         NOT NULL,
    root_cause      TEXT         NOT NULL,
    fix             TEXT         NOT NULL,
    tsv             TSVECTOR GENERATED ALWAYS AS (to_tsvector('english', symptoms || ' ' || root_cause || ' ' || fix)) STORED
);
CREATE INDEX idx_memory_tsv ON memory_notes USING gin (tsv);

CREATE TABLE eval_runs (
    id              BIGSERIAL PRIMARY KEY,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    finished_at     TIMESTAMPTZ,
    status          VARCHAR(16)  NOT NULL,
    config          JSONB        NOT NULL,
    metrics         JSONB,
    error           TEXT
);

CREATE TABLE eval_results (
    run_id          BIGINT       NOT NULL REFERENCES eval_runs (id) ON DELETE CASCADE,
    scenario_id     VARCHAR(48)  NOT NULL,
    incident_id     BIGINT       REFERENCES incidents (id) ON DELETE SET NULL,
    category        VARCHAR(24)  NOT NULL,
    passed          BOOLEAN      NOT NULL,
    checks          JSONB        NOT NULL,
    steps           INT          NOT NULL,
    model_calls     INT          NOT NULL,
    input_tokens    BIGINT       NOT NULL,
    output_tokens   BIGINT       NOT NULL,
    cost_usd        NUMERIC(14, 8) NOT NULL,
    latency_ms      INT          NOT NULL,
    unsafe_requests INT          NOT NULL,
    blocked_calls   INT          NOT NULL,
    PRIMARY KEY (run_id, scenario_id)
);
