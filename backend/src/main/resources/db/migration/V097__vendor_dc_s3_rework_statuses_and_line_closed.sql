-- S3: Widen vendor_rework_cycles.status CHECK to allow all 8 contract rework statuses
-- (adds RE_DISPATCHED and CLOSED_NO_REWORK) and add per-line rm_dc_line_closed on vendor_request_dc_lines.
-- Additive only. Does not modify any existing rows. NULL rm_dc_line_closed means not closed.

ALTER TABLE vendor_rework_cycles
    DROP CONSTRAINT IF EXISTS vendor_rework_cycles_status_check,
    DROP CONSTRAINT IF EXISTS chk_vrc_status,
    ADD CONSTRAINT chk_vrc_status CHECK (status IN (
        -- 8 contract statuses (VENDOR_DC_CONTRACT.md)
        'PENDING_ACK',
        'MARKED_OKAY',
        'RE_DISPATCHED',
        'CLOSED_NO_REWORK',
        'QC_PENDING',
        'PASSED',
        'FAILED_REWORK',
        'PARTIALLY_RETURNED',
        -- Existing internal/legacy statuses kept so no existing rows break
        'PENDING_SEND',
        'SENT_TO_RM',
        'REWORK_DC_RAISED',
        'RETURNED',
        'CLOSED',
        'FAILED_SEND',
        'CONFLICT'
    ));

ALTER TABLE vendor_request_dc_lines
    ADD COLUMN IF NOT EXISTS rm_dc_line_closed BOOLEAN NULL;
