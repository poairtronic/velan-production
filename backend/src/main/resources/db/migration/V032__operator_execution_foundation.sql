-- Phase 25.2: Operator execution foundation (Q25-13 A, Q25-14 A, Q25-16 A)
-- Written only; not applied to any database in 25.2.

-- 1. Optional-text-parameter flag on parameter master (Q25-10 / Q25-14)
ALTER TABLE parameters
    ADD COLUMN IF NOT EXISTS is_optional BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE parameters
    DROP CONSTRAINT IF EXISTS chk_param_optional_text_only,
    ADD CONSTRAINT chk_param_optional_text_only
        CHECK (NOT is_optional OR data_type = 'TEXT');

-- 2. Frozen optional flag on step parameter snapshot
ALTER TABLE sc_product_step_parameters
    ADD COLUMN IF NOT EXISTS is_optional BOOLEAN NOT NULL DEFAULT FALSE;

-- 3. Operator submission timestamps on piece_operations (Q25-16 A)
ALTER TABLE piece_operations
    ADD COLUMN IF NOT EXISTS submitted_at TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS submitted_by UUID NULL REFERENCES users(id) ON DELETE RESTRICT;

CREATE INDEX IF NOT EXISTS idx_piece_operations_submitted_by
    ON piece_operations (submitted_by)
    WHERE submitted_by IS NOT NULL;

-- 4. Draft update audit columns on operator_values (optimistic locking uses piece_operations.version per Q25-13 A)
ALTER TABLE operator_values
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS updated_by UUID NULL REFERENCES users(id) ON DELETE RESTRICT;

CREATE INDEX IF NOT EXISTS idx_operator_values_updated_by
    ON operator_values (updated_by)
    WHERE updated_by IS NOT NULL;
