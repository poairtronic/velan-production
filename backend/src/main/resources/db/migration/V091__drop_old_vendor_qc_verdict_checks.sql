-- Drop legacy unnamed inline CHECK constraints from V089 that V090 did not remove.
-- Keeps the widened V090 named constraints (chk_vqv_verification_mode, chk_vqv_apply_status).

ALTER TABLE vendor_qc_verdicts
    DROP CONSTRAINT IF EXISTS vendor_qc_verdicts_verification_mode_check,
    DROP CONSTRAINT IF EXISTS vendor_qc_verdicts_apply_status_check;
