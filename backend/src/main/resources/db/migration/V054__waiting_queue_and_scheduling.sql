-- Phase 52.3: Waiting queue scheduling and turnaround columns on piece_operations.

ALTER TABLE piece_operations
    ADD COLUMN IF NOT EXISTS scheduled_at          TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS scheduled_by          UUID REFERENCES users(id),
    ADD COLUMN IF NOT EXISTS scheduled_machine_id  UUID,
    ADD COLUMN IF NOT EXISTS scheduled_operator_id UUID REFERENCES users(id);

CREATE INDEX IF NOT EXISTS idx_piece_operations_waiting_queue
    ON piece_operations (status, scheduled_at)
    WHERE scheduled_at IS NULL;
