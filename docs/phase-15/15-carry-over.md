# Phase 15 — Carry-Over Register

## Phase 15.3 (Templates & Steps API)
- Build `ProcessTemplateRepository` / `JdbcProcessTemplateRepository`, `ProcessTemplateService`, and `ProcessTemplateController` (`/api/v1/process-templates`).
- Enforce `TEMPLATE_VIEW` (list/detail), `TEMPLATE_MANAGE` (create, edit metadata, replace/add/remove/reorder steps, activate), and `TEMPLATE_DEACTIVATE` (deactivate/reactivate — `15.5` or `15.3` per scope).
- Enforce optimistic locking via `version` (`409 Conflict`), active-operation & non-empty-checklist validation on steps, computed `needsAttention` (`hasInactiveOperations`), `usageCount`, `stepCount`, and `MasterDataAuditSupport` (`PROCESS_TEMPLATE`).

## Phase 15.4 (Preview & Apply Engine)
- Build `TemplateApplyService` using `sc_product_template_steps` (`source_template_step_id`), `template_apply_reports`, and `template_apply_report_items`.
- Exclude `DESIGN`, `RM`, and `is_extra_process = TRUE` rows when mapping `process_template_steps.position` (`1..M`) and computing `maxStartedStepOrder`.

## Phase 15.5 (Lifecycle, Inactive-Op Handling, Clone, Usage Views & Interfaces)
- Update Phase 12 `OperationService.deactivate` to report affected `ACTIVE` templates in its response.
- Expose `TemplateSelectionService` and `ProductTemplateSnapshotService` (or equivalent) for Phase 16+ consumption.

## Phase 15.6 (Hardening & Gate)
- Run DB-backed `MigrationTests`, `V023MigrationTests`, `EnumToDatabaseTests`, `PermissionCatalogTests`, volume check, failure drills, and full `./mvnw -B verify` with Neon test DB configured.

## Later Phases (16–24)
- **Phase 16:** Designer selects a template per `sc_product` (`FLOW_SELECT`), copies `process_template_steps` into `sc_product_template_steps` (setting `source_template_id` and `source_template_step_id`), and automatically adds `DESIGN` and `RM` tracking nodes (`sc_product_node_statuses`).
