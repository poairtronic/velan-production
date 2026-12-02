-- Phase 17.3: Dynamic Interval Values Excel import foundation
-- (import_batches with SC/PO scope, import_records.import_batch_id, products.is_extension, sc_product_dynamic_values min<=target<=max)

CREATE TABLE import_batches (
    id                  UUID PRIMARY KEY,
    source              VARCHAR(16) NOT NULL CHECK (source IN ('RM', 'EXCEL')),
    scope_type          VARCHAR(8) NOT NULL CHECK (scope_type IN ('SC', 'PO')),
    scope_id            UUID NOT NULL,
    file_name           VARCHAR(255) NOT NULL,
    file_sha256         CHAR(64) NOT NULL,
    file_size_bytes     INT NOT NULL CHECK (file_size_bytes > 0),
    status              VARCHAR(16) NOT NULL CHECK (status IN ('PREVIEWED', 'COMMITTED')),
    total_rows          INT NOT NULL CHECK (total_rows >= 0),
    total_products      INT NOT NULL CHECK (total_products >= 0),
    succeeded_products  INT NOT NULL DEFAULT 0 CHECK (succeeded_products >= 0),
    failed_products     INT NOT NULL DEFAULT 0 CHECK (failed_products >= 0),
    parsed_payload_json JSONB NULL,
    summary_json        JSONB NOT NULL,
    row_results_json    JSONB NOT NULL,
    preview_expires_at  TIMESTAMPTZ NOT NULL,
    created_by          UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    committed_by        UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    committed_at        TIMESTAMPTZ NULL,
    CONSTRAINT chk_import_batches_preview_payload
        CHECK (status <> 'PREVIEWED' OR parsed_payload_json IS NOT NULL),
    CONSTRAINT chk_import_batches_committed_audit
        CHECK (
            (status = 'COMMITTED' AND committed_by IS NOT NULL AND committed_at IS NOT NULL)
            OR (status = 'PREVIEWED' AND committed_by IS NULL AND committed_at IS NULL)
        )
);

CREATE INDEX idx_import_batches_status_expires
    ON import_batches (preview_expires_at)
    WHERE status = 'PREVIEWED';

CREATE INDEX idx_import_batches_scope
    ON import_batches (scope_type, scope_id, created_at DESC);

CREATE INDEX idx_import_batches_created_by_created_at
    ON import_batches (created_by, created_at DESC);

CREATE INDEX idx_import_batches_created_at
    ON import_batches (created_at DESC);

ALTER TABLE import_records
    ADD COLUMN import_batch_id UUID NULL REFERENCES import_batches(id) ON DELETE RESTRICT;

CREATE INDEX idx_import_records_import_batch_id
    ON import_records (import_batch_id)
    WHERE import_batch_id IS NOT NULL;

ALTER TABLE products
    ADD COLUMN is_extension BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE sc_product_dynamic_values
    ADD CONSTRAINT chk_sc_pdv_min_target
        CHECK (min_value IS NULL OR min_value <= target_value),
    ADD CONSTRAINT chk_sc_pdv_target_max
        CHECK (max_value IS NULL OR target_value <= max_value);
