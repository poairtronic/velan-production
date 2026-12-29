-- S2: Multi-DC-line tracking per vendor request, vendor change tracking, and pendingQty.
-- Additive only. No drops or destructive changes.

ALTER TABLE vendor_marks
    ADD COLUMN IF NOT EXISTS pending_qty            INT NULL,
    ADD COLUMN IF NOT EXISTS requested_rm_vendor_id VARCHAR(128) NULL,
    ADD COLUMN IF NOT EXISTS requested_vendor_name  VARCHAR(150) NULL,
    ADD COLUMN IF NOT EXISTS vendor_changed         BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS vendor_change_note     TEXT NULL;

CREATE TABLE IF NOT EXISTS vendor_request_dc_lines (
    id                      UUID PRIMARY KEY,
    vendor_mark_id          UUID NOT NULL REFERENCES vendor_marks(id) ON DELETE RESTRICT,
    request_id              UUID NOT NULL,
    dc_id                   VARCHAR(128) NOT NULL,
    dc_number               VARCHAR(64) NOT NULL,
    dc_item_id              VARCHAR(128) NOT NULL,
    vendor_id               VARCHAR(128) NULL,
    vendor_name             VARCHAR(150) NULL,
    vendor_changed_from     VARCHAR(150) NULL,
    quantity                INT NOT NULL CHECK (quantity > 0),
    dc_status               VARCHAR(32) NULL,
    rm_returned_qty_seen    INT NOT NULL DEFAULT 0,
    rm_qc_pending_qty       INT NOT NULL DEFAULT 0,
    rm_qc_passed_qty        INT NOT NULL DEFAULT 0,
    rm_qc_rejected_qty      INT NOT NULL DEFAULT 0,
    settled_prod_passed_qty INT NOT NULL DEFAULT 0,
    settled_prod_rejected_qty INT NOT NULL DEFAULT 0,
    settled_rm_passed_qty   INT NOT NULL DEFAULT 0,
    settled_rm_rejected_qty INT NOT NULL DEFAULT 0,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_vrdl_req_item UNIQUE (request_id, dc_item_id)
);

CREATE INDEX IF NOT EXISTS idx_vrdl_mark_id
    ON vendor_request_dc_lines (vendor_mark_id);

CREATE INDEX IF NOT EXISTS idx_vrdl_dc_item_id
    ON vendor_request_dc_lines (dc_item_id);

ALTER TABLE vendor_return_trips
    ADD COLUMN IF NOT EXISTS dc_item_id VARCHAR(128) NULL;

ALTER TABLE vendor_qc_verdicts
    ADD COLUMN IF NOT EXISTS dc_item_id VARCHAR(128) NULL;
