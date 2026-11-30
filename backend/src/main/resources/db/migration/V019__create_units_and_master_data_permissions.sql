-- Phase 12.2: Units master table, initial 6 units seed, and master-data permissions in role_permissions

CREATE TABLE units (
    id         UUID PRIMARY KEY,
    code       VARCHAR(32) NOT NULL,
    name       VARCHAR(150) NOT NULL,
    active     BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_units_code UNIQUE (code)
);

INSERT INTO units (id, code, name, active) VALUES
    ('33333333-3333-4333-8333-333333333301', 'mm', 'Millimeter', TRUE),
    ('33333333-3333-4333-8333-333333333302', 'µm', 'Micrometer', TRUE),
    ('33333333-3333-4333-8333-333333333303', 'HRC', 'Rockwell C Hardness', TRUE),
    ('33333333-3333-4333-8333-333333333304', 'deg', 'Degree', TRUE),
    ('33333333-3333-4333-8333-333333333305', 'bar', 'Bar', TRUE),
    ('33333333-3333-4333-8333-333333333306', 'kg', 'Kilogram', TRUE)
ON CONFLICT (code) DO NOTHING;

INSERT INTO role_permissions (id, role_id, permission)
SELECT
    ('22222222-2222-4222-9222-' || lpad(to_hex(row_number() OVER (ORDER BY r.name, p.perm)), 12, '0'))::uuid,
    r.id,
    p.perm
FROM roles r
JOIN (VALUES
    ('ADMIN', 'MASTER_DATA_MANAGE'),
    ('ADMIN', 'MASTER_DATA_VIEW'),
    ('PM', 'MASTER_DATA_VIEW'),
    ('DESIGNER', 'MASTER_DATA_VIEW'),
    ('OPERATOR', 'MASTER_DATA_VIEW'),
    ('QC', 'MASTER_DATA_VIEW'),
    ('MANAGEMENT', 'MASTER_DATA_VIEW')
) AS p(role_name, perm) ON p.role_name = r.name
ON CONFLICT (role_id, permission) DO NOTHING;
