-- Dev-only idempotent seed script for Overview S1-S4 manual testing.
-- Every seeded row is tagged with 'SEED-' or fixed deterministic UUIDs (00000000-0000-0000-0000-0000000001xx).

-- 1. Seed Users (password: 'SeedDev@123' hashed with BCrypt $2a$10$)
INSERT INTO users (id, employee_id, login, name, email, department_id, password_hash, active, must_change_password)
VALUES
  ('00000000-0000-0000-0000-000000000101', 'SEED-PM1', 'SEED-PM1', 'Seed PM', 'seed-pm@velan.local', (SELECT id FROM departments LIMIT 1), '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', true, false),
  ('00000000-0000-0000-0000-000000000102', 'SEED-OP1', 'SEED-OP1', 'Seed Operator 1', 'seed-op1@velan.local', (SELECT id FROM departments LIMIT 1), '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', true, false),
  ('00000000-0000-0000-0000-000000000103', 'SEED-OP2', 'SEED-OP2', 'Seed Operator 2', 'seed-op2@velan.local', (SELECT id FROM departments LIMIT 1), '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', true, false),
  ('00000000-0000-0000-0000-000000000104', 'SEED-QC1', 'SEED-QC1', 'Seed QC', 'seed-qc@velan.local', (SELECT id FROM departments LIMIT 1), '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', true, false),
  ('00000000-0000-0000-0000-000000000105', 'SEED-DES1', 'SEED-DES1', 'Seed Designer', 'seed-des@velan.local', (SELECT id FROM departments LIMIT 1), '$2a$10$N9qo8uLOickgx2ZMRZoMyeIjZAgcfl7p92ldGxad68LJZdL17lhWy', true, false)
ON CONFLICT (id) DO NOTHING;

INSERT INTO user_roles (id, user_id, role_id)
SELECT gen_random_uuid(), u.id, r.id FROM users u JOIN roles r ON
  (u.employee_id = 'SEED-PM1' AND r.name = 'PM') OR
  (u.employee_id = 'SEED-OP1' AND r.name = 'OPERATOR') OR
  (u.employee_id = 'SEED-OP2' AND r.name = 'OPERATOR') OR
  (u.employee_id = 'SEED-QC1' AND r.name = 'QC') OR
  (u.employee_id = 'SEED-DES1' AND r.name = 'DESIGNER')
ON CONFLICT DO NOTHING;

-- 2. Operations (1 with target_days=2, 1 with target_days=NULL for DEFAULT basis)
INSERT INTO operations (id, code, name, section_id, kind, target_days, active)
VALUES
  ('00000000-0000-0000-0000-000000000201', 'SEED-MILL', 'SEED-Milling', (SELECT id FROM sections LIMIT 1), 'IN_HOUSE', 2, true),
  ('00000000-0000-0000-0000-000000000202', 'SEED-TURN', 'SEED-Turning', (SELECT id FROM sections LIMIT 1), 'IN_HOUSE', NULL, true)
ON CONFLICT (id) DO NOTHING;

-- 3. Process Template by Designer
INSERT INTO process_templates (id, code, name, created_by)
VALUES ('00000000-0000-0000-0000-000000000301', 'SEED-TPL-1', 'SEED-Template-1', '00000000-0000-0000-0000-000000000105')
ON CONFLICT (id) DO NOTHING;

-- 4. Vendor, Purchase Order & 6 SCs across stages
INSERT INTO vendors (id, code, name, active)
VALUES ('00000000-0000-0000-0000-000000000381', 'SEED-VND-1', 'Seed Vendor 1', true)
ON CONFLICT (id) DO NOTHING;

INSERT INTO purchase_orders (id, po_number, source, status, created_by, created_at, updated_at)
VALUES
  ('00000000-0000-0000-0000-000000000391', 'SEED-PO-1', 'MANUAL', 'ACTIVE', '00000000-0000-0000-0000-000000000101', NOW() - INTERVAL '5 days', NOW())
ON CONFLICT (id) DO NOTHING;

INSERT INTO sc_headers (id, sc_number, po_id, source, status, created_by, created_at, updated_at)
VALUES
  ('00000000-0000-0000-0000-000000000401', 'SEED-SC-001', '00000000-0000-0000-0000-000000000391', 'MANUAL', 'ACTIVE', '00000000-0000-0000-0000-000000000101', NOW() - INTERVAL '5 days', NOW()),
  ('00000000-0000-0000-0000-000000000402', 'SEED-SC-002', '00000000-0000-0000-0000-000000000391', 'MANUAL', 'ACTIVE', '00000000-0000-0000-0000-000000000101', NOW() - INTERVAL '4 days', NOW()),
  ('00000000-0000-0000-0000-000000000403', 'SEED-SC-003', '00000000-0000-0000-0000-000000000391', 'MANUAL', 'ACTIVE', '00000000-0000-0000-0000-000000000101', NOW() - INTERVAL '3 days', NOW()),
  ('00000000-0000-0000-0000-000000000404', 'SEED-SC-004', '00000000-0000-0000-0000-000000000391', 'MANUAL', 'ACTIVE', '00000000-0000-0000-0000-000000000101', NOW() - INTERVAL '2 days', NOW()),
  ('00000000-0000-0000-0000-000000000405', 'SEED-SC-005', '00000000-0000-0000-0000-000000000391', 'MANUAL', 'ACTIVE', '00000000-0000-0000-0000-000000000101', NOW() - INTERVAL '2 days', NOW()),
  ('00000000-0000-0000-0000-000000000406', 'SEED-SC-006', '00000000-0000-0000-0000-000000000391', 'MANUAL', 'ACTIVE', '00000000-0000-0000-0000-000000000101', NOW() - INTERVAL '10 days', NOW() - INTERVAL '3 days')
ON CONFLICT (id) DO NOTHING;

-- 5. Overdue Vendor DC (created 9 days ago > 7)
INSERT INTO vendor_dc_trackers (id, sc_id, vendor_id, dc_number, quantity_sent, status, created_at)
VALUES ('00000000-0000-0000-0000-000000000501', '00000000-0000-0000-0000-000000000401', '00000000-0000-0000-0000-000000000381', 'SEED-DC-001', 5, 'NOT_RECEIVED', NOW() - INTERVAL '9 days')
ON CONFLICT (id) DO NOTHING;
