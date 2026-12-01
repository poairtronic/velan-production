# Phase 15 — Carry-Over Register

## Phase 15.3 (Completed)
- Built `ProcessTemplateRepository`, `JdbcProcessTemplateRepository`, `ProcessTemplateService`, `ProcessTemplateController`, and DTOs under `/api/v1/process-templates` with optimistic locking (`version`), active-operation & non-empty-checklist validation, computed `needsAttention` / `usageCount` / `stepCount`, `MasterDataAuditSupport`, and `ProcessTemplatesSecurityTests` / `ProcessTemplateServiceTests` / `ProcessTemplatesIntegrationTests`.

## Phase 15.4 (Completed)
- Built `TemplateApplyRepository`, `JdbcTemplateApplyRepository`, `TemplateApplyService`, `ProcessTemplateApplyController` (`/apply-preview`, `/apply`, `/apply-reports`, `/apply-reports/{reportId}`), `TemplateApplyServiceTests`, `ProcessTemplateApplySecurityTests`, and `TemplateApplyIntegrationTests`.
- Later phases (`16`–`24`) must respect: `sc_product_template_steps.source_template_id` & `source_template_step_id`, `DESIGN`/`RM` tracking nodes excluded from template-step matching, the locked-prefix rule (`maxStartedStepOrder`), and `template_apply_reports` for PM follow-up on `SKIPPED`/`FAILED` products.

## Phase 15.5 (Lifecycle, Inactive-Op Handling, Clone, Usage Views & Interfaces)
- Update Phase 12 `OperationService.deactivate` to report affected `ACTIVE` templates in its response.
- Expose `TemplateSelectionService` and `ProductTemplateSnapshotService` (or equivalent) for Phase 16+ consumption.

## Phase 15.6 (Hardening & Gate)
- Run DB-backed `MigrationTests`, `V023MigrationTests`, `EnumToDatabaseTests`, `PermissionCatalogTests`, volume check, failure drills, and full `./mvnw -B verify` with Neon test DB configured.

## Later Phases (16–24)
- **Phase 16:** Designer selects a template per `sc_product` (`FLOW_SELECT`), copies `process_template_steps` into `sc_product_template_steps` (setting `source_template_id` and `source_template_step_id`), and automatically adds `DESIGN` and `RM` tracking nodes (`sc_product_node_statuses`).
