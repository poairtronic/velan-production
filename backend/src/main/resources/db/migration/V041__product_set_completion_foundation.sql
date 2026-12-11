-- Phase 36.3: Product / Set Completion Engine foundation

CREATE TABLE sc_set_definitions (
    id                     UUID PRIMARY KEY,
    sc_id                  UUID NOT NULL REFERENCES sc_headers(id) ON DELETE RESTRICT,
    set_code               VARCHAR(64) NOT NULL,
    set_name               VARCHAR(150) NOT NULL,
    ordered_set_qty        INT NOT NULL CHECK (ordered_set_qty > 0),
    completed_set_qty      INT NOT NULL DEFAULT 0 CHECK (completed_set_qty >= 0),
    is_independent_product BOOLEAN NOT NULL DEFAULT FALSE,
    version                BIGINT NOT NULL DEFAULT 0,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_sc_set_definitions_sc_code UNIQUE (sc_id, set_code),
    CONSTRAINT chk_sc_set_completed_lte_ordered CHECK (completed_set_qty <= ordered_set_qty)
);

CREATE INDEX idx_sc_set_definitions_sc_id ON sc_set_definitions (sc_id);

CREATE TABLE sc_set_components (
    id                UUID PRIMARY KEY,
    set_definition_id UUID NOT NULL REFERENCES sc_set_definitions(id) ON DELETE CASCADE,
    sc_product_id     UUID NOT NULL REFERENCES sc_products(id) ON DELETE RESTRICT,
    qty_per_set       INT NOT NULL CHECK (qty_per_set > 0),
    CONSTRAINT uq_sc_set_components_pair UNIQUE (set_definition_id, sc_product_id)
);

CREATE INDEX idx_sc_set_components_sc_product ON sc_set_components (sc_product_id);

CREATE TABLE sc_set_piece_allocations (
    id                UUID PRIMARY KEY,
    set_definition_id UUID NOT NULL REFERENCES sc_set_definitions(id) ON DELETE CASCADE,
    set_unit_no       INT NOT NULL CHECK (set_unit_no >= 1),
    piece_id          UUID NOT NULL REFERENCES pieces(id) ON DELETE RESTRICT,
    sc_product_id     UUID NOT NULL REFERENCES sc_products(id) ON DELETE RESTRICT,
    allocated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_sc_set_piece_allocations_piece UNIQUE (piece_id)
);

CREATE INDEX idx_sc_set_piece_allocations_set_unit
    ON sc_set_piece_allocations (set_definition_id, set_unit_no);
