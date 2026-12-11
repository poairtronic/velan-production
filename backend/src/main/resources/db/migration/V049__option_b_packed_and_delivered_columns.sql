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
