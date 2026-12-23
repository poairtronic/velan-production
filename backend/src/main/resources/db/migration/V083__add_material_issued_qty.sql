ALTER TABLE sc_products ADD COLUMN IF NOT EXISTS rm_issued_qty numeric(12,3);
ALTER TABLE sc_products ADD COLUMN IF NOT EXISTS rm_requested_qty numeric(12,3);
