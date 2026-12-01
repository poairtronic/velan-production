# Phase 16 — Owner Decisions (Po)

**Phase:** 16 (Size Card Intake Manual & Template Selection)  
**Date:** 2026-12-01  
**Status:** `Q1`–`Q6` **ACCEPTED BY PO**; Items **1d, 1e, 1f** (and open questions from `16.1-alignment-report.md`) **PENDING PO CONFIRMATION**.  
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

---

## Pending Po Confirmation

- **1d — Parameter Copying at Template Selection (`16.4`):** **PENDING PO CONFIRMATION**
  - *Proposal:* Copy steps only into `sc_product_template_steps` referencing `operation_id` (plus automatic `DESIGN` and `RM` tracking nodes); do **not** copy `sc_product_step_parameters` in Phase 16 (defer parameter snapshotting to Phase 19/21).

- **1e — "Start Production" Status Transition & Downstream Gates (`16.5`):** **PENDING PO CONFIRMATION**
  - *Proposal:* Map PM's explicit `"start production"` action to `sc_headers.status`: `DRAFT_INTAKE` → `ACTIVE`, allowed only when the SC has `>= 1` product and `TemplateSelectionService.checkStartability(templateId)` passes for every product. Piece generation hooks into this in Phase 19 and material gating in Phase 22.

- **1f — Product/Quantity Edit Blocking & `sc_products` Row Lock (`16.4` / `16.5`):** **PENDING PO CONFIRMATION**
  - *Proposal:* Block adding/removing `sc_products` and editing `sc_products.quantity` once any `pieces` row exists for that product/SC. Require template selection and re-copy to acquire the same `FOR UPDATE OF sp` row lock on `sc_products` used by Phase 15's `TemplateApplyService`.

- **Additional Open Questions (from `16.1-alignment-report.md` §j):** **PENDING PO CONFIRMATION**
  - `purchase_orders` cancellation schema (`status` + `cancel_*` in `V024`) and behavior when active SCs exist.
  - Role grants for `FLOW_SELECT` (`DESIGNER` + `PM` vs `DESIGNER` only) and `SC_START` (`PM` only vs `PM` + `ADMIN`).
  - Whether the 100-SC-per-PO cap counts `CANCELLED` SCs.
  - Behavior when a product name matches an inactive (`active = false`) product.
  - Whether `po_number` and `sc_number` should have case-insensitive unique indexes in `V024`.
