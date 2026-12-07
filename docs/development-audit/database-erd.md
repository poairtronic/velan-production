# Database Structure & ER Diagram (V001–V029)

**Audit Date:** 2026-12-07  
**Migrations Audited:** `V001` through `V029` (`backend/src/main/resources/db/migration/`)  
**Total Tables in Migrations:** **58** tables (plus `trg_operator_values_immutable` trigger in `V007` and `purge_sc` function in `V015`).

> **Important Schema Distinction:**
> - **Active Tables (39 tables):** Read/written by implemented Spring JDBC repositories in Phases 7–21.
> - **Schema-Only / Planned Tables (19 tables):** Created upfront in `V005`–`V011` (`sc_archive_summary`, `sc_product_node_statuses` [read-only in 21.2], `operator_values`, `qc_inspections`, `measurement_values`, `qc_exceptions`, `pm_dispositions`, `piece_replacement_lineage`, `vendor_dc_trackers`, `user_notifications`, etc.) with **no active write repositories/services yet** (deferred to Phases 22–40).
> - **Neon Persistent `public` Schema Note:** Per `MASTER_PHASE_LIST.md` and Phase 20 gate report, `V018`–`V029` are verified on isolated Neon test schemas and CI PostgreSQL 18, while the persistent `public` schema was noted at `V017`.

---

## 1. Complete Database ER Diagram

```mermaid
erDiagram
    classDef active fill:#dcfce7,stroke:#16a34a,color:#14532d
    classDef partial fill:#fef9c3,stroke:#ca8a04,color:#713f12
    classDef planned fill:#f1f5f9,stroke:#64748b,color:#334155

    %% Shared & IAM
    departments { uuid id PK; text code UK; text name; bool is_active }
    sections { uuid id PK; uuid department_id FK; text code UK; text name }
    roles { uuid id PK; text name UK }
    role_permissions { uuid role_id FK; text permission_code PK }
    users { uuid id PK; uuid department_id FK; text employee_id UK; text login UK; text status }
    user_roles { uuid user_id FK; uuid role_id FK }
    user_permission_overrides { uuid user_id FK; text permission_code; text effect }
    user_sections { uuid user_id FK; uuid section_id FK }
    refresh_tokens { uuid id PK; uuid user_id FK; text token_hash UK; uuid replaced_by FK }
    files { uuid id PK; uuid sc_id FK; text storage_key UK; text category; bigint size_bytes }
    audit_logs { uuid id PK; uuid actor_id; text action; text entity_type; uuid entity_id }

    departments ||--o{ sections : has
    departments ||--o{ users : employs
    roles ||--o{ role_permissions : grants
    users ||--o{ user_roles : assigned
    roles ||--o{ user_roles : includes
    users ||--o{ user_permission_overrides : overrides
    users ||--o{ user_sections : scoped_to
    sections ||--o{ user_sections : scopes
    users ||--o{ refresh_tokens : owns

    %% Engineering Master Data
    units { uuid id PK; text code UK; text name }
    parameters { uuid id PK; text code UK; text kind; text data_type; uuid expected_option_id FK }
    parameter_options { uuid id PK; uuid parameter_id FK; text code; text label }
    checklists { uuid id PK; text code UK; text name }
    checklist_parameters { uuid checklist_id FK; uuid parameter_id FK; int position }
    operations { uuid id PK; uuid section_id FK; text code UK; text kind }
    operation_parameters { uuid operation_id FK; uuid parameter_id FK; int position }
    operation_checklists { uuid operation_id FK; uuid checklist_id FK; int position }
    machines { uuid id PK; uuid section_id FK; text code UK; text name }
    operation_machines { uuid operation_id FK; uuid machine_id FK }
    process_templates { uuid id PK; text code UK; text status; int version }
    process_template_steps { uuid id PK; uuid template_id FK; uuid operation_id FK; text node_type; int position }
    products { uuid id PK; text name UK; uuid default_process_template_id FK; bool is_extension }
    template_apply_reports { uuid id PK; uuid template_id FK; uuid applied_by FK }
    template_apply_report_items { uuid id PK; uuid report_id FK; uuid product_id FK; text outcome }

    parameters ||--o{ parameter_options : defines
    checklists ||--o{ checklist_parameters : contains
    parameters ||--o{ checklist_parameters : in
    operations ||--o{ operation_parameters : has
    operations ||--o{ operation_checklists : has
    operations ||--o{ operation_machines : uses
    machines ||--o{ operation_machines : assigned_to
    process_templates ||--o{ process_template_steps : has
    operations ||--o{ process_template_steps : referenced_by
    process_templates ||--o{ products : default_for
    process_templates ||--o{ template_apply_reports : tracks
    template_apply_reports ||--o{ template_apply_report_items : details

    %% Order & Intake
    purchase_orders { uuid id PK; text po_number UK; text source; text status; uuid created_by FK }
    sc_headers { uuid id PK; uuid po_id FK; text sc_number; text status; text rm_sc_id; uuid created_by FK }
    sc_products { uuid id PK; uuid sc_id FK; uuid product_id FK; int quantity; bool is_set; uuid paired_product_id }
    sc_revisions { uuid id PK; uuid sc_id FK; int revision_no; text status; uuid created_by FK }
    import_batches { uuid id PK; text scope; text status; uuid created_by FK; uuid committed_by FK }
    import_records { uuid id PK; uuid sc_id FK; uuid file_id FK; uuid import_batch_id FK; uuid imported_by FK }
    sc_product_template_steps { uuid id PK; uuid sc_id FK; uuid sc_product_id FK; uuid source_template_id FK; uuid operation_id FK; int step_order }
    sc_product_node_statuses { uuid id PK; uuid sc_id FK; uuid sc_product_id FK; uuid snapshot_step_id FK; text status }
    sc_product_step_parameters { uuid id PK; uuid sc_id FK; uuid sc_product_id FK; uuid snapshot_step_id FK; text kind; numeric expected_numeric }
    sc_product_dynamic_values { uuid id PK; uuid sc_id FK; uuid sc_product_id FK; uuid snapshot_step_id FK; uuid step_parameter_id FK; numeric min_value; numeric target_value; numeric max_value }
    drawing_documents { uuid id PK; uuid sc_id FK; uuid sc_product_id FK; uuid product_id FK; uuid file_id FK; text kind; int version_no; bool is_current }

    purchase_orders ||--o{ sc_headers : contains
    sc_headers ||--o{ sc_products : has_lines
    products ||--o{ sc_products : ordered_as
    sc_headers ||--o{ sc_revisions : tracks
    sc_headers ||--o{ import_records : logs
    import_batches ||--o{ import_records : groups
    sc_products ||--o{ sc_product_template_steps : snapshots
    sc_product_template_steps ||--o{ sc_product_node_statuses : tracks_node
    sc_product_template_steps ||--o{ sc_product_step_parameters : snapshots_params
    sc_product_step_parameters ||--o{ sc_product_dynamic_values : stores_tolerance
    sc_headers ||--o{ drawing_documents : attaches
    files ||--o{ drawing_documents : stores_blob

    %% Execution, Quality, Exceptions, Vendor (Partially Active / Planned)
    pieces { uuid id PK; uuid sc_id FK; uuid sc_product_id FK; text serial_number UK; int serial_no; text status }
    piece_operations { uuid id PK; uuid sc_id FK; uuid piece_id FK; uuid snapshot_step_id FK; uuid machine_id FK; uuid vendor_dc_id FK; text status; int attempt_no }
    piece_events { uuid id PK; uuid sc_id FK; uuid piece_id FK; uuid piece_operation_id FK; text event_type; uuid actor_id FK }
    operator_values { uuid id PK; uuid sc_id FK; uuid piece_id FK; uuid piece_operation_id FK; uuid step_parameter_id FK; numeric numeric_value }
    qc_inspections { uuid id PK; uuid sc_id FK; uuid piece_id FK; uuid piece_operation_id FK; uuid inspector_id FK; text decision }
    measurement_values { uuid id PK; uuid sc_id FK; uuid qc_inspection_id FK; uuid step_parameter_id FK; numeric numeric_value }
    qc_exceptions { uuid id PK; uuid sc_id FK; uuid piece_id FK; uuid piece_operation_id FK; text exception_type; text status }
    pm_dispositions { uuid id PK; uuid sc_id FK; uuid qc_exception_id FK; text disposition_type; uuid decided_by FK }
    piece_replacement_lineage { uuid id PK; uuid sc_id FK; uuid qc_exception_id FK; uuid original_piece_id FK; uuid replacement_piece_id FK }
    vendors { uuid id PK; text code UK; text name }
    vendor_dc_trackers { uuid id PK; uuid sc_id FK; uuid vendor_id FK; text dc_number; text status }
    sc_archive_summary { uuid id PK; uuid sc_id FK; uuid excel_file_id FK; uuid pdf_file_id FK }
    user_notifications { uuid id PK; uuid user_id FK; text type; bool is_read }

    sc_products ||--o{ pieces : generates
    pieces ||--o{ piece_operations : executes
    pieces ||--o{ piece_events : logs
    piece_operations ||--o{ operator_values : records
    piece_operations ||--o{ qc_inspections : inspected_by
    qc_inspections ||--o{ measurement_values : measures
    piece_operations ||--o{ qc_exceptions : raises
    qc_exceptions ||--o{ pm_dispositions : resolved_by
    qc_exceptions ||--o{ piece_replacement_lineage : replaces
    vendors ||--o{ vendor_dc_trackers : tracks
    vendor_dc_trackers ||--o{ piece_operations : links

    %% Integration
    rm_inbox_events { uuid id PK; text entity_type; text external_id; text status }
    rm_sync_cursors { text entity_type PK; text cursor_value }
    rm_sync_history { uuid id PK; text status; int records_read; int records_written }
    rm_sc_registry { uuid id PK; text rm_sc_id UK; uuid imported_sc_id FK; text status }
    rm_intake_attention { uuid id PK; uuid sc_id FK; text reason; text status }
    outbox_events { uuid id PK; text event_type; text status; int attempt_count }
```

---

## 2. Table Implementation Matrix (All 58 Tables)

| Migration | Table Name | Module | Status | Notes |
| :--- | :--- | :--- | :--- | :--- |
| `V001` | `files`, `audit_logs`, `shedlock`, `idempotency_keys` | `shared` | **ACTIVE** | Used by `FileService`, `AuditService`, ShedLock, `IdempotencyService` |
| `V002` | `departments`, `sections`, `roles`, `role_permissions`, `users`, `user_roles`, `user_permission_overrides`, `user_sections` | `iam` | **ACTIVE** | Full CRUD + RBAC + Caffeine cache on `departments`, `sections`, `roles` |
| `V003` | `parameters`, `parameter_options`, `checklists`, `checklist_parameters`, `operations`, `operation_parameters`, `operation_checklists` | `engineering` | **ACTIVE** | Full CRUD in Phase 12 |
| `V004` | `process_templates`, `products`, `process_template_steps` | `engineering` / `order` | **ACTIVE** | Full CRUD & apply engine in Phase 15–17 |
| `V005` | `purchase_orders`, `sc_headers`, `sc_products`, `sc_revisions`, `import_records` | `order` | **ACTIVE** | Manual/RM intake, Excel import, revisions (Phases 16–18) |
| `V005` | `sc_archive_summary` | `order` | **SCHEMA-ONLY (PLANNED)** | Deferred to Phase 36 / Phase 40 |
| `V006` | `sc_product_template_steps`, `sc_product_step_parameters`, `sc_product_dynamic_values`, `drawing_documents` | `order` / `engineering` | **ACTIVE** | Populated in Phases 16, 17, 20; read in Phase 21.2 |
| `V006` | `sc_product_node_statuses` | `order` | **PARTIAL** | `DESIGN` node written in Phase 17; read in Phase 21.2; execution nodes unused |
| `V007` | `machines`, `operation_machines` | `execution` / `engineering` | **ACTIVE** | Phase 12 master data |
| `V007` | `pieces`, `piece_operations`, `piece_events` | `order` / `execution` | **PARTIAL** | Written by Phase 19 `PieceGenerationService` & `SizeCardService.cancel`; execution updates pending Phase 25 |
| `V007` | `operator_values` | `execution` | **SCHEMA-ONLY (PLANNED)** | Immutability trigger exists; no write/read code until Phase 25 |
| `V008` | `qc_inspections`, `measurement_values` | `quality` | **SCHEMA-ONLY (PLANNED)** | Pending Phase 27 |
| `V009` | `qc_exceptions`, `pm_dispositions`, `piece_replacement_lineage` | `qcexception` | **SCHEMA-ONLY (PLANNED)** | Pending Phases 28–30 |
| `V010` | `vendors` | `vendor` | **ACTIVE** | Phase 12 master data |
| `V010` | `vendor_dc_trackers` | `vendor` | **SCHEMA-ONLY (PLANNED)** | Pending Phases 34–35 |
| `V011` | `user_notifications` | `notification` | **SCHEMA-ONLY (PLANNED)** | Pending Phase 37 |
| `V012` | `outbox_events`, `rm_sync_history` | `integration` | **ACTIVE** | ECR outbox (Phase 14), `STORAGE_DELETE` (Phase 20), RM sync (Phase 13) |
| `V018` | `refresh_tokens` | `iam` | **ACTIVE** | Refresh token rotation & cleanup job (Phase 9) |
| `V019` | `units` | `engineering` | **ACTIVE** | Phase 12 master data |
| `V021` | `rm_inbox_events`, `rm_sync_cursors` | `integration` | **ACTIVE** | Phase 13 RM connector |
| `V023` | `template_apply_reports`, `template_apply_report_items` | `engineering` | **ACTIVE** | Phase 15 apply engine |
| `V025` | `import_batches` | `order` | **ACTIVE** | Phase 17 dynamic values `.xlsx` import |
| `V026` | `rm_sc_registry`, `rm_intake_attention` | `order` | **ACTIVE** | Phase 18 RM intake & attention queue |
