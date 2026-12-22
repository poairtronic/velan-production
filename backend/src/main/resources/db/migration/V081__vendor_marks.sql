-- Phase S4: Vendor marks & DC links
CREATE TABLE vendor_marks (
    id                  UUID PRIMARY KEY,
    sc_id               UUID NOT NULL REFERENCES sc_headers(id) ON DELETE RESTRICT,
    sc_product_id       UUID NOT NULL,
    snapshot_step_id    UUID NOT NULL,
    operation_id        UUID NOT NULL REFERENCES operations(id) ON DELETE RESTRICT,
    vendor_id           UUID NOT NULL REFERENCES vendors(id) ON DELETE RESTRICT,
    quantity            INT NOT NULL CHECK (quantity > 0),
    dc_linked_quantity  INT NOT NULL DEFAULT 0 CHECK (dc_linked_quantity >= 0),
    returned_quantity   INT NOT NULL DEFAULT 0 CHECK (returned_quantity >= 0),
    cancelled_quantity  INT NOT NULL DEFAULT 0 CHECK (cancelled_quantity >= 0),
    status              VARCHAR(32) NOT NULL DEFAULT 'WAITING_FOR_DC',
    created_by          UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    cancelled_by        UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    cancelled_at        TIMESTAMPTZ NULL,
    version             BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_vm_status CHECK (status IN ('WAITING_FOR_DC', 'AT_VENDOR', 'PARTIALLY_RETURNED', 'RETURNED', 'CANCELLED')),
    CONSTRAINT chk_vm_dc_cancel_le_qty CHECK (dc_linked_quantity + cancelled_quantity <= quantity),
    CONSTRAINT chk_vm_ret_le_dc CHECK (returned_quantity <= dc_linked_quantity)
);

CREATE INDEX idx_vm_sc_step_vendor ON vendor_marks (sc_product_id, snapshot_step_id, vendor_id);
CREATE INDEX idx_vm_status ON vendor_marks (status);

CREATE TABLE vendor_mark_dc_links (
    id                   UUID PRIMARY KEY,
    vendor_mark_id       UUID NOT NULL REFERENCES vendor_marks(id) ON DELETE CASCADE,
    vendor_dc_tracker_id UUID NOT NULL REFERENCES vendor_dc_trackers(id) ON DELETE CASCADE,
    quantity             INT NOT NULL CHECK (quantity > 0),
    created_at           TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_vmdl_mark_id ON vendor_mark_dc_links (vendor_mark_id);
CREATE INDEX idx_vmdl_dc_id ON vendor_mark_dc_links (vendor_dc_tracker_id);

ALTER TABLE piece_operations
    ADD COLUMN IF NOT EXISTS vendor_mark_id UUID NULL REFERENCES vendor_marks(id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_po_vendor_mark_id
    ON piece_operations (vendor_mark_id)
    WHERE vendor_mark_id IS NOT NULL;
