-- Phase 36.13 (Q36-7): Option B packed_at and delivered_at columns + delivered_at CHECK

DO $$
DECLARE
    v_violation_count INT;
BEGIN
    SELECT COUNT(*)
    INTO v_violation_count
    FROM sc_completion_summaries
    WHERE lifecycle_stage = 'DELIVERED';

    IF v_violation_count > 0 THEN
        RAISE EXCEPTION 'V049 preflight failed: % sc_completion_summaries row(s) already in DELIVERED without delivered_at', v_violation_count;
    END IF;
END $$;

ALTER TABLE sc_products
    ADD COLUMN IF NOT EXISTS packed_at TIMESTAMPTZ NULL;

ALTER TABLE sc_completion_summaries
    ADD COLUMN IF NOT EXISTS delivered_at TIMESTAMPTZ NULL;

ALTER TABLE sc_completion_summaries
    ADD CONSTRAINT chk_sc_completion_delivered_at
        CHECK ((lifecycle_stage = 'DELIVERED') = (delivered_at IS NOT NULL));

-- Phase 36.15 S4: Extend purge_sc for V041-V047 tables
DROP FUNCTION IF EXISTS purge_sc(UUID);
CREATE OR REPLACE FUNCTION purge_sc(p_sc_id UUID)
RETURNS VOID
LANGUAGE plpgsql
AS $$
BEGIN
    DELETE FROM sc_completion_summaries WHERE sc_id = p_sc_id;
    DELETE FROM product_set_items WHERE set_id IN (SELECT id FROM product_sets WHERE sc_id = p_sc_id);
    DELETE FROM product_sets WHERE sc_id = p_sc_id;
    DELETE FROM packing_records WHERE sc_id = p_sc_id;
    DELETE FROM dispatch_records WHERE sc_id = p_sc_id;
    DELETE FROM delivery_records WHERE sc_id = p_sc_id;
    DELETE FROM final_qc_records WHERE sc_id = p_sc_id;
    DELETE FROM rm_vendor_dc_attention_items WHERE sc_id = p_sc_id;
    DELETE FROM vendor_dc_inwards WHERE dc_id IN (SELECT id FROM vendor_dc_trackers WHERE sc_id = p_sc_id);
    DELETE FROM vendor_dc_trackers WHERE sc_id = p_sc_id;
    DELETE FROM piece_events WHERE sc_id = p_sc_id;
    DELETE FROM pieces WHERE sc_id = p_sc_id;
    DELETE FROM sc_products WHERE sc_id = p_sc_id;
    DELETE FROM sc_headers WHERE id = p_sc_id;
END;
$$;
