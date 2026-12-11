-- Phase 35.2: RM VENDOR_DC consumer foundation (V040)
-- Written only; not applied to any database in 35.2.

-- 1. Preflight checks: fail loudly if existing vendor_dc_trackers rows violate V040 key invariants
DO $$
DECLARE
    v_offenders TEXT;
BEGIN
    SELECT string_agg(id::text, ', ' ORDER BY id)
    INTO v_offenders
    FROM (
        SELECT id
        FROM vendor_dc_trackers
        WHERE source = 'RM'
          AND (rm_dc_id IS NULL OR btrim(rm_dc_id) = '')
        LIMIT 10
    ) rm_missing_id;
    IF v_offenders IS NOT NULL THEN
        RAISE EXCEPTION 'V040 preflight failed: RM vendor_dc_trackers row(s) missing rm_dc_id: %', v_offenders;
    END IF;

    SELECT string_agg(id::text, ', ' ORDER BY id)
    INTO v_offenders
    FROM (
        SELECT id
        FROM vendor_dc_trackers
        WHERE source = 'MANUAL'
          AND rm_dc_id IS NOT NULL
        LIMIT 10
    ) manual_with_rm_id;
    IF v_offenders IS NOT NULL THEN
        RAISE EXCEPTION 'V040 preflight failed: MANUAL vendor_dc_trackers row(s) have non-null rm_dc_id: %', v_offenders;
    END IF;
END $$;

-- 2. Extend vendor_dc_trackers with RM line tracking & metadata columns
ALTER TABLE vendor_dc_trackers
    ADD COLUMN IF NOT EXISTS rm_dc_line_key    VARCHAR(128) NULL,
    ADD COLUMN IF NOT EXISTS rm_received_qty   INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS rm_return_status  VARCHAR(24) NULL,
    ADD COLUMN IF NOT EXISTS rm_dispatched_qty INT NULL,
    ADD COLUMN IF NOT EXISTS batch_no          VARCHAR(64) NULL,
    ADD COLUMN IF NOT EXISTS rm_process_name   VARCHAR(150) NULL,
    ADD COLUMN IF NOT EXISTS rm_created_at     TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS rm_payload_hash   VARCHAR(64) NULL;

-- 3. Add RM column checks (keep chk_vendor_dc_qty_received_lte_sent from V039 unchanged)
ALTER TABLE vendor_dc_trackers
    ADD CONSTRAINT chk_vendor_dc_rm_received_qty_non_negative
        CHECK (rm_received_qty >= 0),
    ADD CONSTRAINT chk_vendor_dc_rm_return_status
        CHECK (rm_return_status IS NULL OR rm_return_status IN ('NOT_RECEIVED', 'PARTIAL', 'RECEIVED')),
    ADD CONSTRAINT chk_vendor_dc_rm_keys
        CHECK (
            (source = 'RM' AND rm_dc_id IS NOT NULL AND btrim(rm_dc_id) <> ''
                           AND rm_dc_line_key IS NOT NULL AND btrim(rm_dc_line_key) <> '')
            OR (source = 'MANUAL' AND rm_dc_id IS NULL AND rm_dc_line_key IS NULL)
        );

-- 4. Replace V039 single-row-per-DC index with per-line (+ sc_product_id for split set halves) index
DROP INDEX IF EXISTS uq_vendor_dc_source_rm_dc_id;

CREATE UNIQUE INDEX uq_vendor_dc_rm_line
    ON vendor_dc_trackers (rm_dc_id, rm_dc_line_key, sc_product_id)
    WHERE source = 'RM';

-- 5. Rescope V010 uq_vendor_dc_vendor_dc_number to MANUAL trackers only (RM multi-line DCs share dc_number)
ALTER TABLE vendor_dc_trackers
    DROP CONSTRAINT IF EXISTS uq_vendor_dc_vendor_dc_number;

CREATE UNIQUE INDEX uq_vendor_dc_vendor_dc_number
    ON vendor_dc_trackers (vendor_id, dc_number)
    WHERE source = 'MANUAL';

-- 6. Track one-time RM VENDOR_DC cutover timestamp on rm_sync_cursors (Q35-F)
ALTER TABLE rm_sync_cursors
    ADD COLUMN IF NOT EXISTS vendor_dc_cutover_at TIMESTAMPTZ NULL;
