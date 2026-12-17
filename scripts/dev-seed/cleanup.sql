-- Cleanup script for dev-only seeded rows.
DELETE FROM vendor_dc_trackers WHERE dc_number LIKE 'SEED-%';
DELETE FROM sc_headers WHERE sc_number LIKE 'SEED-%';
DELETE FROM drawing_documents WHERE id = '00000000-0000-0000-0000-000000000302';
DELETE FROM process_templates WHERE name LIKE 'SEED-%';
DELETE FROM operations WHERE code LIKE 'SEED-%';
DELETE FROM user_roles WHERE user_id IN (SELECT id FROM users WHERE employee_id LIKE 'SEED-%');
DELETE FROM users WHERE employee_id LIKE 'SEED-%';
