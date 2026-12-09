-- Phase 28.2: Extend qc_exceptions for PM disposition workflow (DECIDED / EXECUTED, attempt_no, version, one-open-per-piece)

ALTER TABLE qc_exceptions
    DROP CONSTRAINT IF EXISTS chk_qc_exceptions_status,
    DROP CONSTRAINT IF EXISTS qc_exceptions_status_check;

ALTER TABLE qc_exceptions
    ADD CONSTRAINT chk_qc_exceptions_status
        CHECK (status IN ('OPEN', 'DECIDED', 'EXECUTED', 'RESOLVED', 'CANCELLED'));

ALTER TABLE qc_exceptions
    ADD COLUMN IF NOT EXISTS attempt_no INT NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 1;

CREATE UNIQUE INDEX IF NOT EXISTS uq_qc_exceptions_open_piece
    ON qc_exceptions (piece_id)
    WHERE status IN ('OPEN', 'DECIDED');
