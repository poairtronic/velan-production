-- Phase 29.2: Foundation for executing EXTRA_PROCESS / RETURN dispositions
-- Written only; not applied to any database in 29.2.

ALTER TABLE qc_exceptions
    ADD COLUMN IF NOT EXISTS executed_at TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS executed_by UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS target_snapshot_step_id UUID NULL,
    ADD COLUMN IF NOT EXISTS extra_step_id UUID NULL;

CREATE INDEX IF NOT EXISTS idx_qc_exceptions_executed_by
    ON qc_exceptions (executed_by)
    WHERE executed_by IS NOT NULL;

ALTER TABLE sc_product_template_steps
    ADD COLUMN IF NOT EXISTS source_exception_id UUID NULL REFERENCES qc_exceptions(id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_sc_pts_source_exception_id
    ON sc_product_template_steps (source_exception_id)
    WHERE source_exception_id IS NOT NULL;
