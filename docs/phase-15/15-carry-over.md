# Phase 15 — Carry-Over Register

## Phase 15.3 (Completed)
- Built `ProcessTemplateRepository`, `JdbcProcessTemplateRepository`, `ProcessTemplateService`, `ProcessTemplateController`, and DTOs under `/api/v1/process-templates` with optimistic locking (`version`), active-operation & non-empty-checklist validation, computed `needsAttention` / `usageCount` / `stepCount`, `MasterDataAuditSupport`, and `ProcessTemplatesSecurityTests` / `ProcessTemplateServiceTests` / `ProcessTemplatesIntegrationTests`.

## Phase 15.4 (Completed)
- Built `TemplateApplyRepository`, `JdbcTemplateApplyRepository`, `TemplateApplyService`, `ProcessTemplateApplyController` (`/apply-preview`, `/apply`, `/apply-reports`, `/apply-reports/{reportId}`), `TemplateApplyServiceTests`, `ProcessTemplateApplySecurityTests`, and `TemplateApplyIntegrationTests`.
- Later phases (`16`–`24`) must respect: `sc_product_template_steps.source_template_id` & `source_template_step_id`, `DESIGN`/`RM` tracking nodes excluded from template-step matching, the locked-prefix rule (`maxStartedStepOrder`), and `template_apply_reports` for PM follow-up on `SKIPPED`/`FAILED` products.

## Phase 15.5 (Completed)
- Updated `OperationService.updateStatus` / `OperationResponse` to report `flaggedActiveTemplates` on deactivation (preserving Phase 12 behavior).
- Added `/reactivate`, `/clone`, `/startability`, and `/usage` endpoints on `ProcessTemplateController`.
- Exposed `TemplateSelectionService` and `ProductTemplateSnapshotService` in `com.velan.production.engineering.api` for Phases 16–24.

## Phase 15.6 (Hardening & Gate)
- Run review pass, volume check, failure drills, Flyway validation, and full `./mvnw -B verify` suite; write `15.6-phase-15-gate-report.md` and update `MASTER_PHASE_LIST.md`.

## Later Phases (16–25)
- **Phase 16:** Designer selects a template per `sc_product` (`FLOW_SELECT`); call `TemplateSelectionService.listSelectableTemplates()`, enforce `TemplateSelectionService.checkStartability(templateId)` before production start, call `ProductTemplateSnapshotService.getStepsToFreezeForProduct(templateId)` to populate `sc_product_template_steps` (`source_template_id`, `source_template_step_id`), and automatically add `DESIGN` and `RM` tracking nodes (`sc_product_node_statuses`). Template change on a product is allowed only before any operation has started.
- **Phases 19 & 21:** Generate `piece_operations` and attach `sc_product_dynamic_values` from the frozen step copies.
- **Phase 25:** Operator step start must respect the `FOR UPDATE OF sp` row lock on `sc_products` used by `TemplateApplyService` so an apply and a step start cannot interleave.
- **Apply report retention:** `template_apply_report_items` retains `sc_id`, `sc_number`, `sc_product_id`, `product_id`, and `product_name` after `purge_sc` (`V015`).
