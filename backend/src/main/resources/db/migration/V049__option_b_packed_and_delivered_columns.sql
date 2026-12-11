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
RETURNS TABLE(table_name TEXT, deleted_count BIGINT)
LANGUAGE plpgsql
AS $$
DECLARE
    v_count BIGINT;
BEGIN
    DELETE FROM sc_completion_summaries WHERE sc_id = p_sc_id;
    GET DIAGNOSTICS v_count = ROW_COUNT;
    table_name := 'sc_completion_summaries'; deleted_count := v_count; RETURN NEXT;

    DELETE FROM sc_delivery_items WHERE delivery_id IN (SELECT id FROM sc_delivery_records WHERE sc_id = p_sc_id);
    DELETE FROM sc_delivery_records WHERE sc_id = p_sc_id;
    DELETE FROM sc_dispatch_items WHERE dispatch_id IN (SELECT id FROM sc_dispatch_records WHERE sc_id = p_sc_id);
    DELETE FROM sc_dispatch_records WHERE sc_id = p_sc_id;
    DELETE FROM sc_packing_items WHERE packing_id IN (SELECT id FROM sc_packing_records WHERE sc_id = p_sc_id);
    DELETE FROM sc_packing_records WHERE sc_id = p_sc_id;
    DELETE FROM sc_final_qc_inspections WHERE sc_id = p_sc_id;
    DELETE FROM sc_set_piece_allocations WHERE set_component_id IN (SELECT c.id FROM sc_set_components c JOIN sc_set_definitions d ON d.id = c.set_definition_id WHERE d.sc_id = p_sc_id);
    DELETE FROM sc_set_components WHERE set_definition_id IN (SELECT id FROM sc_set_definitions WHERE sc_id = p_sc_id);
    DELETE FROM sc_set_definitions WHERE sc_id = p_sc_id;
    DELETE FROM rm_vendor_dc_attention_items WHERE sc_id = p_sc_id;
    DELETE FROM vendor_dc_inwards WHERE dc_id IN (SELECT id FROM vendor_dc_trackers WHERE sc_id = p_sc_id);
    DELETE FROM vendor_dc_trackers WHERE sc_id = p_sc_id;
    DELETE FROM piece_events WHERE sc_id = p_sc_id;
    DELETE FROM pieces WHERE sc_id = p_sc_id;
    DELETE FROM sc_products WHERE sc_id = p_sc_id;
    DELETE FROM sc_headers WHERE id = p_sc_id;
    GET DIAGNOSTICS v_count = ROW_COUNT;
    table_name := 'sc_headers'; deleted_count := v_count; RETURN NEXT;
END;
$$;
