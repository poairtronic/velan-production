-- Part I.1: Remove the extension product concept completely
ALTER TABLE products
    DROP COLUMN IF EXISTS is_extension;
