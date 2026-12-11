-- Phase 35.7 (Q35-J): Require sc_product_id and snapshot_step_id for RM vendor_dc_trackers rows

DO $$
DECLARE
    v_violation_count INT;
BEGIN
    SELECT COUNT(*)
    INTO v_violation_count
    FROM vendor_dc_trackers
    WHERE source = 'RM'
      AND (sc_product_id IS NULL OR snapshot_step_id IS NULL);

    IF v_violation_count > 0 THEN
        RAISE EXCEPTION 'V048 preflight failed: % RM vendor_dc_trackers row(s) have NULL sc_product_id or snapshot_step_id', v_violation_count;
    END IF;
END $$;

ALTER TABLE vendor_dc_trackers
    DROP CONSTRAINT IF EXISTS chk_vendor_dc_rm_keys,
    ADD CONSTRAINT chk_vendor_dc_rm_keys
        CHECK (
            (source = 'RM'
                AND rm_dc_id IS NOT NULL AND btrim(rm_dc_id) <> ''
                AND rm_dc_line_key IS NOT NULL AND btrim(rm_dc_line_key) <> ''
                AND sc_product_id IS NOT NULL
                AND snapshot_step_id IS NOT NULL)
            OR (source = 'MANUAL'
                AND rm_dc_id IS NULL
                AND rm_dc_line_key IS NULL)
        );
