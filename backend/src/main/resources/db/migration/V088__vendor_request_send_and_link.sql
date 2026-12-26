-- D2: Send and Link — RM vendor mapping, vendor DC request tracking, and verification mode setting

ALTER TABLE vendors
    ADD COLUMN IF NOT EXISTS rm_vendor_id VARCHAR(128) NULL;

CREATE UNIQUE INDEX IF NOT EXISTS uq_vendors_rm_vendor_id
    ON vendors (rm_vendor_id)
    WHERE rm_vendor_id IS NOT NULL;

ALTER TABLE vendor_marks
    ADD COLUMN IF NOT EXISTS request_id        UUID NULL,
    ADD COLUMN IF NOT EXISTS rm_vendor_id      VARCHAR(128) NULL,
    ADD COLUMN IF NOT EXISTS verification_mode VARCHAR(16) NULL,
    ADD COLUMN IF NOT EXISTS send_status       VARCHAR(24) NULL,
    ADD COLUMN IF NOT EXISTS last_error        TEXT NULL,
    ADD COLUMN IF NOT EXISTS rm_dc_id          VARCHAR(128) NULL,
    ADD COLUMN IF NOT EXISTS dc_number         VARCHAR(64) NULL,
    ADD COLUMN IF NOT EXISTS dc_raised_at      TIMESTAMPTZ NULL;

ALTER TABLE vendor_marks
    DROP CONSTRAINT IF EXISTS chk_vm_verification_mode,
    ADD CONSTRAINT chk_vm_verification_mode
        CHECK (verification_mode IS NULL OR verification_mode IN ('SINGLE', 'DUAL'));

ALTER TABLE vendor_marks
    DROP CONSTRAINT IF EXISTS chk_vm_send_status,
    ADD CONSTRAINT chk_vm_send_status
        CHECK (send_status IS NULL OR send_status IN ('PENDING', 'SENT', 'RETRY_SCHEDULED', 'FAILED'));

CREATE UNIQUE INDEX IF NOT EXISTS uq_vendor_marks_request_id
    ON vendor_marks (request_id)
    WHERE request_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_vm_request_poll
    ON vendor_marks (status)
    WHERE request_id IS NOT NULL AND status IN ('WAITING_FOR_DC', 'AT_VENDOR');

CREATE TABLE IF NOT EXISTS vendor_request_settings (
    id                  INT PRIMARY KEY CHECK (id = 1),
    single_verification BOOLEAN NOT NULL DEFAULT TRUE,
    updated_by          UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO vendor_request_settings (id, single_verification)
VALUES (1, TRUE)
ON CONFLICT (id) DO NOTHING;
