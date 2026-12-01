# Phase 15 — Owner Decisions (Po)

**Phase:** 15 (Process Templates)  
**Status:** Alignment (`15.1`) — awaiting Po's answers on Pending items before `15.2`–`15.6` begin.  
**Rule:** This file is the authoritative source for parts `15.2`–`15.6`. After Po answers the open questions in `docs/phase-15/15.1-owner-questions.md`, each answer will be moved from **Pending** to **Decided** with the date and Po's exact wording.

---

## Decided

### Owner Decisions (Po, 2026-12-01)

- A process template is a standalone, reusable definition created inside the Production application (nothing is hard-coded), for example "APG Jet Press" with 10 operations run one after another. One template is used by many products across many Size Cards (APG on SC 100 and PAG on SC 200 can share it).
- The Designer selects a template for EACH product on EACH Size Card; there is no remembered product-name-to-template mapping, because the same product (for example APG) needs different processes by size range. A product without a template is accepted at intake but production start is blocked.
- Templates have no fixed or automatic steps. The same operation may appear more than once in a template. All steps are mandatory. Steps are strictly sequential (no parallel branches).
- A template with zero steps may exist as a draft but cannot be activated or used. Template names are unique (case-insensitive) with an optional description.
- Editing a template must not affect products already using it. When saving an edit, the user is asked whether to update the template for the existing products as well: No = only the template changes (existing products keep the flow they have); Yes = existing products are updated too. Yes applies to products on Size Cards still in progress, after a preview list is shown and confirmed. Steps a product has already completed or is currently on are never removed or reordered; if an edit would insert, remove or reorder anything before a product's progress (for example a new step between steps 2 and 3 when the product has finished steps 1-4), that product is skipped and listed in a result report for the PM to handle manually.
- Operations deactivated while used by an active template: allowed; the template is flagged and new Size Card starts on it are blocked until fixed; running Size Cards are unaffected.
- Admin and PM create and edit templates; only Admin deactivates a template; all roles can view. The Designer only selects the template per product.
- Earlier decisions still apply: operations are reusable and carry static parameters; Fusion Operations (Process Templates) is the reference but KPI type, description, order, task duration, lead time, waste, labels, waste codes and work-instruction fields are not required; operation kind is locked once used by a template step; machines belong to the operation's section; vendor-returned pieces may complete any pending operation; every new permission is registered in PermissionCatalog under a module in the same phase.

---

## Pending

The following decisions from `docs/phase-15/15.1-owner-questions.md` (and design choices in `docs/phase-15/15.1-alignment-report.md`) are awaiting Po's confirmation:

1. **Q1 — Phase 15 vs. Phase 16 Boundary & Final Part Split:**
   - Confirm whether Designer template selection (`FLOW_SELECT`) stays in Phase 16, and whether the **apply-to-existing-products** preview & engine is built in **Phase 15.5** *(Recommended)* or deferred to Phase 16/19.
   - Confirm the proposed part split (`15.2` Flyway `V023`/repos, `15.3` CRUD/steps/validation, `15.4` lifecycle/clone/flagging, `15.5` apply-to-existing engine, `15.6` security/E2E/gate).
2. **Q2 — `DESIGN` and `RM` Tracking Choice:**
   - Option A *(Recommended)*: System tracks `DESIGN` and `RM` status automatically per `sc_product` outside the template.
   - Option B: `DESIGN` and `RM` are master-data operations added as normal steps.
3. **Q3 — `QC` Steps & `D-06`:**
   - Option A *(Recommended)*: Every step references an `operation_id` (`node_type = 'OPERATION'`), with `D-06` blind QC automatic on every step and standalone `OperationKind.QC` operations optional.
   - Option B: Allow standalone `node_type = 'QC'` steps without `operation_id`.
4. **Q4 — Definition of "Products Still in Progress" (for "Yes, Update Existing Products"):**
   - Option A *(Recommended)*: `sc_headers.status IN ('DRAFT_INTAKE', 'ACTIVE')` where the product is not yet 100% completed (not all pieces `COMPLETED`/`SCRAPPED`).
   - Option B: `sc_headers.status = 'ACTIVE'` only.
5. **Q5 — Definition of "Started" Steps (Protected from Edit):**
   - Option A *(Recommended)*: Any step where `piece_operations.status <> 'PENDING'`, `operator_values` / `measurement_values` exist, or `sc_product_node_statuses` is not initial pending.
   - Option B: Only `OPENED` or later counts as started (`READY` steps may still be modified).
6. **Q6 — Mid-Operation `DRAFT` `operator_values`:**
   - Option A *(Recommended)*: Treat `OPENED` or `DRAFT` `operator_values` as in-progress (protected; edits strictly after that step still apply).
   - Option B: Skip the entire product if any `DRAFT` `operator_values` row exists.
7. **Q7 — Changing a Product's Template After Production Has Started:**
   - Option A *(Recommended)*: Blocked once any operation on the `sc_product` has started; allowed before production starts.
   - Option B: Allowed with PM override + mandatory reason if no step has started.
8. **Q8 — Effect of Deactivating a Template (`INACTIVE`):**
   - Option A *(Recommended)*: Blocks new Size Card selections and starts; running Size Cards are unaffected.
   - Option B: Blocks running Size Cards on remaining steps.
9. **Q9 — Concurrency on Template Edit:**
   - Option A *(Recommended)*: Optimistic locking via `process_templates.version` returning `409 Conflict` on stale edits.
   - Option B: Last-write-wins.
10. **Q10 — Clone Rules:**
    - Option A *(Recommended)*: Clones into `DRAFT` with a new unique `name` and `code`, allowing clones of templates that have inactive operations.
    - Option B: Reject cloning if the source has inactive operations.
11. **Q11 — Result Report Format & Visibility:**
    - Option A *(Recommended)*: Synchronous JSON result report from `POST /api/v1/process-templates/{id}/apply` (`templateId`, `templateName`, `updatedCount`, `skippedCount`, `updatedProducts[]`, `skippedProducts[{ scNumber, productName, maxStartedStepOrder, reason }]`) + summary in `audit_logs`, visible to `ADMIN` and `PM`.
    - Option B: Also persist a dedicated `template_apply_reports` table.
12. **Q12 — `process_templates` Status, Migration Plan (`V023`) & Edit-Safety Design:**
    - Confirm **Option B (Per-Product Frozen Snapshot in `sc_product_template_steps`)** as the edit-safety design.
    - Confirm **`V023` migration plan**: add `status` (`DRAFT | ACTIVE | INACTIVE`), `version`, `uq_process_templates_name_lower`, `uq_process_templates_code_lower` on `process_templates`; add `source_template_step_id` on `sc_product_template_steps`; seed `role_permissions`.
    - Confirm **Permission codes & role grants** under `AppModule.ENGINEERING_MASTER`: `TEMPLATE_VIEW` (all 6 roles), `TEMPLATE_MANAGE` (`ADMIN`, `PM`), `TEMPLATE_DEACTIVATE` (`ADMIN`).
