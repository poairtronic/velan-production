-- Phase 18.3: RM SC intake worker support
-- (disabled non-login SYSTEM user for created_by/resolved_by FKs,
--  rm_inbox_events retry_count/last_error_at + pending FIFO index,
--  rm_sync_cursors.last_poll_full_snapshot)

-- 1. Seed disabled, non-login SYSTEM user matching AuditService.SYSTEM_ACTOR_ID (00000000-0000-0000-0000-000000000000).
--    No role, no permissions, active = FALSE, unusable password hash.
INSERT INTO users (
    id,
    name,
    login,
    password_hash,
    employee_id,
    department_id,
    phone,
    email,
    active,
    created_at,
    updated_at,
    failed_login_count,
    locked_until,
    must_change_password,
    password_changed_at
)
SELECT
    '00000000-0000-0000-0000-000000000000'::uuid,
    'System',
    'system',
    '!DISABLED_SYSTEM_ACCOUNT_NO_LOGIN!',
    'SYSTEM-000',
    d.id,
    NULL,
    NULL,
    FALSE,
    NOW(),
    NOW(),
    0,
    NULL,
    FALSE,
    NULL
FROM departments d
WHERE d.code = 'SYSTEM'
ON CONFLICT (id) DO NOTHING;

-- 2. Track unexpected worker failure retries on rm_inbox_events and index PENDING FIFO scans.
ALTER TABLE rm_inbox_events
    ADD COLUMN retry_count   INT NOT NULL DEFAULT 0,
    ADD COLUMN last_error_at TIMESTAMPTZ NULL;

ALTER TABLE rm_inbox_events
    ADD CONSTRAINT chk_rm_inbox_events_retry_count_nonneg
        CHECK (retry_count >= 0);

CREATE INDEX idx_rm_inbox_events_pending_fifo
    ON rm_inbox_events (entity_type, first_seen_at ASC, id ASC)
    WHERE status = 'PENDING';

-- 3. Track whether the latest successful RM poll for an entity was a complete full snapshot.
ALTER TABLE rm_sync_cursors
    ADD COLUMN last_poll_full_snapshot BOOLEAN NOT NULL DEFAULT FALSE;
