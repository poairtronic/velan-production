-- Phase 52.3: Waiting queue scheduling and turnaround columns on piece_operations.

ALTER TABLE piece_operations
    ADD COLUMN IF NOT EXISTS scheduled_at          TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS scheduled_by          UUID REFERENCES users(id),
    ADD COLUMN IF NOT EXISTS scheduled_machine_id  UUID,
    ADD COLUMN IF NOT EXISTS scheduled_operator_id UUID REFERENCES users(id);

CREATE INDEX IF NOT EXISTS idx_piece_operations_waiting_queue
    ON piece_operations (status, scheduled_at)
    WHERE scheduled_at IS NULL;

ALTER TABLE piece_operations
    DROP CONSTRAINT IF EXISTS piece_operations_status_check;

ALTER TABLE piece_operations
    ADD CONSTRAINT piece_operations_status_check CHECK (status IN (
        'PENDING', 'WAITING', 'READY', 'OPENED', 'QC_PENDING', 'QC_IN_PROGRESS',
        'PASSED', 'FAILED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'SUPERSEDED',
        'RESOLVED_BY_EXTRA', 'CANCELLED'
    ));

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-8222-000000000054'::uuid,
    r.id,
    'OPERATION_CONTROL_MANAGE'
FROM roles r
WHERE r.name = 'PM'
ON CONFLICT DO NOTHING;
