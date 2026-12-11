-- Phase 36.7: Packing Management Engine foundation

CREATE TABLE sc_packing_records (
    id             UUID PRIMARY KEY,
    sc_id          UUID NOT NULL REFERENCES sc_headers(id) ON DELETE RESTRICT,
    packing_number VARCHAR(64) NOT NULL,
    status         VARCHAR(16) NOT NULL CHECK (status IN ('DRAFT', 'CONFIRMED', 'CANCELLED')),
    created_by     UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    confirmed_by   UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    confirmed_at   TIMESTAMPTZ NULL,
    version        BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_sc_packing_records_number UNIQUE (sc_id, packing_number)
);

CREATE INDEX idx_sc_packing_records_sc_id ON sc_packing_records (sc_id, created_at DESC);

CREATE TABLE sc_packing_items (
    id                UUID PRIMARY KEY,
    packing_id        UUID NOT NULL REFERENCES sc_packing_records(id) ON DELETE CASCADE,
    set_definition_id UUID NOT NULL REFERENCES sc_set_definitions(id) ON DELETE RESTRICT,
    packed_set_qty    INT NOT NULL CHECK (packed_set_qty > 0),
    CONSTRAINT uq_sc_packing_items_pair UNIQUE (packing_id, set_definition_id)
);

CREATE INDEX idx_sc_packing_items_set_def ON sc_packing_items (set_definition_id);
