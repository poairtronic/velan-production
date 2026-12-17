-- Overview S1/S4 Gate: add piece_operations.assigned_at (historical rows NULL)
ALTER TABLE piece_operations
    ADD COLUMN IF NOT EXISTS assigned_at TIMESTAMPTZ NULL;
