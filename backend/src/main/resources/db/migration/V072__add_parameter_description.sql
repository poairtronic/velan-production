-- Phase S6: Add operator-visible description to parameters
ALTER TABLE parameters
    ADD COLUMN IF NOT EXISTS description TEXT NULL;
