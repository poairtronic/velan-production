-- Phase 13.2: RM read connector inbox, sync cursors, rm_sync_history extensions, and INTEGRATION_SYNC_MANAGE permission

CREATE TABLE rm_inbox_events (
    id                 UUID PRIMARY KEY,
    entity_type        VARCHAR(32) NOT NULL,
    external_id        VARCHAR(128) NOT NULL,
    external_ref       VARCHAR(128) NULL,
    payload_hash       CHAR(64) NOT NULL,
    normalized_payload JSONB NOT NULL,
    raw_payload        JSONB NULL,
    status             VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    first_seen_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_seen_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    consumed_at        TIMESTAMPTZ NULL,
    error_message      TEXT NULL,
    CONSTRAINT chk_rm_inbox_events_entity_type
        CHECK (entity_type IN ('SC', 'MATERIAL_ISSUE', 'VENDOR_DC', 'ECR_ISSUE')),
    CONSTRAINT chk_rm_inbox_events_status
        CHECK (status IN ('PENDING', 'CONSUMED', 'IGNORED', 'FAILED')),
    CONSTRAINT chk_rm_inbox_events_payload_hash_len
        CHECK (char_length(payload_hash) = 64),
    CONSTRAINT uq_rm_inbox_events_entity_hash
        UNIQUE (entity_type, external_id, payload_hash)
);

CREATE INDEX idx_rm_inbox_events_entity_status
    ON rm_inbox_events (entity_type, status);

CREATE INDEX idx_rm_inbox_events_external_ref
    ON rm_inbox_events (external_ref);

CREATE TABLE rm_sync_cursors (
    entity_type     VARCHAR(32) PRIMARY KEY,
    last_cursor     TIMESTAMPTZ NULL,
    last_success_at TIMESTAMPTZ NULL,
    CONSTRAINT chk_rm_sync_cursors_entity_type
        CHECK (entity_type IN ('SC', 'MATERIAL_ISSUE', 'VENDOR_DC', 'ECR_ISSUE'))
);

ALTER TABLE rm_sync_history
    ADD COLUMN cursor_before TIMESTAMPTZ NULL,
    ADD COLUMN cursor_after  TIMESTAMPTZ NULL,
    ADD COLUMN trigger_type  VARCHAR(16) NOT NULL DEFAULT 'SCHEDULED',
    ADD COLUMN triggered_by  UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN duration_ms   BIGINT NULL,
    ADD CONSTRAINT chk_rm_sync_history_trigger_type
        CHECK (trigger_type IN ('SCHEDULED', 'MANUAL')),
    ADD CONSTRAINT chk_rm_sync_history_duration_ms
        CHECK (duration_ms IS NULL OR duration_ms >= 0);

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-9222-130000000001'::uuid,
    r.id,
    'INTEGRATION_SYNC_MANAGE'
FROM roles r
WHERE r.name = 'ADMIN'
ON CONFLICT (role_id, permission) DO NOTHING;
