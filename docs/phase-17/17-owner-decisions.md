# Phase 17 — Owner Decisions (Po)

**Phase:** 17 (Set Products & Dynamic Interval Values Excel Import — *SC/PO/Product Excel import dropped 2026-12-02*)  
**Date:** 2026-12-02  
**Status:** Executed & Closed (`17.1`–`17.7`, `V025`, `MASTER_PHASE_LIST.md` marked `DONE`).

> **Scope Update (2026-12-02):** Per Po's updated requirement (*"users won't import any SC, PO, or product via Excel; they import only dynamic interval values for that product and SC"*), SC/PO/Product Excel import was **dropped** in `17.3`. `SetProductSplitter`, `8 -> 16` cap, and additive manual `set` flag from `17.2` were kept; `17.3`–`17.6` delivered the 6-column Dynamic Interval Values `.xlsx` import; `17.7` closed out `products.is_extension` (`PATCH /api/v1/products/{productId}/extension`), template-switch/delete confirmation + audit, parser coverage, and doc cleanup. Phase 21 retains Designer verification, PM approval, revisions, and PDF/R2 drawings.

---

## 1. Accepted by Po (`2026-12-02`) — SUPERSEDED 2026-12-02 (Size Card Excel import dropped)

> **SUPERSEDED 2026-12-02 (Size Card Excel import dropped):** Kept below for historical traceability only. Size Cards and POs enter only via Manual Entry (Phase 16) or RM Intake (Phase 18), never via Excel. See Section 4 for the final Phase 17 decisions.

1. **Phase 17 Excel Import Scope (SUPERSEDED):**
   - Excel import of Size Cards (POs, Size Cards, products) in the Production app (`.xlsx` only, max **2 MB**, max **1,000 rows**).
   - One row per product: `PO Number`, `Size Card Number`, `Product Name`, `Quantity`, optional `Set` (`Y`/`N`). Multiple POs per file allowed.
   - System validates, shows a preview, and after user confirmation creates records through Phase 16 intake rules with `source = 'EXCEL'`.
   - Each Size Card is **all-or-nothing**: valid Size Cards are imported; failed Size Cards are reported with row-level errors.
   - Unmatched product names are listed in the preview and confirmed **once** for the whole file.
   - An existing `ACTIVE` PO gets new Size Cards added; an existing Size Card number is **rejected and never updated**.
   - No template column (Designer selects templates in the app afterwards).
   - Permission: `SC_MANUAL_EXCEL_INTAKE` (`ADMIN`, `PM`, `DESIGNER`).
   - Uploaded file is **not stored** (Cloudflare R2 is not created yet); the import record keeps the summary and per-row results.

2. **Set Products (`hm` / `lm` Split — Retained):**
   - Every set item is split into two individually tracked products named `"<part name> hm"` (`hm` = high master) and `"<part name> lm"` (`lm` = low master).
   - Names stay unique; operations are identical for both; each half has its own template selection, its own pieces, and its own dynamic values.
   - Quantities are split evenly (`total NOS / 2` for each half; odd total is rejected). Production adds no quantity logic beyond the even split.

3. **Shared `SetProductSplitter` Across Intake Channels (SUPERSEDED for Excel SC import):**
   - Originally specified across manual entry, Excel SC import, and RM intake (Phase 18). With SC/PO/Product Excel import dropped, `SetProductSplitter` applies in manual entry (Phase 16) and RM intake (Phase 18).

4. **Product Cap Increase (`8` → `16` — Retained):**
   - `IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD` changes from `8` to `16` (so 8 RM lines that are all sets still fit).
   - The `150` quantity limit applies **per product** (i.e. per half).

---

## 2. Pending Po Confirmation — SUPERSEDED 2026-12-02 (Size Card Excel import dropped; D17-1 Confirmed)

> **SUPERSEDED 2026-12-02 (Size Card Excel import dropped):** Excel SC entry was dropped; `D17-1` for manual entry was confirmed by Po in `17.7` (see Section 4).

- **[SUPERSEDED — CONFIRMED IN §4] Quantity convention for `Set = Yes` in manual and Excel entry:**
  > In manual and Excel entry, when `Set = Yes`, is the entered `Quantity` the **total NOS** exactly as RM shows it (`20` for 10 sets -> `10 hm` + `10 lm`), rather than the number of sets (`10`)?

---

## 3. Decisions to Be Taken from `17.1-alignment-report.md` (§15) — SUPERSEDED 2026-12-02 (Size Card Excel import dropped)

> **SUPERSEDED 2026-12-02 (Size Card Excel import dropped):** Initial `17.1` questions below were superseded when SC Excel import was dropped in `17.3` (and `D17-1`/`D17-2` confirmed for manual `Set` splitting). See Section 4 for the final decisions.

| # | Topic | Question for Po | Report Recommendation |
| --- | --- | --- | --- |
| **D17-1** | `Set = Yes` quantity convention | Confirm total NOS (`20` -> `10 hm` + `10 lm`, odd rejected) vs. number of sets. | Total NOS (matches RM). |
| **D17-2** | Name already ending in `hm`/`lm` with `Set = Y` | Reject or append suffix? | Reject with `422` to prevent `"<name> hm hm"`. |
| **D17-3** | Preview-to-commit carry-over | Stored preview token (`import_batches`, 30-min expiry + DB re-validation at commit) vs. re-uploading `.xlsx` on commit? | Stored preview token (`importBatchId`) + `Idempotency-Key`. |
| **D17-4** | Formulas & hidden rows in `.xlsx` | Fail affected rows or evaluate/include? | Fail affected rows (never evaluate formulas). |
| **D17-5** | Import history/detail permission | `SC_MANUAL_EXCEL_INTAKE` (`ADMIN`, `PM`, `DESIGNER`) vs. `SC_STATUS_VIEW` (all 6 roles)? | `SC_MANUAL_EXCEL_INTAKE`. |

---

## 4. Final Phase 17 Decisions (Confirmed `2026-12-02`)

| Part | # | Topic / Question | Po Decision | Implementation |
| --- | --- | --- | --- | --- |
| **17.2 / 17.7** | **D17-1** | `Set = Yes` quantity convention (manual entry & RM intake) | **Total NOS** as RM shows (`20` -> `10 hm` + `10 lm`, odd rejected, max `300` total / `150` per half); closes `O-03` (`hm`/`lm` split; SC remains delivery unit per `D-10`). | `SetProductSplitter`, `SizeCardProductLineRequest`, `AddSizeCardProductRequest` (`SetProductSplitterTests`, `SetProductIntakeIntegrationTests`). |
| **17.2 / 17.7** | **D17-2** | Name already ending in `hm`/`lm` with `Set = Y` | Reject with `422 ERR_BUSINESS_RULE` | `SetProductSplitter.splitInto` (`SetProductSplitterTests`, `SetProductIntakeIntegrationTests`). |
| **17.3** | **1A** | Update unmerged `V025` vs new `V026` | Update `V025` in-place on `phase-17` | `V025`: `import_batches` (`scope_type`, `scope_id`, `total_products`/`succeeded_products`/`failed_products`), `products.is_extension`, `chk_sc_pdv_min_target`, `chk_sc_pdv_target_max`. |
| **17.3** | **2A** | Permission for upload endpoints (`/template`, `/preview`, `/commit`) | `DRAWING_UPLOAD` (`DESIGNER` role in `V014`) | `@PreAuthorize("@permissions.has('DRAWING_UPLOAD')")` on `DynamicValuesImportController` (+ uploader-or-`ADMIN` check on commit). |
| **17.3** | **3A** | `Parameters Name` matching rule (`code` vs `name`) | Case/space-insensitive match on `parameters.code` or `parameters.name`; fail ambiguous duplicates | `matchParameterInOperation` in `DynamicValuesImportPreviewService`; rejects duplicate names asking for exact parameter code. |
| **17.3** | **4A** | `PO` scope when multiple SCs contain the same product | Match all non-cancelled (`DRAFT_INTAKE`/`ACTIVE`) `sc_products` in that PO and list every target | `findScopedProductsByPurchaseOrder`; preview lists every `SC Number + scProductId`. |
| **17.3** | **5A** | How to identify extension-type products | `products.is_extension BOOLEAN NOT NULL DEFAULT FALSE` in `V025` + reject 0 dynamic numeric params | `V025` adds `products.is_extension`; preview & commit reject `is_extension = TRUE` or empty dynamic templates. |
| **17.3** | **6A** | Product in scope has no selected template | Fail that product in preview | Marks product `FAILED` (`"No process template selected; Designer must select a template first"`). |
| **17.3** | **7A** | Preview failure granularity | All-or-nothing per product (`Product Code`) | One invalid row fails that `Product Code`; other valid products in the file remain `VALID`. |
| **17.3** | **8A** | Phase 17 vs Phase 21 roadmap split | Phase 17 delivers 6-column Dynamic Interval Values `.xlsx`; Phase 21 retains verification/approval/revisions/PDF | Updated `MASTER_PHASE_LIST.md`, `15_Application_Master_Plan.md`, `21-requirements-input.md`. |
| **17.4** | **Q1** | How `sc_product_step_parameters` is populated | Auto-populate idempotently during `17.4` commit from `operation_parameters` if missing | `batchInsertStepParameters` snapshots missing frozen `OPERATION` step params before upserting dynamic values. |
| **17.4** | **Q2** | `DESIGN` node status (`sc_product_node_statuses`) | Mark `COMPLETED` when all `DYNAMIC` `NUMERIC` params on that `sc_product` have values; else `PENDING` | `findProductDynamicCoverage` + `batchCompleteDesignNodes` transitions complete products only. |
| **17.4** | **Q3** | Re-upload / overwrite behavior | Allow upsert while zero `pieces`/started operations exist; block (`422`) once production starts | `ON CONFLICT (snapshot_step_id, step_parameter_id) DO UPDATE`; `findScProductIdsWithPiecesOrStartedOperations` blocks started products. |
| **17.4** | **Q4** | Commit when 0 products are valid | Reject commit (`422 ERR_BUSINESS_RULE`); if `>= 1` valid product, commit valid ones & record failed in `row_results_json` | Guard in `DynamicValuesImportCommitService`; `row_results_json` records both `COMMITTED` and `FAILED` products. |
| **17.5** | **—** | Import history, detail & CSV error export | Standard history & error report (`fileStored = false`, formula-safe CSV) | `GET /imports`, `GET /imports/{id}`, `GET /imports/{id}/errors.csv` (`DRAWING_UPLOAD` or `TOLERANCE_REVIEW` or `AUDIT_LOGS_VIEW` -> `DESIGNER`, `PM`, `ADMIN`). |
| **17.7** | **Q1** | How `products.is_extension` is set | `PATCH /api/v1/products/{productId}/extension` (`SC_EDIT`, Admin/PM); no RM mapper in Phase 17; Phase 18.1 open question for RM flag | `ProductResolveController` + `SizeCardProductService.updateProductExtension` (`404` missing, `409` if dynamic values exist, audit + idempotent). |
| **17.7** | **Q2** | Template switch / product delete after dynamic-values import | Block (`409 ERR_CONFLICT` with count) unless `confirmOverwriteDynamicValues=true`; when confirmed, wipe + audit deleted rows (capped at 500, real total count stored) | `ProductTemplateSelectionService.selectTemplate`, `SizeCardProductService.deleteProduct`, `DynamicValueWipeAuditSupport`. |
| **17.7** | **Q4** | Missing parser test coverage + XXE guard | Add tests for inflate ratio, entry count, XXE, `NUMERIC(14,4)`, non-`.xlsx` extensions, header formula; reject XML `DOCTYPE`/`ENTITY` | `DynamicValuesExcelParser.inspectZipStructure` (`IMPORT_XXE_NOT_ALLOWED`) + `DynamicValuesExcelParserTests`. |
