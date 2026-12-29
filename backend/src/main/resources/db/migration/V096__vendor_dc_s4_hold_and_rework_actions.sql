-- S4: Hold Production QC failures until PM 4-option decision, send PASS/REWORK/CLOSE_NO_REWORK,
-- and track rework suggested vendor + vendor changes.
-- Additive only. No drops or destructive changes.

ALTER TABLE vendor_qc_verdicts
    ADD COLUMN IF NOT EXISTS rm_verdict_action  VARCHAR(24) NULL,
    ADD COLUMN IF NOT EXISTS rm_verdict_sent_at TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS pm_disposition     VARCHAR(32) NULL;

ALTER TABLE vendor_rework_cycles
    ADD COLUMN IF NOT EXISTS suggested_rm_vendor_id    VARCHAR(128) NULL,
    ADD COLUMN IF NOT EXISTS suggested_vendor_name     VARCHAR(150) NULL,
    ADD COLUMN IF NOT EXISTS rework_vendor_changed     BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS rework_vendor_change_note TEXT NULL;
