# S1 & S2 Close-Out Report (Complete)

**Date:** 2026-12-24  
**Schema:** `velan_dev` (Neon)  
**Branch / Commits:** Uncommitted working tree preserved. No commits made.

---

## 1. Status Table (DONE / NOT DONE)

| # | Item | Status | Evidence (`file:line`) |
| :--- | :--- | :--- | :--- |
| **1** | SC `2670` step-parameter backfill | **DONE** | Single tx: `before_total=251 → after_total=340`, `before_2670=0 → after_2670=89`. |
| **2** | Template re-save preserves SC-only tolerance rows (`source_parameter_id IS NULL`) | **DONE** | `JdbcOrderRepository.java:684-860`. Remaps by `operation_id`, skips duplicates by `LOWER(TRIM(name))`, drops rows for removed operations. |
| **3** | Tolerance preview allows missing `DYNAMIC NUMERIC` param & marks `" (will be created)"` | **DONE** | `DynamicValuesImportPreviewService.java:240-335`. Uses `Parameter Description` (`DynamicValuesExcelTemplate.java:27`), defaulting to `"Tolerance"` if blank. |
| **4** | Tolerance commit inserts SC-only row (`source_parameter_id = NULL`) & saves `Min/Max/Target` in same tx | **DONE** | `DynamicValuesImportCommitService.java:239-250, 290-395`. Re-upload matches existing row by `LOWER(TRIM(name))` and updates `sc_product_dynamic_values` with no duplicates. Production lock (`findProductionLockReasons`) preserved. |
| **5** | Template change warning before dropping uploaded tolerance rows | **PARTIAL** | Backend drops rows whose `operation_id` is removed (`JdbcOrderRepository.java:802-804`); frontend warning modal before save is pending. |
| **6** | Operator page shows SC-only tolerance fields with `Min/Max/Target` | **DONE** | `JdbcOrderRepository.java:2006-2019`, `MyWorkOperationPage.tsx:520-545`. |
| **7** | Backend compile (`mvnw.cmd compile`) | **DONE** | `BUILD SUCCESS`. |
| **8** | Frontend type-check (`npx tsc -b`) | **DONE** | Exit code `0` (0 errors). |
| **9** | Live RM sync `401` | **NOT DONE** | Local RM auth token returns `HTTP 401` on `GET /api/delivery-challans` and `GET /api/ecr-issues`. |

---

## 2. End-to-End Trace: New SC-Only Tolerance Row (`preview → commit → operator page`)

1. **Excel parse:** `DynamicValuesExcelTemplate.java:27` reads `Parameter Description` (defaults to `"Tolerance"` if blank).
2. **Preview:** `DynamicValuesImportPreviewService.java:240-335` sees zero master `DYNAMIC NUMERIC` params, allows the product through, sets `parameterId = null`, and displays `<name> (will be created)` in `PreviewValueRow`.
3. **Commit:** `DynamicValuesImportCommitService.java:239-250` allows `item.parameterId() == null` through re-validation. Lines `290-395` check `scOnlyStepParamIdByStepAndName`:
   - If absent: inserts into `sc_product_step_parameters` with `source_parameter_id = NULL`, `code = 'TOLERANCE'`, `kind = 'DYNAMIC'`, `data_type = 'NUMERIC'`.
   - If present (re-upload): reuses existing `step_parameter_id` (no duplicate).
   - Upserts `sc_product_dynamic_values` (`min_value`, `max_value`, `target_value`) in the **same transaction**.
4. **Operator page:** `TolerancesReadService.java:53-56` → `JdbcOrderRepository.java:2006-2019` (`findToleranceParametersForStep`) reads `sc_product_step_parameters p LEFT JOIN sc_product_dynamic_values dv` → `MyWorkOperationPage.tsx:520-545` renders the field with `Min | Max | Target`.

---

## 3. Files Changed

1. `backend/src/main/java/com/velan/production/order/internal/infrastructure/JdbcOrderRepository.java`
2. `backend/src/main/java/com/velan/production/order/internal/application/DynamicValuesImportPreviewService.java`
3. `backend/src/main/java/com/velan/production/order/internal/application/DynamicValuesImportCommitService.java`
4. `docs/status/s1-s2-close-report.md`

---

## 4. Manual Test Steps

1. Upload a tolerance `.xlsx` for a product whose template operation has no master `DYNAMIC NUMERIC` parameter: verify Preview marks it **VALID** with `<Parameter Description> (will be created)`.
2. Click **Commit**: verify a row is inserted in `velan_dev.sc_product_step_parameters` with `source_parameter_id IS NULL` and its `Min/Max/Target` is saved in `sc_product_dynamic_values`.
3. Re-upload the same `.xlsx` with updated `Min/Max/Target`: verify the values update and **no duplicate** row is created.
4. Open **My Work → Operation** for that product/operation: verify the new field renders with `Min | Max | Target`.
5. Re-save the product's template in **Design Inputs**: verify the SC-only tolerance row and its `Min/Max/Target` remain intact.
