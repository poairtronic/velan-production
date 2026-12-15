-- Phase 42.2: Reconciliation schema (runs, items, persistent acknowledgements) and permissions

CREATE TABLE reconciliation_runs (
    id            UUID PRIMARY KEY,
    trigger_type  VARCHAR(16) NOT NULL,
    status        VARCHAR(16) NOT NULL,
    started_at    TIMESTAMPTZ NOT NULL,
    completed_at  TIMESTAMPTZ NULL,
    total_items   INT NOT NULL DEFAULT 0,
    high_count    INT NOT NULL DEFAULT 0,
    medium_count  INT NOT NULL DEFAULT 0,
    low_count     INT NOT NULL DEFAULT 0,
    triggered_by  UUID NULL REFERENCES users(id) ON DELETE SET NULL,
    error_message TEXT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_reconciliation_runs_trigger_type CHECK (trigger_type IN ('SCHEDULED', 'MANUAL')),
    CONSTRAINT chk_reconciliation_runs_status CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED'))
);

CREATE INDEX idx_reconciliation_runs_started_at ON reconciliation_runs (started_at DESC);

CREATE TABLE reconciliation_items (
    id            UUID PRIMARY KEY,
    run_id        UUID NOT NULL REFERENCES reconciliation_runs(id) ON DELETE CASCADE,
    mismatch_type VARCHAR(48) NOT NULL,
    severity      VARCHAR(16) NOT NULL,
    fingerprint   CHAR(64) NOT NULL,
    value_hash    CHAR(64) NOT NULL,
    entity_ref    VARCHAR(128) NOT NULL,
    summary       TEXT NOT NULL,
    detail_json   JSONB NULL,
    is_new_high   BOOLEAN NOT NULL DEFAULT FALSE,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_reconciliation_items_severity CHECK (severity IN ('HIGH', 'MEDIUM', 'LOW'))
);

CREATE INDEX idx_reconciliation_items_run_id ON reconciliation_items (run_id);
CREATE INDEX idx_reconciliation_items_fingerprint ON reconciliation_items (fingerprint);
CREATE INDEX idx_reconciliation_items_severity ON reconciliation_items (run_id, severity);

-- Stored separately from reconciliation_runs so 30-day run cleanup never deletes acknowledgement state
CREATE TABLE reconciliation_acknowledgements (
    id              UUID PRIMARY KEY,
    fingerprint     CHAR(64) NOT NULL UNIQUE,
    value_hash      CHAR(64) NOT NULL,
    status          VARCHAR(16) NOT NULL,
    note            TEXT NOT NULL,
    acknowledged_by UUID NULL REFERENCES users(id) ON DELETE SET NULL,
    acknowledged_at TIMESTAMPTZ NOT NULL,
    reopened_at     TIMESTAMPTZ NULL,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_reconciliation_ack_status CHECK (status IN ('ACKNOWLEDGED', 'REOPENED'))
);

CREATE INDEX idx_reconciliation_ack_status ON reconciliation_acknowledgements (status);

-- Permissions: RECONCILIATION_VIEW and RECONCILIATION_MANAGE for ADMIN and PM only (Q42-4)
INSERT INTO role_permissions (id, role_id, permission)
SELECT
    CASE r.name
        WHEN 'ADMIN' THEN '22222222-2222-4222-8222-00000000005b'::uuid
        WHEN 'PM'    THEN '22222222-2222-4222-8222-00000000005c'::uuid
    END,
    r.id,
    'RECONCILIATION_VIEW'
FROM roles r
WHERE r.name IN ('ADMIN', 'PM')
ON CONFLICT DO NOTHING;

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    CASE r.name
        WHEN 'ADMIN' THEN '22222222-2222-4222-8222-00000000005d'::uuid
        WHEN 'PM'    THEN '22222222-2222-4222-8222-00000000005e'::uuid
    END,
    r.id,
    'RECONCILIATION_MANAGE'
FROM roles r
WHERE r.name IN ('ADMIN', 'PM')
ON CONFLICT DO NOTHING;
