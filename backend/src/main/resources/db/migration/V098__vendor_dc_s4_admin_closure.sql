-- S4: Per-DC-line Admin Closure fields and actualReceivedQty tracking.
-- Additive only. No drops, no row updates.

ALTER TABLE vendor_request_dc_lines
    ADD COLUMN IF NOT EXISTS actual_received_qty      INT NULL,
    ADD COLUMN IF NOT EXISTS admin_closed             BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS admin_closed_qty         INT NULL,
    ADD COLUMN IF NOT EXISTS admin_closed_at          TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS admin_closed_by          VARCHAR(150) NULL,
    ADD COLUMN IF NOT EXISTS admin_close_reason       TEXT NULL,
    ADD COLUMN IF NOT EXISTS admin_closed_applied_qty INT NOT NULL DEFAULT 0;
