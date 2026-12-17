-- Overview S4/S5: add process_templates.created_by (historical rows NULL)
ALTER TABLE process_templates
    ADD COLUMN IF NOT EXISTS created_by UUID NULL REFERENCES users(id);
