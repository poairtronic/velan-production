-- Cleanup all records created by seed_100.sql
DELETE FROM piece_operations WHERE sc_id IN (SELECT id FROM sc_headers WHERE sc_number LIKE 'S2-SC-%');
DELETE FROM pieces WHERE sc_id IN (SELECT id FROM sc_headers WHERE sc_number LIKE 'S2-SC-%');
DELETE FROM sc_product_template_steps WHERE sc_id IN (SELECT id FROM sc_headers WHERE sc_number LIKE 'S2-SC-%');
DELETE FROM sc_products WHERE sc_id IN (SELECT id FROM sc_headers WHERE sc_number LIKE 'S2-SC-%');
DELETE FROM sc_headers WHERE sc_number LIKE 'S2-SC-%';
DELETE FROM purchase_orders WHERE po_number LIKE 'S2-PO-%';
DELETE FROM products WHERE name LIKE 'Seed Product %';
DELETE FROM vendors WHERE code LIKE 'S2-VND-%';
DELETE FROM process_templates WHERE code LIKE 'S2-PT-%';
DELETE FROM operations WHERE code LIKE 'S2-OP-%';
DELETE FROM user_sections WHERE user_id IN (SELECT id FROM users WHERE email LIKE 'seed.operator%@velan.local');
DELETE FROM user_roles WHERE user_id IN (SELECT id FROM users WHERE email LIKE 'seed.operator%@velan.local');
DELETE FROM users WHERE email LIKE 'seed.operator%@velan.local';
