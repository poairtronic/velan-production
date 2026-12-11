-- Phase 36.8: Dispatch Management Engine foundation

CREATE TABLE sc_dispatch_records (
    id               UUID PRIMARY KEY,
    sc_id            UUID NOT NULL REFERENCES sc_headers(id) ON DELETE RESTRICT,
    dispatch_number  VARCHAR(64) NOT NULL,
    status           VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT', 'CONFIRMED', 'CANCELLED')),
    transporter_name VARCHAR(150) NULL,
    vehicle_number   VARCHAR(64) NULL,
    delivery_address TEXT NULL,
    dispatch_date    TIMESTAMPTZ NULL,
    reference_doc    VARCHAR(128) NULL,
    created_by       UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    confirmed_by     UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    confirmed_at     TIMESTAMPTZ NULL,
    version          BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_sc_dispatch_records_number UNIQUE (sc_id, dispatch_number)
);

CREATE INDEX idx_sc_dispatch_records_sc_id ON sc_dispatch_records (sc_id, created_at DESC);

CREATE TABLE sc_dispatch_items (
    id                 UUID PRIMARY KEY,
    dispatch_id        UUID NOT NULL REFERENCES sc_dispatch_records(id) ON DELETE CASCADE,
    packing_item_id    UUID NOT NULL REFERENCES sc_packing_items(id) ON DELETE RESTRICT,
    set_definition_id  UUID NOT NULL REFERENCES sc_set_definitions(id) ON DELETE RESTRICT,
    dispatched_set_qty INT NOT NULL CHECK (dispatched_set_qty > 0),
    CONSTRAINT uq_sc_dispatch_items_pair UNIQUE (dispatch_id, packing_item_id)
);

CREATE INDEX idx_sc_dispatch_items_packing_item ON sc_dispatch_items (packing_item_id);
