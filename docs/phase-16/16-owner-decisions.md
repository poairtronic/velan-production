# Phase 16 — Owner Decisions (Po)

**Phase:** 16 (Size Card Intake Manual & Template Selection)  
**Date:** 2026-12-01  
**Status:** All alignment questions (`Q1`–`Q6`, `1d`–`1f`, and additional questions) **ACCEPTED BY PO** on `2026-12-01`. Ready for Parts `16.2`–`16.6`.  
**Rule:** This file is the authoritative source for parts `16.2`–`16.6`.

---

## Accepted by Po (`2026-12-01`)

- **Q1 — Role Permissions on Size Cards & Templates:**
  > Admin, PM and Designer create Size Cards; Admin and PM edit; the Designer only selects templates; everyone else views.

- **Q2 — Required & Optional Intake Fields:**
  > Required: PO number, SC number, and per product the name and final quantity. Optional fields only if columns exist.

- **Q3 — Product Name Matching & Creation:**
  > Product name is free text, matched to an existing product ignoring case and spaces; a brand-new name asks for confirmation ("create new product?").

- **Q4 — Edit Rules Before & After Production Starts:**
  > After a product's first operation starts nothing structural changes (no quantity, product or template change); only Admin cancel. Before production starts, Admin and PM edit freely.

- **Q5 — Production Start Action & Template Gate:**
  > Production starts by an explicit PM "start production" action, allowed only when every product has a startable template.

- **Q6 — Manual vs. RM Size Card Number Clash:**
  > A manual Size Card number that RM later sends too is flagged for the PM to resolve, never merged silently (decided in phase 18).

- **1d — Parameter Copying at Template Selection (`16.4`):**
  > Steps only into `sc_product_template_steps` (plus automatic `DESIGN` and `RM` tracking nodes); no parameters (`sc_product_step_parameters`) copied in Phase 16 (deferred to Phases 19/21).

- **1e — "Start Production" Status Transition & Downstream Gates (`16.5`):**
  > Start production = explicit PM action (`SC_START`), transitioning `sc_headers.status` from `DRAFT_INTAKE` to `ACTIVE`. Requires at least 1 product on the Size Card and every product passing `TemplateSelectionService.checkStartability(templateId)`.

- **1f — Product/Quantity Edit Blocking & `sc_products` Row Lock (`16.4` / `16.5`):**
  > Block product add/remove and quantity edits once any `pieces` row exists; template selection/re-copy takes the same `FOR UPDATE OF sp` lock on `sc_products` as the Phase 15 apply engine.

- **PO Cancel (`purchase_orders`):**
  > Admin only (`RECORD_CANCEL_DELETE`), reason longer than 10 characters, blocked while any non-cancelled Size Card exists, no cascade.

- **Role Grants (`FLOW_SELECT`, `SC_EDIT`, `SC_START`):**
  > `FLOW_SELECT` keeps `V014` grants (`DESIGNER` + `PM`). `SC_EDIT` = `ADMIN` + `PM`. `SC_START` = `PM` only.

- **100-SC-per-PO Cap:**
  > The 100 Size Card cap counts non-cancelled Size Cards only.

- **Inactive Product Match:**
  > Free-text product matching an inactive (`active = false`) product: reject with `409 Conflict`.

- **`po_number` and `sc_number` Uniqueness & Immutability:**
  > Case-insensitive unique (`LOWER(TRIM(...))`), immutable after creation (enforced in service/DTOs in `16.3`).

### Phase 16.3 API & Edit-Rule Decisions (`2026-12-01`)

- **PO Update Endpoint:**
  > Drop `PUT /api/v1/purchase-orders/{id}`. Nothing is editable (`poNumber` is immutable; status changes only through cancel in `16.5`).

- **Products in Size Card Create (`POST /api/v1/size-cards`):**
  > Accept `products` (`0..8`, atomic) in `POST /api/v1/size-cards` with the 8-product cap, quantity `1..150`, name matching, and `confirmCreateNew` rules. One `confirmCreateNew` flag covers all unmatched names in the request, and the error response lists them. Also keep `/api/v1/size-cards/{scId}/products` for add/edit/remove afterwards. *(Superseded/updated by Po decision 2026-12-02 in Phase 17: `MAX_PRODUCTS_PER_SIZE_CARD` raised from `8` to `16`, and create/add-product lines gain an optional additive `set` flag that splits into `"<name> hm"` and `"<name> lm"` via `SetProductSplitter`.)*

- **Size Card Header Immutability (`poId`, `poNumber`, `scNumber`):**
  > `poId` is immutable after creation (required on create). Drop `PUT /api/v1/size-cards/{id}`. Editing a Size Card means editing its products through `/api/v1/size-cards/{scId}/products`. A wrong PO link is fixed by Admin cancel and re-entry.

- **Edit Rules (`DRAFT_INTAKE` vs. `ACTIVE` vs. `pieces`):**
  > Product add/edit/delete and quantity edits are allowed in `DRAFT_INTAKE`, and in `ACTIVE` only while zero `pieces` rows exist for that Size Card. Blocked once any `pieces` row exists, and when `CANCELLED` or `ARCHIVED`. Deleting a product that already has a selected template removes its frozen `sc_product_template_steps` and `sc_product_node_statuses` in the same transaction. Use `version` for stale-edit detection on product `PUT`/`DELETE`, Size Card row lock (`FOR UPDATE`) when adding a product (8-cap), and PO row lock (`FOR UPDATE`) when adding a Size Card (100-cap).

### Phase 16.4 Template Selection Decisions (`2026-12-01`)

- **`DESIGN` & `RM` Step Order and Initial Status:**
  > `DESIGN` at `step_order = 1`, `RM` at `step_order = 2`, template `OPERATION`/`QC` steps at `3..M+2` (contiguous), initial `node_status = 'PENDING'` for `DESIGN` and `RM` in `sc_product_node_statuses`. `step_order` 1 and 2 are display order only: `DESIGN` and `RM` complete independently of each other (`DESIGN` via dynamic values in phase 21, `RM` via the material gate in phase 22). No sequencing rule between them.

- **No Un-Select Endpoint:**
  > No un-select endpoint in phase 16. A selected template can only be changed to another startable template via `PUT /template`, or removed by deleting the product from the Size Card.

### Phase 16.5 Start Production & Cancel Decisions (`2026-12-01`)

- **Start-Readiness Endpoint:**
  > `GET /api/v1/size-cards/{scId}/start-readiness` (`SC_STATUS_VIEW`, all six roles) returning `ready` plus per-product blocking reasons.

- **Start Gate Frozen-Copy Rule:**
  > The start gate checks each product's frozen copy: `DESIGN` and `RM` present, at least 1 `OPERATION`/`QC` step, and no frozen step referencing an inactive operation. A template deactivated after selection (`INACTIVE`) does NOT block start.

- **After-Commit Event:**
  > Publish `SizeCardStarted(scId, scNumber, startedBy, startedAt)` after commit with no listeners until phase 19.

- **Cancel Scope:**
  > Cancel = status change (`CANCELLED`, `cancel_reason`, `cancelled_by`, `cancelled_at`) plus `CANCELLATION` audit only. Pieces, operations, ECR, and material handling are carry-overs for the phases that create them.

---

## Pending

*None — all Phase 16 alignment questions have been decided by Po on `2026-12-01`.*
