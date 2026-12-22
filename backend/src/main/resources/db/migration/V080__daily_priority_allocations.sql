-- Phase S3: Split-quantity scheduling allocations
-- Allow multiple ACTIVE daily_priority_entries for the same line, user, and date (never merged),
-- and link each allocated piece_operation to its exact daily_priority_entry.

DROP INDEX IF EXISTS uq_dpe_active_date_operator_step;

ALTER TABLE piece_operations
    ADD COLUMN IF NOT EXISTS daily_priority_entry_id UUID NULL REFERENCES daily_priority_entries(id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_po_daily_priority_entry_id
    ON piece_operations (daily_priority_entry_id)
    WHERE daily_priority_entry_id IS NOT NULL;
