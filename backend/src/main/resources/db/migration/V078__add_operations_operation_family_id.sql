-- Add optional Operation Family FK to operations and backfill existing rows to GENERAL
ALTER TABLE operations
    ADD COLUMN IF NOT EXISTS operation_family_id UUID NULL REFERENCES operation_families(id) ON DELETE SET NULL;

UPDATE operations
SET operation_family_id = (
    SELECT id FROM operation_families WHERE code = 'GENERAL' LIMIT 1
)
WHERE operation_family_id IS NULL;
