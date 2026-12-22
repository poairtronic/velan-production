-- Dev Seed: 50 operations, 15 process templates (10 ops each), 30 vendors, 10 operators,
-- 25 POs x 3 SCs = 75 SCs, 4 products/SC = 300 sc_products, 10 pieces/product = 3,000 waiting pieces.
-- All SCs marked ACTIVE, design_confirmed = TRUE, rm_issued = TRUE.
-- Prefix 'SEED-' on all codes/numbers for clean deletion via cleanup_100.sql.

DO $$
DECLARE
    v_admin_id UUID;
    v_dept_id UUID;
    v_section_ids UUID[];
    v_family_ids UUID[];
    v_unit_id UUID;
    v_prod_ids UUID[];
    v_op_role_id UUID;
    v_op_ids UUID[] := ARRAY[]::UUID[];
    v_pt_ids UUID[] := ARRAY[]::UUID[];
    v_po_id UUID;
    v_sc_id UUID;
    v_sp_id UUID;
    v_step_ids UUID[];
    v_piece_id UUID;
    v_user_id UUID;
    v_sec_id UUID;
    v_fam_id UUID;
    v_op_id UUID;
    v_pt_id UUID;
    v_prod_id UUID;
    v_sc_seq INT := 0;
    i INT; j INT; k INT; m INT;
BEGIN
    SELECT id, department_id INTO v_admin_id, v_dept_id FROM users WHERE active = TRUE ORDER BY created_at ASC LIMIT 1;
    SELECT ARRAY_AGG(id) INTO v_section_ids FROM sections WHERE active = TRUE;
    SELECT ARRAY_AGG(id) INTO v_family_ids FROM operation_families;
    SELECT id INTO v_unit_id FROM units LIMIT 1;
    SELECT id INTO v_op_role_id FROM roles WHERE name = 'OPERATOR' LIMIT 1;

    -- 1. 10 Sample Operators
    FOR i IN 1..10 LOOP
        v_user_id := gen_random_uuid();
        INSERT INTO users (id, login, employee_id, department_id, email, name, password_hash, active)
        VALUES (v_user_id, 'seed.operator' || i, 'SEED-EMP-' || LPAD(i::text, 2, '0'), v_dept_id, 'seed.operator' || i || '@velan.local', 'Seed Operator ' || i, '$2a$10$dummyhashforseedonly000000000000000000000000000000', TRUE)
        ON CONFLICT DO NOTHING;
        SELECT id INTO v_user_id FROM users WHERE email = 'seed.operator' || i || '@velan.local';
        IF v_op_role_id IS NOT NULL THEN
            INSERT INTO user_roles (id, user_id, role_id) VALUES (gen_random_uuid(), v_user_id, v_op_role_id) ON CONFLICT DO NOTHING;
        END IF;
        FOREACH v_sec_id IN ARRAY v_section_ids LOOP
            INSERT INTO user_sections (id, user_id, section_id) VALUES (gen_random_uuid(), v_user_id, v_sec_id) ON CONFLICT DO NOTHING;
        END LOOP;
    END LOOP;

    -- 2. 50 Operations
    FOR i IN 1..50 LOOP
        v_op_id := gen_random_uuid();
        v_sec_id := v_section_ids[1 + ((i - 1) % array_length(v_section_ids, 1))];
        v_fam_id := CASE WHEN v_family_ids IS NOT NULL AND array_length(v_family_ids, 1) > 0
                         THEN v_family_ids[1 + ((i - 1) % array_length(v_family_ids, 1))]
                         ELSE NULL END;
        INSERT INTO operations (id, code, name, kind, section_id, operation_family_id, active)
        VALUES (v_op_id, 'S2-OP-' || LPAD(i::text, 2, '0'), 'S2 Operation ' || i, 'IN_HOUSE', v_sec_id, v_fam_id, TRUE)
        ON CONFLICT DO NOTHING;
        v_op_ids := array_append(v_op_ids, v_op_id);
    END LOOP;

    -- 3. 15 Process Templates (10 operations each)
    FOR i IN 1..15 LOOP
        v_pt_id := gen_random_uuid();
        INSERT INTO process_templates (id, code, name, version, status, created_by)
        VALUES (v_pt_id, 'S2-PT-' || LPAD(i::text, 2, '0'), 'S2 Template ' || i, 1, 'ACTIVE', v_admin_id)
        ON CONFLICT DO NOTHING;
        v_pt_ids := array_append(v_pt_ids, v_pt_id);
    END LOOP;

    -- 4. 30 Vendors
    FOR i IN 1..30 LOOP
        INSERT INTO vendors (id, code, name, active)
        VALUES (gen_random_uuid(), 'S2-VND-' || LPAD(i::text, 2, '0'), 'S2 Vendor ' || i, TRUE)
        ON CONFLICT DO NOTHING;
    END LOOP;

    -- Ensure at least 6 products exist
    FOR i IN 1..6 LOOP
        INSERT INTO products (id, name, active)
        VALUES (gen_random_uuid(), 'Seed Product ' || i, TRUE)
        ON CONFLICT DO NOTHING;
    END LOOP;
    SELECT ARRAY_AGG(id) INTO v_prod_ids FROM products WHERE name LIKE 'Seed Product %';

    -- 5. 25 Purchase Orders, 3 SCs each = 75 SCs, 4 products/SC, 10 steps/product, 10 pieces/product
    FOR i IN 1..25 LOOP
        v_po_id := gen_random_uuid();
        INSERT INTO purchase_orders (id, po_number, source, status, created_by)
        VALUES (v_po_id, 'S2-PO-' || LPAD(i::text, 3, '0'), 'MANUAL', 'ACTIVE', v_admin_id)
        ON CONFLICT DO NOTHING;

        FOR j IN 1..3 LOOP
            v_sc_seq := v_sc_seq + 1;
            v_sc_id := gen_random_uuid();
            INSERT INTO sc_headers (id, po_id, sc_number, source, status, created_by)
            VALUES (v_sc_id, v_po_id, 'S2-SC-' || LPAD(v_sc_seq::text, 3, '0'), 'MANUAL', 'ACTIVE', v_admin_id);

            FOR k IN 1..4 LOOP
                v_sp_id := gen_random_uuid();
                v_prod_id := v_prod_ids[1 + ((k - 1) % array_length(v_prod_ids, 1))];
                INSERT INTO sc_products (id, sc_id, product_id, quantity, design_confirmed)
                VALUES (v_sp_id, v_sc_id, v_prod_id, 10, TRUE);

                v_step_ids := ARRAY[]::UUID[];
                FOR m IN 1..10 LOOP
                    v_op_id := v_op_ids[1 + (((i + j + k + m) - 1) % array_length(v_op_ids, 1))];
                    v_step_ids := array_append(v_step_ids, gen_random_uuid());
                    INSERT INTO sc_product_template_steps (id, sc_id, sc_product_id, step_order, node_type, operation_id)
                    VALUES (v_step_ids[m], v_sc_id, v_sp_id, m, 'OPERATION', v_op_id);
                END LOOP;

                FOR m IN 1..10 LOOP
                    v_piece_id := gen_random_uuid();
                    INSERT INTO pieces (id, sc_id, sc_product_id, serial_no, serial_number, status)
                    VALUES (v_piece_id, v_sc_id, v_sp_id, m, 'S2-SC-' || LPAD(v_sc_seq::text, 3, '0') || '-P' || k || '-' || LPAD(m::text, 2, '0'), 'IN_PRODUCTION');

                    INSERT INTO piece_operations (id, sc_id, piece_id, snapshot_step_id, status, waiting_room_entered_at)
                    VALUES (gen_random_uuid(), v_sc_id, v_piece_id, v_step_ids[1], 'WAITING', NOW());
                END LOOP;
            END LOOP;
        END LOOP;
    END LOOP;
END $$;
