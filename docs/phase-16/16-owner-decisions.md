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

---

## Pending

*None — all Phase 16 alignment questions have been decided by Po on `2026-12-01`.*
