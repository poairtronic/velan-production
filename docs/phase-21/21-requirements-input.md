# Phase 21 — Dynamic Values (Designer) Requirements Input

**Phase:** 21 (Dynamic Tolerance / Dynamic Values)  
**Date:** 2026-12-02  
**Status:** Requirements capture only (pending Phase 21 alignment & implementation).

---

## 1. Po's Requirements (`2026-12-02`)

1. **Excel Columns (Exact Format):**
   - `Product Code`
   - `Operation Code`
   - `Parameters Name`
   - `Min`
   - `Max`
   - `Target`
   - **No** `PO Number`, **no** `Size Card Number`, and **no** `Quantity` column in the file.

2. **Upload Scope & Matching:**
   - The upload is performed inside a **chosen Size Card or PO** in the Production app.
   - Product names (`Product Code` column) are matched within that chosen scope.
   - The preview lists every Size Card product (`sc_products`) that will receive the values.

3. **Product-Level Values:**
   - Values are fixed at the **product level** (`sc_products`), and one upload covers the whole product quantity (e.g. quantity 15 = the same values for all 15 pieces; no per-piece upload).
   - One file may hold several products.

4. **Product Naming & Sets (`hm` / `lm`):**
   - `Product Code` is the product name as sent by RM, typed by the Designer; product names are always unique (`products.uq_products_name_norm`).
   - A value belongs to the product name that has that operation.
   - For **set products**, the Designer types `"<RM name> hm"` and `"<RM name> lm"` and provides **separate rows for each**.

5. **Validation & Parameter Rules:**
   - Numeric validation: **`min <= target <= max`**; **target-only rows are allowed** (`min` and `max` optional).
   - **Static parameters** are pre-fixed in the operation and are **not** in this file.
   - **Extension-type products** have no dynamic values.
   - **Operation codes** and **parameter names** must already exist in the master data (`operations`, `parameters`).
   - Values are always entered by the user for each individual product; **no automatic reuse across Size Cards**.

6. **Sample Rows from Po (Reference):**
   - Standard operation row: `OP10_TURNING` / `OD TURNING` / `35.3` / `35.4` / `35.3`.
   - APG repeated parameters with `_001` / `_002` suffixes.
   - SRG operation rows repeated once for `<name> hm` and once for `<name> lm`.

---

## 2. Schema & Spec Conflicts Identified (`17.1-alignment-report.md` §13)

1. **`chk_sc_pdv_min_max` in `V006__create_sc_snapshot_tables.sql:78`:**
   - Currently checks `min_value IS NULL OR max_value IS NULL OR min_value <= max_value`.
   - Does **not** enforce `min <= target <= max` (when `min` and/or `max` are present). Phase 21 will need a migration/service check for `min <= target` and `target <= max`.
2. **`sc_product_step_parameters` not populated in Phase 16:**
   - `sc_product_dynamic_values.step_parameter_id` has a composite FK to `sc_product_step_parameters(id, sc_id)` (`V006:81`). Phase 16.4 only populated `sc_product_template_steps`. Phase 19/21 must populate `sc_product_step_parameters` from the frozen operations before dynamic values can be saved.
3. **Roadmap / `02_SRS.md` FR-006 / `00_DECISION_LOG.md` D-14:**
   - Earlier docs stated the tolerance Excel carries `SC number` (and PDF extraction). Po's requirement replaces this with a 6-column Excel without PO/SC/quantity columns, scoped by the UI/API upload context.

---

## 3. Open Questions for Phase 21 (Not Decided Here)

1. Exact `Parameters Name` matching rule (match `parameters.code` vs. `parameters.name` case/space-insensitively, especially for `_001`/`_002` suffixes).
2. Behavior when uploading inside a **PO** scope where multiple Size Cards contain the same product name (update all matching `sc_products` in that PO, or require SC-level selection?).
3. Behavior for `Extension-type products` — how an extension-type product is identified in `products` or `process_templates` (no column exists yet).
4. PDF tolerance upload status (whether PDF extraction remains in Phase 21 alongside the 6-column Excel, or is dropped/deferred).

---

## 4. Phase 17 vs Phase 21 Delivery Split (`2026-12-02`, Executed in `17.3`–`17.6`)

- **Delivered in Phase 17 (`V025`, `17.3`–`17.6`):**
  - 6-column Dynamic Interval Values `.xlsx` template download (`GET /api/v1/dynamic-values/import/template`), hardened parser, dry-run preview (`POST /preview`), ShedLock preview cleanup, batched commit (`POST /commit` with `Idempotency-Key` & `sc_product_step_parameters` auto-snapshotting + `DESIGN` node `COMPLETED` transition), and import history + formula-safe CSV error export (`GET /imports`, `GET /imports/{id}`, `GET /imports/{id}/errors.csv`).
  - `chk_sc_pdv_min_target` & `chk_sc_pdv_target_max` (`min <= target <= max`), `products.is_extension BOOLEAN`, PO & SC scope matching (`ProductNameNormalizer`, case/space-insensitive parameter matching), and pre-start overwrite support.
- **Retained for Phase 21 (`MASTER_PHASE_LIST.md` Phase 21):**
  - Designer verification workflow (`TOLERANCE_VERIFY`), PM tolerance review & approval (`TOLERANCE_REVIEW`, `TOLERANCE_APPROVE`), post-start tolerance revision rules (`BR-027`–`BR-031`), and PDF tolerance sheet upload/handling via Cloudflare R2 (Phase 20).
