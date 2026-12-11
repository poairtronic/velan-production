-- Phase 36.4: SC Completion & Lifecycle Engine foundation
-- Keeps sc_headers.status (DRAFT_INTAKE, ACTIVE, CANCELLED, ARCHIVED) untouched.

CREATE TABLE sc_completion_summaries (
    sc_id                   UUID PRIMARY KEY REFERENCES sc_headers(id) ON DELETE RESTRICT,
    lifecycle_stage         VARCHAR(32) NOT NULL DEFAULT 'BUILDING',
    total_sets              INT NOT NULL DEFAULT 0 CHECK (total_sets >= 0),
    completed_sets          INT NOT NULL DEFAULT 0 CHECK (completed_sets >= 0),
    pending_sets            INT NOT NULL DEFAULT 0 CHECK (pending_sets >= 0),
    production_completed_at TIMESTAMPTZ NULL,
    version                 BIGINT NOT NULL DEFAULT 0,
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_sc_completion_lifecycle_stage CHECK (
        lifecycle_stage IN (
            'BUILDING',
            'PRODUCTION_COMPLETE',
            'FINAL_QC_PASSED',
            'PACKING_CONFIRMED',
            'DISPATCH_PENDING',
            'DISPATCH_CONFIRMED',
            'DELIVERED'
        )
    ),
    CONSTRAINT chk_sc_completion_sets_consistent CHECK (completed_sets + pending_sets = total_sets)
);
