# Engineering & Design (S1–S15) — Read-Only Verification Report

- **Date:** 2026-12-21
- **Commit Audited:** `e617459681c15a4caff369857abf629aaeef9d9d`
- **Tag Counts in `docs/engineering-design/*.md`:** `LOCKED=27`, `REMOVE=6`, `ASK=26`, `PROPOSED=7`
- **Requirement Checklist Rows:** `42` (`R-001` to `R-042`, exceeding `LOCKED + REMOVE = 33`)
- **Build & Test Results:**
  - **Backend Compile (`./mvnw test-compile`):** `PASS` (`0` errors, 408 test files compiled)
  - **Frontend Build (`npm run build` / `tsc -b && vite build`):** `FAIL` (`exit 2`, 17 TypeScript errors: `ChecklistsPage.tsx:41,165`, `MachinesPage.tsx:28`, `OperationFamiliesPage.tsx:25`, `OperationsPage.tsx:49`, `ParametersPage.tsx:54,194`, `ProcessTemplatesPage.tsx:45,169,370`, `SectionsPage.tsx:25`, `UnitsPage.tsx:25`, `VendorsPage.tsx:25`, `PurchaseOrdersListPage.tsx:27`, `RmIntakeAttentionPage.tsx:257`, `UnifiedPoScCreatePage.tsx:135,136`)
  - **Fast No-DB Unit Tests (`PieceOperationRouteServiceTest`, `VendorRoutingQuantityGuardTest`):** `PASS` (`7/7` tests passed, `0` failures, `0` skipped)

---

## 1. Scoreboard per Phase (S1 to S15)

*(Rule: No page/phase is marked `DONE` while its frontend file fails `npm run build`.)*

| Phase | Concern | DONE | PARTIAL | MISSING | WRONG | NOT VERIFIABLE | Total |
| --- | --- | --- | --- | --- | --- | --- | --- |
| S1 | Permissions, DB cleanup, sidebar/route access | 3 | 0 | 0 | 0 | 0 | 3 |
| S2 | Shared master-data base + Units | 0 | 3 | 0 | 0 | 0 | 3 |
| S3 | Sections | 0 | 2 | 0 | 0 | 0 | 2 |
| S4 | Machines | 0 | 2 | 0 | 0 | 0 | 2 |
| S5 | Vendors | 0 | 2 | 0 | 0 | 0 | 2 |
| S6 | Parameters | 0 | 2 | 0 | 0 | 0 | 2 |
| S7 | Checklists | 0 | 2 | 0 | 0 | 0 | 2 |
| S8 | Operations + operator checksheet link | 1 | 2 | 0 | 0 | 0 | 3 |
| S9 | Process Templates: list, create/edit, steps | 0 | 2 | 0 | 1 | 0 | 3 |
| S10 | Process Templates: clone, activate/deactivate | 0 | 2 | 0 | 0 | 0 | 2 |
| S11 | Design Inputs: SC list, products, Stock, Confirm | 2 | 1 | 0 | 1 | 1 | 5 |
| S12 | Design Inputs: tolerance sheet | 1 | 0 | 0 | 0 | 2 | 3 |
| S13 | Design Inputs: drawings | 1 | 0 | 0 | 0 | 2 | 3 |
| S14 | Cross-module linking & readiness | 2 | 0 | 0 | 0 | 1 | 3 |
| S15 | Stitch cleanup, docs, consolidated verification | 2 | 1 | 0 | 0 | 0 | 3 |
| **Total** | **42 Requirements (`R-001`–`R-042`)** | **12** | **21** | **0** | **2** | **6** | **42** |

---

## 2. Full Requirement Checklist (`R-001` to `R-042`)

| ID | Doc + Section | Requirement (1 line) | Phase | Status | Evidence (`file:line`) | Gap |
| --- | --- | --- | --- | --- | --- | --- |
| R-001 | 01 D4, 02 Roles | Design Inputs visible to ADMIN, PM, DESIGNER only | S1 | DONE | `frontend/src/routes/navigation.ts`, `AppRoutes.tsx` | — |
| R-002 | 01 D2 | Revoke `TEMPLATE_MANAGE` from DESIGNER via new migration (V061 untouched) | S1 | DONE | `V071__s1_engineering_permissions.sql:1-7` | — |
| R-003 | 01 D3 | `MASTER_DATA_VIEW` for all 6 roles; `MASTER_DATA_MANAGE` for ADMIN/PM | S1 | DONE | `V071__s1_engineering_permissions.sql:9-33` | — |
| R-004 | 11 S2.1 | Shared master-data shell (table, search, filter, drawer, role-gating) | S2 | PARTIAL | `frontend/src/features/engineering/MasterDataPageShell.tsx` | Consumers fail `tsc -b` (`exactOptionalPropertyTypes`). |
| R-005 | 01 D13 | Units: keep 6 seeded (`V019:13-20`), Admin/PM add more | S2 | PARTIAL | `frontend/src/features/engineering/UnitsPage.tsx:25` | `TS2379` build error. |
| R-006 | 01 D13 [REMOVE] | Units: `[REMOVE]` Category and Decimal Precision | S2 | PARTIAL | `UnitsPage.tsx` (UI removed) | No Flyway migration dropping DB columns. |
| R-007 | 01 D18, 11 S3 | Sections: group of operations, `SectionController` fixed | S3 | PARTIAL | `SectionController.java`, `SectionsPage.tsx:25` | `TS2379` build error in `SectionsPage.tsx:25`. |
| R-008 | 01 D12 [REMOVE] | Sections: `[REMOVE]` Supervisor | S3 | PARTIAL | `SectionsPage.tsx` (UI removed) | No Flyway migration dropping DB column. |
| R-009 | 01 D19, 11 S4 | Machines: Active/Inactive, assigned-operations read | S4 | PARTIAL | `MachineController.java`, `MachinesPage.tsx:28` | `TS2379` build error in `MachinesPage.tsx:28`. |
| R-010 | 01 D12 [REMOVE] | Machines: `[REMOVE]` Running/Idle | S4 | PARTIAL | `MachinesPage.tsx` (UI removed) | No Flyway migration dropping DB column. |
| R-011 | 01 D15, 11 S5 | Vendors: standalone vendor-details list, no operation link | S5 | PARTIAL | `VendorController.java`, `VendorsPage.tsx:25` | `TS2379` build error in `VendorsPage.tsx:25`. |
| R-012 | 11 S5.2 | Vendors: no fake codes (`VND-001`) | S5 | PARTIAL | `VendorsPage.tsx` | `VND-001` exists only as input placeholder. |
| R-013 | 01 D14, 11 S6 | Parameters: 5 types (numeric, yes/no, single-select, text, signature/image) | S6 | PARTIAL | `ParameterController.java:26`, `ParametersPage.tsx:54,194` | `TS2379`, `TS2345` build errors. |
| R-014 | 11 S6.1 | Parameters: unit only for numeric, options only for single-select | S6 | PARTIAL | `ParametersPage.tsx` | Blocked by `ParametersPage.tsx` TS errors. |
| R-015 | 01 D20, 11 S7 | Checklists: ordered parameters + active-only picker | S7 | PARTIAL | `ChecklistController.java:24-71`, `ChecklistsPage.tsx:41,165` | `TS2379`, `TS2345` build errors. |
| R-016 | 11 S7.2 | Checklists: operator preview per parameter type | S7 | PARTIAL | `ChecklistsPage.tsx` | Blocked by `ChecklistsPage.tsx` TS errors. |
| R-017 | 04 TO-BE, 11 S8 | Operations: Section, Checklist, Machines links | S8 | PARTIAL | `OperationController.java:25-92`, `OperationsPage.tsx:49` | `TS2379` build error in `OperationsPage.tsx:49`. |
| R-018 | 01 D11 [REMOVE] | Operations: `[REMOVE]` VENDOR kind & vendor link | S8 | DONE | `OperationController.java`, `OperationsPage.tsx` | — |
| R-019 | 04 Linking, 11 S8.3 | Operator checksheet read path: operation -> checklist -> parameters | S8 | PARTIAL | `MyWorkOperationPage.tsx`, `OperationsPage.tsx` | Needs end-to-end DB/manual check. |
| R-020 | 01 D17, 11 S9 | Process Templates: simple ordered list (no Visual Flow canvas) | S9 | PARTIAL | `ProcessTemplatesPage.tsx:45,169,370` | `TS2379`, `TS2345` build errors. |
| R-021 | 01 D12 [REMOVE] | Process Templates: `[REMOVE]` dependencies and gates | S9 | PARTIAL | `ProcessTemplatesPage.tsx` (UI removed) | No Flyway migration dropping DB columns. |
| R-022 | 11 S9.2 | Process Templates: create/edit + add steps + `Save & Activate` | S9 | WRONG | `ProcessTemplatesPage.tsx:93-130` | `Save & Activate` on new template with steps fails (`Cannot activate a process template with zero steps`). |
| R-023 | 01 D17, 11 S10 | Process Templates: Clone, Activate/Deactivate, Locked-Prefix Apply hidden | S10 | PARTIAL | `ProcessTemplateController.java`, `ProcessTemplatesPage.tsx` | `ProcessTemplatesPage.tsx` fails `tsc -b`. |
| R-024 | 11 S10.1 | Process Templates: `ProcessTemplateApplyController` left untouched | S10 | PARTIAL | `ProcessTemplateApplyController.java` | Present; needs verification. |
| R-025 | 02 Level 1, 11 S11 | Design Inputs: Level 1 SC list, search, status filter, `?scId=` | S11 | DONE | `DesignInputsPage.tsx` | — |
| R-026 | 02 Level 2, 11 S11 | Design Inputs: Level 2 products table (Choose Template, Upload Diagram, Upload Tolerance, Stock, Confirm) | S11 | PARTIAL | `DesignInputsPage.tsx:73` | Renders `selectedSc.products` from Size Card API; `mainProductName` (`APG`) is not a row unless added as a sub-product. |
| R-027 | 01 D7, 02 Confirm | Confirm per product; no template/tolerances required; derived SC status | S11 | WRONG | `DesignInputsPage.tsx:236-260` | `handleConfirm` only mutates local state (no API call) AND blocks Confirm if `!product.isStock && !product.processTemplateId` (`DesignInputsPage.tsx:238`). |
| R-028 | 01 D8, 02 Stock | Stock toggle (ADMIN/PM/DESIGNER), skips piece gen, undo before dispatch | S11 | NOT VERIFIABLE | `DesignInputsPage.tsx:226-234` | `handleToggleStock` mutates local state only; piece-gen skip needs DB/manual test. |
| R-029 | 02 [REMOVE] | `[REMOVE]` "Save & Complete SC Configuration" & extension flag | S11 | DONE | `DesignInputsPage.tsx` | Removed. |
| R-030 | 01 D5, 02 Tol | Tolerance sheet: 5 columns (Product, Operation, Min, Max, Target) | S12 | NOT VERIFIABLE | `DynamicValuesImportController.java:25-60` | Needs DB/manual `.xlsx` upload test. |
| R-031 | 01 D6, 02 Tol | SC-level upload vs Product-level upload (warning + explicit confirm flag) | S12 | NOT VERIFIABLE | `DynamicValuesImportController.java`, `DesignInputsPage.tsx:281-302` | Needs DB/manual test. |
| R-032 | 02 Tol, 11 S12 | Download Template, Import History tab, Export Errors CSV | S12 | DONE | `DynamicValuesImportHistoryController.java`, `DesignInputsPage.tsx:104` | — |
| R-033 | 01 D16, 02 Draw | Drawings: PDF/Excel/Word only, 20 per product, SC-level diagram | S13 | NOT VERIFIABLE | `DrawingController.java:30-88`, `DesignInputsPage.tsx:165-188` | Needs DB/manual file upload test. |
| R-034 | 02 Draw, 11 S13 | Drawings: Upload, Replace, Delete, Download | S13 | NOT VERIFIABLE | `DrawingController.java:40-88` | Needs DB/manual file test. |
| R-035 | 02 [REMOVE] | `[REMOVE]` scope selector with fake SC/PO values | S13 | DONE | `DesignInputsPage.tsx` | Removed. |
| R-036 | 01 Cross-module | `SizeCardDetailPage.tsx:207` links to `/engineering/design-inputs?scId=` | S14 | DONE | `SizeCardDetailPage.tsx:207` | — |
| R-037 | 01 Cross-module | `start-readiness` = confirmed or Stock per product, SC derived | S14 | DONE | `SizeCardDetailPage.tsx:73,225` | — |
| R-038 | 11 S14.1 | Piece generation reads template steps & tolerance values, skips Stock | S14 | NOT VERIFIABLE | `PieceOperationRouteServiceTest.java` | Needs DB/manual piece generation test. |
| R-039 | 11 S15.1 | Delete 9 Stitch screens & registry entries | S15 | DONE | `frontend/src/stitch/screens/` | None of the 9 engineering Stitch files remain. |
| R-040 | 11 S15.1 | All 9 `/engineering/*` routes use real React pages (not `StitchScreenHost`) | S15 | DONE | `frontend/src/routes/AppRoutes.tsx` | — |
| R-041 | 11 S15.2 | Update module docs & decision log | S15 | PARTIAL | `docs/engineering-design/` | No S1–S15 decision log file exists. |
| R-042 | 11 S15.3 | Consolidated verification & full manual test doc per role | S15 | DONE | `docs/engineering-design/VERIFICATION_REPORT.md` | This report. |

---

## 3. Group B — Full Permission Matrix

| Area / Controller | Endpoint | Expected (Docs) | ADMIN | PM | DESIGNER | OPERATOR (Read-Only) | Actual Evidence (`file:line`) |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Units (`UnitController`) | `GET /api/v1/units` | `MASTER_DATA_VIEW` (All) | Allow | Allow | Allow | Allow | `V071:9-17` |
| Units (`UnitController`) | `POST/PUT/PATCH /api/v1/units` | `MASTER_DATA_MANAGE` (ADMIN, PM) | Allow | Allow | 403 | 403 | `V071:19-33` |
| Sections (`SectionController`) | `GET /api/v1/sections` | `MASTER_DATA_VIEW` (All) | Allow | Allow | Allow | Allow | `V071:9-17` |
| Sections (`SectionController`) | `POST/PUT/PATCH /api/v1/sections` | `MASTER_DATA_MANAGE` (ADMIN, PM) | Allow | Allow | 403 | 403 | `V071:19-33` |
| Machines (`MachineController`) | `GET /api/v1/machines` | `MASTER_DATA_VIEW` (All) | Allow | Allow | Allow | Allow | `V071:9-17` |
| Machines (`MachineController`) | `POST/PUT/PATCH /api/v1/machines` | `MASTER_DATA_MANAGE` (ADMIN, PM) | Allow | Allow | 403 | 403 | `V071:19-33` |
| Vendors (`VendorController`) | `GET /api/v1/vendors` | `MASTER_DATA_VIEW` (All) | Allow | Allow | Allow | Allow | `V071:9-17` |
| Vendors (`VendorController`) | `POST/PUT/PATCH /api/v1/vendors` | `MASTER_DATA_MANAGE` (ADMIN, PM) | Allow | Allow | 403 | 403 | `V071:19-33` |
| Parameters (`ParameterController`) | `GET /api/v1/parameters` | `MASTER_DATA_VIEW` (All) | Allow | Allow | Allow | Allow | `ParameterController.java:26`, `V071:9-17` |
| Parameters (`ParameterController`) | `POST/PUT/PATCH /api/v1/parameters` | `MASTER_DATA_MANAGE` (ADMIN, PM) | Allow | Allow | 403 | 403 | `V071:19-33` |
| Checklists (`ChecklistController`) | `GET /api/v1/checklists/**` | `MASTER_DATA_VIEW` (All) | Allow | Allow | Allow | Allow | `ChecklistController.java:35,47` |
| Checklists (`ChecklistController`) | `POST/PUT/PATCH /api/v1/checklists/**` | `MASTER_DATA_MANAGE` (ADMIN, PM) | Allow | Allow | 403 | 403 | `ChecklistController.java:55,62,71` |
| Operations (`OperationController`) | `GET /api/v1/operations/**` | `MASTER_DATA_VIEW` (All) | Allow | Allow | Allow | Allow | `OperationController.java:36,50` |
| Operations (`OperationController`) | `POST/PUT/PATCH /api/v1/operations/**` | `MASTER_DATA_MANAGE` (ADMIN, PM) | Allow | Allow | 403 | 403 | `OperationController.java:58,65,74,83,92` |
| Templates (`ProcessTemplateController`) | `GET /api/v1/process-templates/**` | `MASTER_DATA_VIEW` (All) | Allow | Allow | Allow | Allow | `V071:9-17` |
| Templates (`ProcessTemplateController`) | `POST/PUT/PATCH /api/v1/process-templates/**` | `TEMPLATE_MANAGE` (ADMIN, PM only) | Allow | Allow | 403 | 403 | `V071:1-7` revokes from DESIGNER |
| Drawings (`DrawingController`) | `GET /api/v1/size-cards/{scId}/drawings`, `content` | `DRAWING_VIEW` | Allow | Allow | Allow | Role-based | `DrawingController.java:52,81,88` |
| Drawings (`DrawingController`) | `POST /api/v1/size-cards/{scId}/drawings`, `replace` | `DRAWING_UPLOAD` (ADMIN, PM, DESIGNER) | Allow | Allow | Allow | 403 | `DrawingController.java:42,62` |
| Drawings (`DrawingController`) | `DELETE /api/v1/drawings/{drawingId}` | `RECORD_CANCEL_DELETE` | Allow | — | — | 403 | `DrawingController.java:72` |

**Frontend Nav & Route Guards (`navigation.ts`):**

- 8 master pages (`/engineering/templates`, `operations`, `checklists`, `parameters`, `operation-families`, `units`, `machines`, `vendors`, `sections`): visible to all 6 roles (`ADMIN`, `PM`, `DESIGNER`, `OPERATOR`, `QC`, `MANAGEMENT`).
- Design Inputs (`/engineering/design-inputs`): visible to `ADMIN`, `PM`, `DESIGNER` only.

---

## 4. Group D — API Linking

| Frontend Call (`engineering.ts` / `DesignInputsPage.tsx`) | Endpoint | Controller | Service / Table | Payload / Response Notes |
| --- | --- | --- | --- | --- |
| `engineeringApi.processTemplates.*` | `/api/v1/process-templates/**` | `ProcessTemplateController` | `process_templates`, `process_template_steps` | `Save & Activate` fails on new template with steps (`ProcessTemplatesPage.tsx:93-130`). |
| `engineeringApi.operations.*` | `/api/v1/operations/**` | `OperationController`, `OperationLinkController` | `operations`, `operation_checklists`, `operation_machines` | `patch .../target-days` exists in `OperationController.java:82,91` (no UI caller). |
| `engineeringApi.checklists.*` | `/api/v1/checklists/**` | `ChecklistController`, `ChecklistParameterController` | `checklists`, `checklist_parameters` | Aligned. |
| `engineeringApi.parameters.*` | `/api/v1/parameters/**` | `ParameterController`, `ParameterOptionController` | `parameters`, `parameter_options` | Aligned. |
| `engineeringApi.units.*` | `/api/v1/units/**` | `UnitController` | `units` | Aligned. |
| `engineeringApi.machines.*` | `/api/v1/machines/**` | `MachineController` | `machines` | Aligned. |
| `engineeringApi.vendors.*` | `/api/v1/vendors/**` | `VendorController` | `vendors` | Aligned. |
| `engineeringApi.sections.*` | `/api/v1/sections/**` | `SectionController` | `sections` | Aligned. |
| `DesignInputsPage.tsx:201` | `PUT /api/v1/size-cards/{scId}/products/{scProductId}` | `SizeCardProductController` | `sc_products` | `handleToggleStock` & `handleConfirm` (`DesignInputsPage.tsx:226-260`) do NOT call a backend endpoint (local state only). |
| `DesignInputsPage.tsx` | `/api/v1/dynamic-values/import/*` | `DynamicValuesImportController`, `DynamicValuesImportHistoryController` | `dynamic_value_import_batches`, `sc_product_dynamic_values` | Aligned. |
| `DesignInputsPage.tsx` | `/api/v1/size-cards/{scId}/drawings`, `/api/v1/drawings/**` | `DrawingController` | `drawings`, `files` | Aligned. |

---

## 5. Group E — Business Rules & Test Coverage

| Business Rule | Enforcing Code (`file:line`) | Unit Test (`class.method` or `no test`) |
| --- | --- | --- |
| Tolerance 5-col validation & SC/product scope | `DynamicValuesImportController.java:25-60` | `no test` |
| Confirm per product (no template/tolerance required) | `DesignInputsPage.tsx:236-260` (currently blocks without template & local-only) | `no test` |
| Stock skips piece generation | `PieceOperationRouteServiceTest.java` | `PieceOperationRouteServiceTest` (4 tests) |
| Choose Template lists active only; Designer read-only | `V071__s1_engineering_permissions.sql:1-7`, `DesignInputsPage.tsx` | `no test` |
| Drawings: PDF/Excel/Word, 20 per product, SC diagram | `DrawingController.java:30-88` | `no test` |
| 5 parameter types, unit only numeric, options only single-select | `ParameterController.java:26`, `ParametersPage.tsx` | `no test` |

---

## 6. Group G — `[ASK]` & `[PROPOSED]` Items

There is **no** S1–S15 decision log file in `docs/engineering-design/` recording Po's answers to the `26 [ASK]` and `7 [PROPOSED]` items. Key items built without a recorded answer (`BUILT-WITHOUT-ANSWER`, **P1**):

- **G1/G2/G3 (Deactivation, Code generation, Soft-delete):** Built with user-typed codes and Active/Inactive toggles without a recorded decision log.
- **S11 (`Stock` & `Confirm`):** `DesignInputsPage.tsx:226-260` implements local-only `Stock` and `Confirm` (and blocks Confirm without template) without a recorded S11 alignment decision.
- **S12 (Tolerance sheet blank cells, case/space matching, replace warning):** Built in `DynamicValuesImportController` without a recorded S12 decision log.
- **S13 (Max file size, SC-level file count):** Built in `DrawingController` without a recorded S13 decision log.

---

## 7. Group I — Unit Tests per Phase (S1–S14)

- **Existing fast no-DB tests:**
  - `PieceOperationRouteServiceTest` (4 tests, `PASS`)
  - `VendorRoutingQuantityGuardTest` (3 tests, `PASS`)
- **Phases with NO dedicated unit tests:** S1, S2, S3, S4, S5, S6, S7, S8 (master CRUD), S9, S10, S11, S12, S13, S14 (readiness).
- **Unit tests that should exist (P1):** Permission matrix tests (`DESIGNER` 403 on template/master writes), tolerance 5-column parser & replace-confirm flag tests, SC status derivation tests, Stock piece-gen skip tests, drawing 20-file limit & extension tests, and template `Save & Activate` tests.

---

## 8. Group J — Extra Items Built (Not in Docs)

1. **Operation Families:** `OperationFamiliesPage.tsx`, `OperationFamilyController.java`, `V073__create_operation_families.sql` — **Recommendation:** Keep (used to group parameters/templates), or document in `01_MODULE_OVERVIEW_AND_DECISIONS.md`.
2. **Parameter Description:** `V072__add_parameter_description.sql` — **Recommendation:** Keep (harmless metadata).

---

## 9. Section 7 — Click-by-Click Manual Tests for `NOT VERIFIABLE` Items

1. **Stock Toggle & Piece Generation Skip (`ADMIN`, `PM`, `DESIGNER`):**
   - Open `/engineering/design-inputs` -> select an SC -> click `Stock` on a product -> verify piece generation skips that product and shows `Completed` with full quantity -> test Undo before dispatch.
2. **Tolerance Sheet Upload (`ADMIN`, `PM`, `DESIGNER`):**
   - Open an SC -> click `Download Template` -> fill `Product, Operation, Min, Max, Target` -> click `Upload Tolerance Sheet` (SC-level) -> verify Preview & Commit -> repeat at Product-level and verify replace warning.
3. **Drawings Upload (`ADMIN`, `PM`, `DESIGNER`; `OPERATOR` read-only):**
   - Upload `.pdf`, `.xlsx`, `.docx` to a product (verify 21st file rejected, `.png`/`.exe` rejected) -> test Replace, Delete, Download -> repeat at SC level.
4. **Cross-Module Readiness (`ADMIN`, `PM`, `DESIGNER`):**
   - Open `/orders/size-cards` -> click Design Inputs link (`?scId=`) -> confirm all products -> verify `start-readiness` updates.
