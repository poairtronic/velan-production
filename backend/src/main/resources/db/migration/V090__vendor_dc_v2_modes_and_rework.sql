-- V2 / V3 / V4: Vendor DC QC modes (RM / PRODUCTION / BOTH), BOTH record-only audit fields, and rework cycles.
-- Additive only. Does NOT delete or rewrite legacy SINGLE/DUAL requests or add a DB column for VENDOR_DC_V2_ENABLED.

ALTER TABLE vendor_request_settings
    ADD COLUMN IF NOT EXISTS qc_mode VARCHAR(16) NULL;

UPDATE vendor_request_settings
SET qc_mode = CASE WHEN single_verification THEN 'RM' ELSE 'BOTH' END
WHERE qc_mode IS NULL;

ALTER TABLE vendor_request_settings
    DROP CONSTRAINT IF EXISTS chk_vrs_qc_mode,
    ADD CONSTRAINT chk_vrs_qc_mode
        CHECK (qc_mode IS NULL OR qc_mode IN ('RM', 'PRODUCTION', 'BOTH'));

ALTER TABLE vendor_marks
    DROP CONSTRAINT IF EXISTS chk_vm_verification_mode,
    ADD CONSTRAINT chk_vm_verification_mode
        CHECK (verification_mode IS NULL OR verification_mode IN ('SINGLE', 'DUAL', 'RM', 'PRODUCTION', 'BOTH'));

ALTER TABLE vendor_marks
    ADD COLUMN IF NOT EXISTS rm_record_passed_qty   INT NULL,
    ADD COLUMN IF NOT EXISTS rm_record_rejected_qty INT NULL,
    ADD COLUMN IF NOT EXISTS rm_record_remarks      TEXT NULL,
    ADD COLUMN IF NOT EXISTS rm_record_at           TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS rm_dc_line_closed      BOOLEAN NULL;

ALTER TABLE vendor_qc_verdicts
    DROP CONSTRAINT IF EXISTS chk_vqv_verification_mode,
    ADD CONSTRAINT chk_vqv_verification_mode
        CHECK (verification_mode IN ('SINGLE', 'DUAL', 'RM', 'PRODUCTION', 'BOTH'));

ALTER TABLE vendor_qc_verdicts
    DROP CONSTRAINT IF EXISTS chk_vqv_apply_status,
    ADD CONSTRAINT chk_vqv_apply_status
        CHECK (apply_status IN ('APPLIED', 'WAITING_RM', 'DUAL_MISMATCH', 'RESOLVED_ACCEPTED', 'CLEARED', 'RM_RECORD_ONLY'));

CREATE TABLE IF NOT EXISTS vendor_rework_cycles (
    id                   UUID PRIMARY KEY,
    vendor_mark_id       UUID NOT NULL REFERENCES vendor_marks(id) ON DELETE RESTRICT,
    request_id           UUID NOT NULL,
    parent_rework_id     UUID NULL REFERENCES vendor_rework_cycles(id) ON DELETE RESTRICT,
    cycle_no             INT NOT NULL CHECK (cycle_no > 0),
    rework_ref           UUID NOT NULL,
    origin               VARCHAR(16) NOT NULL CHECK (origin IN ('PRODUCTION', 'RM')),
    qc_mode              VARCHAR(16) NOT NULL CHECK (qc_mode IN ('RM', 'PRODUCTION', 'BOTH', 'SINGLE', 'DUAL')),
    quantity             INT NOT NULL CHECK (quantity > 0),
    remarks              TEXT NULL,
    rm_rework_item_id    VARCHAR(128) NULL,
    rework_dc_id         VARCHAR(128) NULL,
    rework_dc_number     VARCHAR(64) NULL,
    rework_vendor_id     VARCHAR(128) NULL,
    rework_vendor_name   VARCHAR(150) NULL,
    dispatched_at        TIMESTAMPTZ NULL,
    rm_returned_qty_seen INT NOT NULL DEFAULT 0,
    rm_qc_pending_qty    INT NOT NULL DEFAULT 0,
    rm_qc_passed_qty     INT NOT NULL DEFAULT 0,
    rm_qc_rejected_qty   INT NOT NULL DEFAULT 0,
    status               VARCHAR(32) NOT NULL CHECK (status IN (
        'PENDING_SEND',
        'SENT_TO_RM',
        'PENDING_ACK',
        'MARKED_OKAY',
        'REWORK_DC_RAISED',
        'PARTIALLY_RETURNED',
        'RETURNED',
        'QC_PENDING',
        'PASSED',
        'FAILED_REWORK',
        'CLOSED',
        'FAILED_SEND',
        'CONFLICT'
    )),
    send_error           TEXT NULL,
    created_by           UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_vrc_rework_ref UNIQUE (rework_ref)
);

CREATE INDEX IF NOT EXISTS idx_vrc_mark_id
    ON vendor_rework_cycles (vendor_mark_id, cycle_no);

CREATE INDEX IF NOT EXISTS idx_vrc_request_id
    ON vendor_rework_cycles (request_id);

CREATE INDEX IF NOT EXISTS idx_vrc_status
    ON vendor_rework_cycles (status);

CREATE TABLE IF NOT EXISTS vendor_rework_cycle_pieces (
    rework_cycle_id    UUID NOT NULL REFERENCES vendor_rework_cycles(id) ON DELETE CASCADE,
    piece_operation_id UUID NOT NULL REFERENCES piece_operations(id) ON DELETE RESTRICT,
    piece_id           UUID NOT NULL REFERENCES pieces(id) ON DELETE RESTRICT,
    verdict            VARCHAR(16) NULL CHECK (verdict IS NULL OR verdict IN ('PASS', 'FAIL')),
    remark             TEXT NULL,
    decided_by         UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    decided_at         TIMESTAMPTZ NULL,
    PRIMARY KEY (rework_cycle_id, piece_operation_id)
);

CREATE INDEX IF NOT EXISTS idx_vrcp_piece_op
    ON vendor_rework_cycle_pieces (piece_operation_id);
