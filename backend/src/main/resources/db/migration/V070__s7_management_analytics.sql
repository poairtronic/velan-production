-- Overview S7: ANALYTICS_VIEW permission + sc_headers.packed_at
ALTER TABLE sc_headers
    ADD COLUMN IF NOT EXISTS packed_at TIMESTAMPTZ NULL;

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-8222-000000000070'::uuid,
    r.id,
    'ANALYTICS_VIEW'
FROM roles r
WHERE r.name = 'ADMIN'
ON CONFLICT (role_id, permission) DO NOTHING;

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    '22222222-2222-4222-8222-000000000071'::uuid,
    r.id,
    'ANALYTICS_VIEW'
FROM roles r
WHERE r.name = 'MANAGEMENT'
ON CONFLICT (role_id, permission) DO NOTHING;
