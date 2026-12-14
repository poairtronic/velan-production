-- Phase 52.2: Per-piece-operation routing columns.

ALTER TABLE piece_operations
    ADD COLUMN IF NOT EXISTS route_type VARCHAR(16),
    ADD COLUMN IF NOT EXISTS routed_by  UUID REFERENCES users(id),
    ADD COLUMN IF NOT EXISTS routed_at  TIMESTAMPTZ;

ALTER TABLE piece_operations
    DROP CONSTRAINT IF EXISTS chk_piece_operations_route_type;

ALTER TABLE piece_operations
    ADD CONSTRAINT chk_piece_operations_route_type
        CHECK (route_type IS NULL OR route_type IN ('IN_HOUSE', 'VENDOR'));
