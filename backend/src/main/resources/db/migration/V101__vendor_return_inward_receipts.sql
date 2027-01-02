-- Additive migration: physical inward receipt metadata for Vendor Returns
-- Tracks challan number, received date, condition, remarks, carrier/gate reference, and per-piece condition overrides.

CREATE TABLE IF NOT EXISTS vendor_return_inward_receipts (
    id                    UUID PRIMARY KEY,
    vendor_dc_tracker_id  UUID NOT NULL REFERENCES vendor_dc_trackers(id) ON DELETE RESTRICT,
    vendor_challan_number VARCHAR(64) NOT NULL,
    received_date         DATE NOT NULL,
    receipt_condition     VARCHAR(20) NOT NULL,
    condition_remarks     TEXT NULL,
    carrier_gate_ref      VARCHAR(100) NULL,
    piece_count           INT NOT NULL CHECK (piece_count > 0),
    received_by           UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    received_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_vrir_condition CHECK (receipt_condition IN ('GOOD', 'DAMAGED', 'INCOMPLETE'))
);

CREATE INDEX IF NOT EXISTS idx_vrir_dc_received_at
    ON vendor_return_inward_receipts (vendor_dc_tracker_id, received_at DESC);

CREATE TABLE IF NOT EXISTS vendor_return_inward_receipt_items (
    receipt_id      UUID NOT NULL REFERENCES vendor_return_inward_receipts(id) ON DELETE CASCADE,
    piece_id        UUID NOT NULL REFERENCES pieces(id) ON DELETE RESTRICT,
    piece_condition VARCHAR(20) NOT NULL,
    piece_remarks   TEXT NULL,
    PRIMARY KEY (receipt_id, piece_id),
    CONSTRAINT chk_vriri_condition CHECK (piece_condition IN ('GOOD', 'DAMAGED', 'INCOMPLETE'))
);

CREATE INDEX IF NOT EXISTS idx_vriri_piece_id
    ON vendor_return_inward_receipt_items (piece_id);
