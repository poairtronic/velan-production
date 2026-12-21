-- Grant MATERIAL_ISSUED_SET_MANUAL to QC and OPERATOR roles so PM / QC / Operator can mark RM Issued
INSERT INTO role_permissions (id, role_id, permission)
SELECT gen_random_uuid(), r.id, 'MATERIAL_ISSUED_SET_MANUAL'
FROM roles r
WHERE r.name IN ('QC', 'OPERATOR')
ON CONFLICT DO NOTHING;
