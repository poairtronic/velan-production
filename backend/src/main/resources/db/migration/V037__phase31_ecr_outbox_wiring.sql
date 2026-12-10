-- Phase 31.2: Foundation for ECR exception sending (outbox idempotency + qc_exceptions delivery tracking)
-- Written only; not applied to any database in 31.2.

-- 1. Guarantee at-most-once ECR outbox row per exception
CREATE UNIQUE INDEX uq_outbox_events_ecr_exception_raised
    ON outbox_events (aggregate_type, aggregate_id, event_type)
    WHERE event_type = 'ECR_EXCEPTION_RAISED';

-- 2. Drop legacy V009/V016 CHECK constraint on qc_exceptions.ecr_status and make column nullable
ALTER TABLE qc_exceptions
    DROP CONSTRAINT chk_qc_exceptions_ecr_status;

ALTER TABLE qc_exceptions
    ALTER COLUMN ecr_status DROP NOT NULL,
    ALTER COLUMN ecr_status DROP DEFAULT;

-- 3. Clear any legacy V009 ecr_status values (no outbox producer existed before Phase 31)
UPDATE qc_exceptions
SET ecr_status = NULL
WHERE ecr_status IS NOT NULL;

-- 4. Rename V009 ecr_reference -> ecr_report_number (keeping VARCHAR(128) NULL) and add new nullable ECR columns
ALTER TABLE qc_exceptions
    RENAME COLUMN ecr_reference TO ecr_report_number;

ALTER TABLE qc_exceptions
    ADD COLUMN ecr_outbox_event_id UUID NULL REFERENCES outbox_events(id) ON DELETE SET NULL,
    ADD COLUMN ecr_report_id VARCHAR(64) NULL,
    ADD COLUMN ecr_sent_at TIMESTAMPTZ NULL;

-- 5. Enforce Phase 31 ecr_status values and add indexes
ALTER TABLE qc_exceptions
    ADD CONSTRAINT chk_qc_exceptions_ecr_status
        CHECK (
            ecr_status IS NULL
            OR ecr_status IN (
                'PENDING',
                'SENT',
                'DEAD_LETTER',
                'AMBIGUOUS_TIMEOUT',
                'RESOLVED_MANUALLY'
            )
        );

CREATE INDEX idx_qc_exceptions_ecr_outbox_event_id
    ON qc_exceptions (ecr_outbox_event_id)
    WHERE ecr_outbox_event_id IS NOT NULL;

CREATE INDEX idx_qc_exceptions_ecr_status
    ON qc_exceptions (ecr_status)
    WHERE ecr_status IS NOT NULL;
