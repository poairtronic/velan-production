ALTER TABLE sc_products
  ADD COLUMN IF NOT EXISTS is_stock boolean NOT NULL DEFAULT false;
