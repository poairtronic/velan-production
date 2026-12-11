-- Phase 36.5: SC-level Final QC Completion Integration

CREATE TABLE sc_final_qc_inspections (
    id           UUID PRIMARY KEY,
    sc_id        UUID NOT NULL REFERENCES sc_headers(id) ON DELETE RESTRICT,
    inspector_id UUID NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    decision     VARCHAR(16) NOT NULL CHECK (decision IN ('PASSED', 'FAILED')),
    notes        TEXT NULL,
    inspected_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_sc_final_qc_inspections_sc_id ON sc_final_qc_inspections (sc_id, inspected_at DESC);

CREATE UNIQUE INDEX uq_sc_final_qc_passed
    ON sc_final_qc_inspections (sc_id)
    WHERE decision = 'PASSED';
