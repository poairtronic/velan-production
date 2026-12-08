-- Phase 26.2: QC execution foundation (Q26-13 A, Q26-17 A, and partial DRAFT indexes for 25.7)
-- Written only; not applied to any database in 26.2.

-- 1. QC timestamps and actors on piece_operations (Q26-17 A)
ALTER TABLE piece_operations
    ADD COLUMN IF NOT EXISTS qc_started_at TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS qc_started_by UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS qc_decided_at TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS qc_decided_by UUID NULL REFERENCES users(id) ON DELETE RESTRICT;

CREATE INDEX IF NOT EXISTS idx_piece_operations_qc_started_by
    ON piece_operations (qc_started_by)
    WHERE qc_started_by IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_piece_operations_qc_decided_by
    ON piece_operations (qc_decided_by)
    WHERE qc_decided_by IS NOT NULL;

-- 2. Extend measurement_values to mirror operator_values (Q26-13 A)
ALTER TABLE measurement_values
    ADD COLUMN IF NOT EXISTS status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS updated_by UUID NULL REFERENCES users(id) ON DELETE RESTRICT,
    ADD COLUMN IF NOT EXISTS submitted_at TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS submitted_by UUID NULL REFERENCES users(id) ON DELETE RESTRICT;

ALTER TABLE measurement_values
    DROP CONSTRAINT IF EXISTS chk_meas_status,
    ADD CONSTRAINT chk_meas_status CHECK (status IN ('DRAFT', 'SUBMITTED'));

ALTER TABLE measurement_values
    ALTER COLUMN result DROP NOT NULL,
    ALTER COLUMN recorded_by DROP NOT NULL,
    ALTER COLUMN recorded_at DROP NOT NULL;

ALTER TABLE measurement_values
    DROP CONSTRAINT IF EXISTS chk_meas_one_value,
    DROP CONSTRAINT IF EXISTS chk_meas_value_count,
    ADD CONSTRAINT chk_meas_value_count CHECK (
        (CASE WHEN val_numeric IS NOT NULL THEN 1 ELSE 0 END
         + CASE WHEN val_bool IS NOT NULL THEN 1 ELSE 0 END
         + CASE WHEN val_text IS NOT NULL THEN 1 ELSE 0 END
         + CASE WHEN val_option_code IS NOT NULL THEN 1 ELSE 0 END
         + CASE WHEN val_file_id IS NOT NULL THEN 1 ELSE 0 END)
        <= 1
    ),
    DROP CONSTRAINT IF EXISTS chk_meas_submitted_complete,
    ADD CONSTRAINT chk_meas_submitted_complete CHECK (
        status <> 'SUBMITTED'
        OR (
            (CASE WHEN val_numeric IS NOT NULL THEN 1 ELSE 0 END
             + CASE WHEN val_bool IS NOT NULL THEN 1 ELSE 0 END
             + CASE WHEN val_text IS NOT NULL THEN 1 ELSE 0 END
             + CASE WHEN val_option_code IS NOT NULL THEN 1 ELSE 0 END
             + CASE WHEN val_file_id IS NOT NULL THEN 1 ELSE 0 END) = 1
            AND result IS NOT NULL
            AND submitted_by IS NOT NULL
            AND submitted_at IS NOT NULL
            AND (val_numeric IS NULL OR judged_target IS NOT NULL)
        )
    );

ALTER TABLE measurement_values
    DROP CONSTRAINT IF EXISTS uq_measurement_values_op_param,
    ADD CONSTRAINT uq_measurement_values_op_param UNIQUE (piece_operation_id, step_parameter_id);

CREATE INDEX IF NOT EXISTS idx_measurement_values_updated_by
    ON measurement_values (updated_by)
    WHERE updated_by IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_measurement_values_submitted_by
    ON measurement_values (submitted_by)
    WHERE submitted_by IS NOT NULL;

CREATE OR REPLACE FUNCTION trg_measurement_values_immutable()
RETURNS TRIGGER AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND OLD.status = 'SUBMITTED' THEN
        RAISE EXCEPTION 'SUBMITTED measurement_values rows are immutable and cannot be updated';
    END IF;
    IF TG_OP = 'DELETE' AND OLD.status = 'SUBMITTED' THEN
        IF COALESCE(current_setting('velan.purge_active', true), '') <> 'true' THEN
            RAISE EXCEPTION 'SUBMITTED measurement_values rows cannot be deleted outside purge';
        END IF;
    END IF;
    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS measurement_values_immutable_guard ON measurement_values;
CREATE TRIGGER measurement_values_immutable_guard
    BEFORE UPDATE OR DELETE ON measurement_values
    FOR EACH ROW
    EXECUTE FUNCTION trg_measurement_values_immutable();

-- 3. Extend qc_inspections for claim/start tracking and single active inspection per operation
ALTER TABLE qc_inspections
    ADD COLUMN IF NOT EXISTS started_at TIMESTAMPTZ NULL,
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE qc_inspections
    ALTER COLUMN inspected_at DROP NOT NULL,
    ALTER COLUMN inspected_at DROP DEFAULT;

CREATE UNIQUE INDEX IF NOT EXISTS uq_qc_inspections_active_op
    ON qc_inspections (piece_operation_id)
    WHERE decision IN ('SCHEDULED', 'CLAIMED_IN_PROGRESS');

-- 4. Partial DRAFT indexes for 3.9M-row scale (25.7 & Phase 26)
CREATE INDEX IF NOT EXISTS idx_operator_values_draft_op_id
    ON operator_values (piece_operation_id)
    WHERE status = 'DRAFT';

CREATE INDEX IF NOT EXISTS idx_measurement_values_draft_op_id
    ON measurement_values (piece_operation_id)
    WHERE status = 'DRAFT';
