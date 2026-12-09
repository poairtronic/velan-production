-- Phase 30.2: Foundation for REJECT_AND_RESTART execution
-- Written only; not applied to any database in 30.2.

-- 1. Extend pieces.chk_pieces_status with REJECTED and AWAITING_REPLACEMENT_RELEASE
ALTER TABLE pieces
    DROP CONSTRAINT chk_pieces_status,
    ADD CONSTRAINT chk_pieces_status
        CHECK (status IN (
            'CREATED',
            'AWAITING_MATERIAL',
            'IN_PRODUCTION',
            'ON_HOLD_QC_FAILED',
            'IN_PRODUCTION_REWORK',
            'IN_PRODUCTION_EXTRA_PROCESS',
            'AWAITING_REPLACEMENT_RELEASE',
            'COMPLETED',
            'SCRAPPED',
            'REJECTED',
            'CANCELLED'
        ));

-- 2. Link qc_exceptions to the created replacement piece
ALTER TABLE qc_exceptions
    ADD COLUMN IF NOT EXISTS replacement_piece_id UUID NULL;

ALTER TABLE qc_exceptions
    ADD CONSTRAINT fk_qc_exceptions_replacement_piece
        FOREIGN KEY (replacement_piece_id, sc_id) REFERENCES pieces(id, sc_id) ON DELETE RESTRICT;

CREATE INDEX IF NOT EXISTS idx_qc_exceptions_replacement_piece_id
    ON qc_exceptions (replacement_piece_id)
    WHERE replacement_piece_id IS NOT NULL;

-- 3. Track lineage depth on piece_replacement_lineage for deterministic -R<n> suffixing
ALTER TABLE piece_replacement_lineage
    ADD COLUMN IF NOT EXISTS lineage_depth INT NOT NULL DEFAULT 1
        CHECK (lineage_depth >= 1);
