# Phase 15 — Owner Decisions (Po)

**Phase:** 15 (Process Templates)  
**Status:** All alignment questions (`Q1`–`Q12`) **DECIDED** on `2026-12-01`. Ready for Parts `15.2`–`15.6`.  
**Rule:** This file is the authoritative source for parts `15.2`–`15.6`.

---

## Decided

### Core Process Template Rules (Po, 2026-12-01)

- A process template is a standalone, reusable definition created inside the Production application (nothing is hard-coded), for example "APG Jet Press" with 10 operations run one after another. One template is used by many products across many Size Cards (APG on SC 100 and PAG on SC 200 can share it).
- The Designer selects a template for EACH product on EACH Size Card; there is no remembered product-name-to-template mapping, because the same product (for example APG) needs different processes by size range. A product without a template is accepted at intake but production start is blocked.
- Templates have no fixed or automatic steps. The same operation may appear more than once in a template. All steps are mandatory. Steps are strictly sequential (no parallel branches).
- A template with zero steps may exist as a draft but cannot be activated or used. Template names are unique (case-insensitive) with an optional description.
- Editing a template must not affect products already using it. When saving an edit, the user is asked whether to update the template for the existing products as well: No = only the template changes (existing products keep the flow they have); Yes = existing products are updated too. Yes applies to products on Size Cards still in progress, after a preview list is shown and confirmed. Steps a product has already completed or is currently on are never removed or reordered; if an edit would insert, remove or reorder anything before a product's progress (for example a new step between steps 2 and 3 when the product has finished steps 1-4), that product is skipped and listed in a result report for the PM to handle manually.
- Operations deactivated while used by an active template: allowed; the template is flagged and new Size Card starts on it are blocked until fixed; running Size Cards are unaffected.
- Admin and PM create and edit templates; only Admin deactivates a template; all roles can view. The Designer only selects the template per product.
- Earlier decisions still apply: operations are reusable and carry static parameters; Fusion Operations (Process Templates) is the reference but KPI type, description, order, task duration, lead time, waste, labels, waste codes and work-instruction fields are not required; operation kind is locked once used by a template step; machines belong to the operation's section; vendor-returned pieces may complete any pending operation; every new permission is registered in PermissionCatalog under a module in the same phase.
- Reaffirmed baseline rules: the same operation may repeat within a template; all steps are mandatory and sequential; template names are unique case-insensitively; a draft template may have zero steps; Admin and PM create and edit templates while only Admin deactivates (and reactivates) templates.

### Alignment Question Decisions (`Q1`–`Q12`, Po, 2026-12-01)

- **Q1 — Phase Boundary & Part Split (2026-12-01):**
  > Designer template selection (`FLOW_SELECT`) and the initial per-product copy stay in phase 16. The apply-to-existing-products preview and engine are built in phase 15. Part split: `15.2` foundation (migration, permissions, domain), `15.3` templates and steps API (including saving the full ordered step list in one call), `15.4` preview and apply engine, `15.5` lifecycle (activate, deactivate, reactivate), inactive-operation flagging, clone, usage views and interfaces for later phases, `15.6` hardening and gate.

- **Q2 — `DESIGN` and `RM` Tracking & Step-Order Mapping (2026-12-01):**
  > `DESIGN` and `RM` are NOT template steps. The template holds only `OPERATION` steps. When a product's step copy is created (phase 16), the system adds the `DESIGN` and `RM` tracking nodes to the product's copy automatically (using `sc_product_template_steps` and `sc_product_node_statuses`). The Admin never adds them in a template. `DESIGN` and `RM` nodes are ignored when deciding which steps are protected as "started" and when computing positions for apply-to-existing.
  - **Template Position → Product `step_order` Mapping:**
    - In `process_template_steps`, `position` is `1..M` (strictly `OPERATION` steps).
    - In `sc_product_template_steps` (created in Phase 16), automatic `DESIGN` and `RM` rows (`node_type IN ('DESIGN', 'RM')`, `operation_id IS NULL`, `source_template_step_id IS NULL`) occupy their own `step_order` slots alongside the copied `OPERATION` rows (`is_extra_process = FALSE`) and any later `is_extra_process = TRUE` rows.
    - When computing the protection boundary and applying template edits (`15.4`), `DESIGN`, `RM`, and `is_extra_process = TRUE` rows are excluded from template-step matching; template `position` `1..M` maps 1-to-1 to the ordered sequence of non-extra `OPERATION` rows (`node_type = 'OPERATION' AND is_extra_process = FALSE`) on that `sc_product_id`, while preserving contiguous `step_order` (`1..K`) across all rows in `sc_product_template_steps`.

- **Q3 — `QC` Steps & `D-06` (2026-12-01):**
  > Every template step references an operation (`node_type = 'OPERATION'`); QC inspection happens on every operation automatically; standalone `QC`-kind operations may be placed as normal steps; no standalone `QC` node without an operation.

- **Q4 — Definition of "Products Still in Progress" (2026-12-01):**
  > "Products still in progress" = products on Size Cards with status `DRAFT_INTAKE` or `ACTIVE` whose pieces are not all completed or scrapped; `CANCELLED` and `ARCHIVED` Size Cards are excluded.

- **Q5 — Definition of "Started" Steps & Protection Boundary (2026-12-01):**
  > A step is started and protected if any piece operation for that step is not `PENDING` (so a step that is `READY` next is protected), or any operator or measurement values exist for it. The protection boundary for a product is the furthest-started step across all its pieces (vendor-returned pieces may complete out of order, so use the maximum).

- **Q6 — Mid-Operation `DRAFT` `operator_values` (2026-12-01):**
  > A step that is `OPENED` or has `DRAFT` operator values is in progress and never removed, reordered or altered; edits strictly after the boundary still apply.

- **Q7 — Changing a Product's Template After Production Has Started (2026-12-01):**
  > A product's template cannot be changed once any operation on it has started; before that the Designer or PM may change it (phase 16 re-copies the steps).

- **Q8 — Deactivating & Reactivating a Template (2026-12-01):**
  > Deactivating a template (Admin only) blocks new selections and new Size Card starts on it; running Size Cards and products are unaffected; reactivation is Admin only.

- **Q9 — Concurrency on Template Edits (2026-12-01):**
  > Optimistic locking on templates through a `version` column; a stale version returns `409`.

- **Q10 — Clone Rules (2026-12-01):**
  > Clone creates a `DRAFT` with a new unique name (`code` generated if omitted), copies the steps in order, copies no products, and is allowed even if the source has inactive operations (it cannot be activated until fixed).

- **Q11 — Apply Result Report Format & Visibility (2026-12-01):**
  > Option B: the apply result is returned in the response AND saved in a dedicated report table so the PM can open it again later (per product: updated or skipped with reason, who applied, when); visible to `ADMIN` and `PM`; a summary row also goes to the audit log.

- **Q12 — Edit-Safety Design, Migration `V023`, Computed Needs-Attention & Permissions (2026-12-01):**
  > - **Edit-safety design:** per-product frozen copy in `sc_product_template_steps` (no template versions).
  > - **Migration `V023`:** `process_templates` gets `status` (`DRAFT`, `ACTIVE`, `INACTIVE`, backfilled from the existing `active` flag for any existing rows, with `active` kept in sync as `status = 'ACTIVE'`), a `version` column, case-insensitive unique indexes on `name` and `code`; `sc_product_template_steps` gets `source_template_step_id` (nullable); a template-apply report table; permission seeds.
  > - **Needs-attention state:** template has an inactive operation is **computed**, not stored.
  > - **Permissions under `AppModule.ENGINEERING_MASTER`:**
  >   - `TEMPLATE_VIEW`: all 6 roles (`ADMIN`, `PM`, `DESIGNER`, `OPERATOR`, `QC`, `MANAGEMENT`)
  >   - `TEMPLATE_MANAGE`: `ADMIN`, `PM`
  >   - `TEMPLATE_DEACTIVATE`: `ADMIN`

---

## Pending

*None — all Phase 15 alignment questions (`Q1`–`Q12`) have been decided by Po on `2026-12-01`.*
