-- Phase 36.9: Delivery Management Engine foundation

CREATE TABLE sc_delivery_records (
    id                 UUID PRIMARY KEY,
    sc_id              UUID NOT NULL REFERENCES sc_headers(id) ON DELETE RESTRICT,
    delivery_number    VARCHAR(64) NOT NULL,
    status             VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT', 'CONFIRMED', 'CANCELLED')),
    receiver_name      VARCHAR(150) NULL,
    received_at        TIMESTAMPTZ NULL,
    delivery_reference VARCHAR(128) NULL,
    remarks            TEXT NULL,
    created_by         UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    confirmed_by       UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    confirmed_at       TIMESTAMPTZ NULL,
    version            BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_sc_delivery_records_number UNIQUE (sc_id, delivery_number)
);

CREATE INDEX idx_sc_delivery_records_sc_id ON sc_delivery_records (sc_id, created_at DESC);

CREATE TABLE sc_delivery_items (
    id                UUID PRIMARY KEY,
    delivery_id       UUID NOT NULL REFERENCES sc_delivery_records(id) ON DELETE CASCADE,
    dispatch_item_id  UUID NOT NULL REFERENCES sc_dispatch_items(id) ON DELETE RESTRICT,
    set_definition_id UUID NOT NULL REFERENCES sc_set_definitions(id) ON DELETE RESTRICT,
    delivered_set_qty INT NOT NULL CHECK (delivered_set_qty > 0),
    CONSTRAINT uq_sc_delivery_items_pair UNIQUE (delivery_id, dispatch_item_id)
);

CREATE INDEX idx_sc_delivery_items_dispatch_item ON sc_delivery_items (dispatch_item_id);
