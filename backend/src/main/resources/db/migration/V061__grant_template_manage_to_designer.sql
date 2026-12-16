-- D10: Grant TEMPLATE_MANAGE to DESIGNER role
INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-8222-000000000060'::uuid,
    r.id,
    'TEMPLATE_MANAGE'
FROM roles r
WHERE r.name = 'DESIGNER'
ON CONFLICT DO NOTHING;
