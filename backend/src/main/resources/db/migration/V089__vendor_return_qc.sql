-- D3: Vendor Return and QC (Production only; additive behind VENDOR_RETURN_QC_ENABLED)

ALTER TABLE vendor_marks
    ADD COLUMN IF NOT EXISTS rm_returned_qty_seen    INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS rm_qc_pending_qty       INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS rm_qc_passed_qty        INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS rm_qc_rejected_qty      INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS settled_prod_passed_qty INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS settled_prod_rejected_qty INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS settled_rm_passed_qty   INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS settled_rm_rejected_qty INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS return_anomaly          TEXT NULL,
    ADD COLUMN IF NOT EXISTS verdict_send_status     VARCHAR(24) NULL,
    ADD COLUMN IF NOT EXISTS verdict_send_error      TEXT NULL;

ALTER TABLE vendor_marks
    DROP CONSTRAINT IF EXISTS chk_vm_verdict_send_status,
    ADD CONSTRAINT chk_vm_verdict_send_status
        CHECK (verdict_send_status IS NULL OR verdict_send_status IN ('PENDING', 'SENT', 'RETRY_SCHEDULED', 'CONFLICT', 'FAILED'));

CREATE TABLE IF NOT EXISTS vendor_return_trips (
    id             UUID PRIMARY KEY,
    vendor_mark_id UUID NOT NULL REFERENCES vendor_marks(id) ON DELETE RESTRICT,
    request_id     UUID NOT NULL,
    trip_no        INT NOT NULL CHECK (trip_no > 0),
    prev_qty_seen  INT NOT NULL CHECK (prev_qty_seen >= 0),
    new_qty_seen   INT NOT NULL CHECK (new_qty_seen > prev_qty_seen),
    returned_qty   INT NOT NULL CHECK (returned_qty > 0),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_vrt_mark_trip UNIQUE (vendor_mark_id, trip_no),
    CONSTRAINT uq_vrt_mark_new_seen UNIQUE (vendor_mark_id, new_qty_seen)
);

CREATE INDEX IF NOT EXISTS idx_vrt_mark_id ON vendor_return_trips (vendor_mark_id);

CREATE TABLE IF NOT EXISTS vendor_return_trip_pieces (
    trip_id            UUID NOT NULL REFERENCES vendor_return_trips(id) ON DELETE CASCADE,
    piece_operation_id UUID NOT NULL REFERENCES piece_operations(id) ON DELETE RESTRICT,
    piece_id           UUID NOT NULL REFERENCES pieces(id) ON DELETE RESTRICT,
    PRIMARY KEY (trip_id, piece_operation_id),
    CONSTRAINT uq_vrtp_piece_op UNIQUE (piece_operation_id)
);

CREATE TABLE IF NOT EXISTS vendor_qc_verdicts (
    id                 UUID PRIMARY KEY,
    piece_operation_id UUID NOT NULL REFERENCES piece_operations(id) ON DELETE RESTRICT,
    piece_id           UUID NOT NULL REFERENCES pieces(id) ON DELETE RESTRICT,
    vendor_mark_id     UUID NOT NULL REFERENCES vendor_marks(id) ON DELETE RESTRICT,
    request_id         UUID NOT NULL,
    trip_id            UUID NULL REFERENCES vendor_return_trips(id) ON DELETE SET NULL,
    verification_mode  VARCHAR(16) NOT NULL CHECK (verification_mode IN ('SINGLE', 'DUAL')),
    verdict            VARCHAR(16) NOT NULL CHECK (verdict IN ('PASS', 'FAIL')),
    remark             TEXT NULL,
    rm_verdict_id      UUID NULL,
    apply_status       VARCHAR(24) NOT NULL CHECK (apply_status IN ('APPLIED', 'WAITING_RM', 'DUAL_MISMATCH', 'RESOLVED_ACCEPTED', 'CLEARED')),
    differs_from_rm    BOOLEAN NOT NULL DEFAULT FALSE,
    submitted_by       UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    submitted_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    applied_at         TIMESTAMPTZ NULL,
    resolved_by        UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    resolved_at        TIMESTAMPTZ NULL,
    resolution_reason  TEXT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_vqv_active_piece_op
    ON vendor_qc_verdicts (piece_operation_id)
    WHERE apply_status <> 'CLEARED';

CREATE INDEX IF NOT EXISTS idx_vqv_mark_status
    ON vendor_qc_verdicts (vendor_mark_id, apply_status);

CREATE TABLE IF NOT EXISTS vendor_qc_mismatches (
    id                  UUID PRIMARY KEY,
    vendor_mark_id      UUID NOT NULL REFERENCES vendor_marks(id) ON DELETE RESTRICT,
    request_id          UUID NOT NULL,
    prod_passed_delta   INT NOT NULL,
    prod_rejected_delta INT NOT NULL,
    rm_passed_delta     INT NOT NULL,
    rm_rejected_delta   INT NOT NULL,
    status              VARCHAR(16) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'RESOLVED')),
    resolution_action   VARCHAR(32) NULL CHECK (resolution_action IS NULL OR resolution_action IN ('ACCEPT_PRODUCTION', 'RE_INSPECT')),
    resolution_reason   TEXT NULL,
    resolved_by         UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    resolved_at         TIMESTAMPTZ NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_vqm_status_created
    ON vendor_qc_mismatches (status, created_at);
