-- Guarded cleanup script: deletes ONLY E2E- prefixed data in schema velan_dev.
BEGIN;

DO $$
BEGIN
    IF current_schema() <> 'velan_dev' THEN
        RAISE EXCEPTION 'ABORT: cleanup.sql may only run on schema velan_dev (current_schema = %)', current_schema();
    END IF;
END $$;

SELECT set_config('velan.purge_active', 'true', true);

-- 1. Identify E2E Size Cards and E2E Users
CREATE TEMP TABLE _e2e_sc_ids ON COMMIT DROP AS
SELECT id FROM sc_headers WHERE sc_number LIKE 'E2E-%';

CREATE TEMP TABLE _e2e_user_ids ON COMMIT DROP AS
SELECT id FROM users WHERE login LIKE 'e2e-%' OR employee_id LIKE 'E2E-%';

-- 2. Delete SC-owned execution, quality, exception, and completion rows
DELETE FROM sc_delivery_items WHERE delivery_id IN (SELECT id FROM sc_delivery_records WHERE sc_id IN (SELECT id FROM _e2e_sc_ids));
DELETE FROM sc_delivery_records WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM sc_dispatch_items WHERE dispatch_id IN (SELECT id FROM sc_dispatch_records WHERE sc_id IN (SELECT id FROM _e2e_sc_ids));
DELETE FROM sc_dispatch_records WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM sc_packing_items WHERE packing_id IN (SELECT id FROM sc_packing_records WHERE sc_id IN (SELECT id FROM _e2e_sc_ids));
DELETE FROM sc_packing_records WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM sc_final_qc_inspections WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM sc_set_piece_allocations WHERE sc_product_id IN (SELECT id FROM sc_products WHERE sc_id IN (SELECT id FROM _e2e_sc_ids));
DELETE FROM sc_set_components WHERE sc_product_id IN (SELECT id FROM sc_products WHERE sc_id IN (SELECT id FROM _e2e_sc_ids));
DELETE FROM sc_set_definitions WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);

DELETE FROM measurement_values WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM qc_inspections WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM pm_dispositions WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM piece_replacement_lineage WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM piece_events WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM operator_values WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM daily_priority_entries WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
UPDATE sc_product_template_steps SET scoped_piece_id = NULL, source_exception_id = NULL WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM qc_exceptions WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM piece_operations WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM vendor_dc_trackers WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM pieces WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM sc_product_dynamic_values WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM sc_product_step_parameters WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM sc_product_node_statuses WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM sc_product_template_steps WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);

UPDATE drawing_documents SET superseded_by_drawing_id = NULL WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM drawing_documents WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM import_records WHERE sc_id IN (SELECT id FROM _e2e_sc_ids)
   OR import_batch_id IN (SELECT id FROM import_batches WHERE file_name LIKE 'E2E-%' OR created_by IN (SELECT id FROM _e2e_user_ids) OR committed_by IN (SELECT id FROM _e2e_user_ids));
DELETE FROM import_batches WHERE file_name LIKE 'E2E-%' OR created_by IN (SELECT id FROM _e2e_user_ids) OR committed_by IN (SELECT id FROM _e2e_user_ids);

DELETE FROM sc_revisions WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM sc_completion_summaries WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM sc_product_material WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM sc_products WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM files WHERE sc_id IN (SELECT id FROM _e2e_sc_ids) OR uploaded_by IN (SELECT id FROM _e2e_user_ids);
DELETE FROM outbox_events WHERE sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM rm_intake_attention WHERE sc_id IN (SELECT id FROM _e2e_sc_ids) OR resolved_by IN (SELECT id FROM _e2e_user_ids);
UPDATE rm_sc_registry SET imported_sc_id = NULL WHERE imported_sc_id IN (SELECT id FROM _e2e_sc_ids);
DELETE FROM sc_headers WHERE id IN (SELECT id FROM _e2e_sc_ids);

-- 3. Purchase orders
DELETE FROM purchase_orders WHERE po_number LIKE 'E2E-%' OR created_by IN (SELECT id FROM _e2e_user_ids);

-- 4. Templates & apply reports
DELETE FROM template_apply_report_items WHERE report_id IN (
    SELECT id FROM template_apply_reports
    WHERE template_id IN (SELECT id FROM process_templates WHERE code LIKE 'E2E-%')
       OR applied_by IN (SELECT id FROM _e2e_user_ids)
);
DELETE FROM template_apply_reports
WHERE template_id IN (SELECT id FROM process_templates WHERE code LIKE 'E2E-%')
   OR applied_by IN (SELECT id FROM _e2e_user_ids);
DELETE FROM products WHERE name LIKE 'E2E-%' OR default_process_template_id IN (SELECT id FROM process_templates WHERE code LIKE 'E2E-%');
DELETE FROM process_template_steps WHERE template_id IN (SELECT id FROM process_templates WHERE code LIKE 'E2E-%');
DELETE FROM process_templates WHERE code LIKE 'E2E-%';

-- 5. Engineering & execution master data
DELETE FROM operation_machines WHERE operation_id IN (SELECT id FROM operations WHERE code LIKE 'E2E-%')
   OR machine_id IN (SELECT id FROM machines WHERE code LIKE 'E2E-%');
DELETE FROM operation_checklists WHERE operation_id IN (SELECT id FROM operations WHERE code LIKE 'E2E-%')
   OR checklist_id IN (SELECT id FROM checklists WHERE code LIKE 'E2E-%');
DELETE FROM operation_parameters WHERE operation_id IN (SELECT id FROM operations WHERE code LIKE 'E2E-%')
   OR parameter_id IN (SELECT id FROM parameters WHERE code LIKE 'E2E-%');
DELETE FROM operations WHERE code LIKE 'E2E-%';
DELETE FROM machines WHERE code LIKE 'E2E-%';
DELETE FROM vendors WHERE code LIKE 'E2E-%';
DELETE FROM checklist_parameters WHERE checklist_id IN (SELECT id FROM checklists WHERE code LIKE 'E2E-%')
   OR parameter_id IN (SELECT id FROM parameters WHERE code LIKE 'E2E-%');
DELETE FROM checklists WHERE code LIKE 'E2E-%';
UPDATE parameters SET expected_option_id = NULL WHERE code LIKE 'E2E-%';
DELETE FROM parameter_options WHERE parameter_id IN (SELECT id FROM parameters WHERE code LIKE 'E2E-%') OR code LIKE 'E2E-%';
DELETE FROM parameters WHERE code LIKE 'E2E-%';
DELETE FROM units WHERE code LIKE 'E2E-%';

-- 6. Notifications, reconciliation & IAM E2E users / sections / departments
UPDATE notification_policy_rules SET updated_by = NULL WHERE updated_by IN (SELECT id FROM _e2e_user_ids);
UPDATE email_event_settings SET updated_by = NULL WHERE updated_by IN (SELECT id FROM _e2e_user_ids);
DELETE FROM email_outbox WHERE recipient_user_id IN (SELECT id FROM _e2e_user_ids);
DELETE FROM notification_recipients WHERE user_id IN (SELECT id FROM _e2e_user_ids);
DELETE FROM user_notification_overrides WHERE user_id IN (SELECT id FROM _e2e_user_ids) OR updated_by IN (SELECT id FROM _e2e_user_ids);
DELETE FROM user_notifications WHERE user_id IN (SELECT id FROM _e2e_user_ids);
DELETE FROM reconciliation_acknowledgements WHERE acknowledged_by IN (SELECT id FROM _e2e_user_ids);
DELETE FROM reconciliation_items WHERE run_id IN (SELECT id FROM reconciliation_runs WHERE triggered_by IN (SELECT id FROM _e2e_user_ids));
DELETE FROM reconciliation_runs WHERE triggered_by IN (SELECT id FROM _e2e_user_ids);
DELETE FROM rm_sync_history WHERE triggered_by IN (SELECT id FROM _e2e_user_ids);
DELETE FROM refresh_tokens WHERE user_id IN (SELECT id FROM _e2e_user_ids) OR replaced_by IN (SELECT id FROM refresh_tokens WHERE user_id IN (SELECT id FROM _e2e_user_ids));
DELETE FROM user_sections WHERE user_id IN (SELECT id FROM _e2e_user_ids) OR section_id IN (SELECT id FROM sections WHERE code LIKE 'E2E-%');
DELETE FROM user_permission_overrides WHERE user_id IN (SELECT id FROM _e2e_user_ids) OR granted_by IN (SELECT id FROM _e2e_user_ids);
DELETE FROM user_roles WHERE user_id IN (SELECT id FROM _e2e_user_ids) OR assigned_by IN (SELECT id FROM _e2e_user_ids);
DELETE FROM users WHERE id IN (SELECT id FROM _e2e_user_ids);
DELETE FROM sections WHERE code LIKE 'E2E-%';
DELETE FROM departments WHERE code LIKE 'E2E-%';

COMMIT;
