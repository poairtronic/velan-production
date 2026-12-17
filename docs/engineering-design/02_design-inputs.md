# Page 1 — Design Inputs & Tolerance  (`/engineering/design-inputs`)

Owner role(s): ADMIN, PM, DESIGNER (only these see the page). This is the **Designer's workspace**: everything about design for each Size Card (SC) and its products in one place.

## AS-IS
- Frontend: static Stitch prototype `frontend/src/stitch/screens/design_inputs.ts:1-10`. No API calls. Hard-coded SC-0042 / PO-2026-0412, fake templates, toasts only.
- Prototype elements (all fake): scope selector, Download Template, .xlsx upload and preview, Commit Batch, Export Errors CSV, Import History, SC/Product selector, Template dropdown, "+ Add Tolerance", "Save & Complete SC Configuration", Drawings tab.
- Backend REAL (reuse where it fits, change where the new format requires):
  - `GET /api/v1/dynamic-values/import/template`, `POST .../import/preview`, `POST .../import/commit`, `GET /api/v1/dynamic-values/imports`, `GET .../imports/{id}/errors.csv` (`DynamicValuesImportController.java:25-60`, `DynamicValuesImportHistoryController.java:22-56`)
  - `POST/GET /api/v1/size-cards/{scId}/drawings`, `POST /api/v1/drawings/{id}/replace`, `DELETE /api/v1/drawings/{id}`, `GET /api/v1/drawings/{id}/content` (`DrawingController.java:30-88`)
  - `PUT /api/v1/size-cards/{scId}/products/{scProductId}` assigns a process template to a product (`SizeCardProductController.java:37`)
  - `GET /api/v1/size-cards/{scId}/start-readiness`
- Tables: `dynamic_value_import_batches`, `dynamic_value_import_rows`, `sc_product_dynamic_values`, `drawings`, `files`.
- Gap: no working UI for the Designer to choose a template per product.

## TO-BE

### Level 1 — SC list
- Shows **all SCs** with their details.
- Columns: SC number, PO number, customer/PO details already available from Size Card data, number of products, number of products confirmed, SC design status (derived), SC diagram present (yes/no), tolerance values loaded (yes/no).
- Search by SC / PO number. Filter by derived design status.
- Two buttons beside the list header [LOCKED]: **Upload Diagram** (SC-level CAD diagram) and **Upload Tolerance Sheet** (SC-level).
  - Because the list holds many SCs, these two buttons ask which SC (or are used after selecting a row). Exact interaction: [ASK].
- Click an SC line to open Level 2. Support deep link `?scId=` (used by the Size Card page).

### Level 2 — SC detail (its products)
- Header: SC details, derived SC design status, SC-level diagram (download/replace/delete), SC-level Upload Tolerance Sheet, Download Template.
- Products table, one row per product [LOCKED]. Each row has 3 buttons: **Choose Template**, **Upload Diagram**, **Upload Tolerance Sheet**. Plus **Stock** toggle and **Confirm** [LOCKED].
- Row columns: product name, quantity, chosen template (or "—"), tolerance count (operations with values), diagram count (max 20), status: `Pending` / `Confirmed` / `Stock`.
- Sub-products: [ASK] are sub-products shown nested under their product, and does each need its own template, tolerances and Confirm?
- Expanding a product (or a side panel) shows its template's operations in order, and the Min/Max/Target loaded for each operation (read-only view; changes only by sheet upload — manual "+ Add Tolerance" editing is [ASK]; default: not built).
- Tabs: **Products**, **Import History**, **Drawings** (SC-level and product-level).

### Choose Template [LOCKED]
- Opens a picker of **active** templates (name, code, number of steps, ordered operation names preview). Designer selects one.
- Optional: a product can stay without template (e.g. Stock product).
- Changing the template after tolerance values exist: [ASK] (values for operations not in the new template; keep, drop, or block).
- Changing the template after Confirm or after the SC started: [ASK].
- Backend: reuse `PUT /api/v1/size-cards/{scId}/products/{scProductId}`; allowed for ADMIN, PM, DESIGNER (they must not need `TEMPLATE_MANAGE`; use a design permission — name [ASK]).

### Stock (brought out) [LOCKED, details ASK]
- Toggle per product, by ADMIN, PM or DESIGNER.
- Effect: product skips piece generation, is shown as Completed with its full quantity, can be undone before dispatch.
- Stock and Template are mutually exclusive in the UI (marking Stock clears nothing silently: warn first). [PROPOSED]
- [ASK] at S11: how quantity is recorded, interaction with packing/dispatch/delivery, what "undo" does after dispatch started, how it shows on Size Card and Overview.

### Confirm [LOCKED]
- Per product. No template required, no tolerances required.
- On Confirm: product design status = Confirmed (who, when stored). Confirm of a product marks its DESIGN step complete (the "Save & Complete SC Configuration" button is **[REMOVE]**; do not keep an SC-level save).
- SC design status is derived: all products confirmed (or Stock) => Complete; some => In progress; none => Pending. Labels [PROPOSED].
- Reopen after Confirm: [ASK].
- Editing tolerances or drawings after Confirm: [ASK].

### Tolerance sheet (Excel) [LOCKED]
Columns, exactly, one header row:

| Product | Operation | Min | Max | Target |
|---|---|---|---|---|

Rules:
- Product name is unique, matches a product of the SC (case/space handling [ASK]).
- Operation name appears at most once per product; must match an operation in the product's chosen template.
- Min, Max, Target numeric. Rule check: Min ≤ Target ≤ Max [PROPOSED]. Blank cells allowed? [ASK].
- Product with no template yet: [ASK] (reject rows, or hold until a template is chosen).
- **Download Template** [PROPOSED]: an .xlsx with headers only, prefilled with Product and Operation rows for the SC's products from their chosen templates (empty Min/Max/Target).
- **Upload flow:** pick file -> **Preview** (valid rows count, error rows with row number and reason) -> **Commit** (disabled if there are blocking errors; whether valid rows can commit while others fail: [ASK]) -> toast + refresh.
- **SC-level upload:** applies to every product named in the sheet. Products not named are untouched.
- **Product-level upload [LOCKED]:** same format; only rows for that product accepted (other products => error row). Before commit, show a **warning**: "This replaces the existing tolerance values of <product>." The API commit must require an explicit confirm flag; without it, return a replace-summary (existing count) instead of writing.
- SC-level upload when values already exist for named products: replace with the same warning [PROPOSED].
- **Import History tab:** list of uploads (who, when, scope SC/product, rows ok/failed), **Export Errors (CSV)**.
- How the operator screen uses Min/Max/Target for an operation (no parameter column in the sheet): [ASK] at S12 alignment. Do not guess.
- Existing `sc_product_dynamic_values` schema may carry a parameter dimension from the old format. The agent must read the schema first and ask Po how to adapt it (migration; handling of existing rows).

### Drawings [LOCKED]
- **SC-level:** CAD diagram (one or more; count [ASK]). **Product-level:** each product up to 20 files.
- Allowed types: **PDF, Excel (.xls/.xlsx), Word (.doc/.docx)**. Max size [ASK]. Reference-only, nothing extracted.
- Actions: Upload, Replace, Delete, Download. Reject other types and over-limit uploads with a clear message.
- Reuse `DrawingController` endpoints; extend the allowed content types (current allowed types must be read first) and the 20-per-product limit check.

### Roles
- Page visible and all actions allowed for ADMIN, PM, DESIGNER. Other roles: no menu item, route guarded, API 403.

### States
Loading, empty (no SCs / no products), error with retry, upload progress, disabled buttons while a request is running.

## API changes expected (to be confirmed at the S11, S12 and S13 alignment parts)
- New: SC list summary endpoint (design status, counts); product design state endpoints (template, stock on/off, confirm, reopen if allowed); product-level tolerance import preview/commit with scope parameter and replace-confirm flag; template download with prefill.
- Changed: tolerance import parser and validation for the 5-column format; drawing type validation and per-product limit; `start-readiness` (product ready = confirmed or Stock; SC derived).
- Keep: import history, errors CSV, drawing content/replace/delete.

## [REMOVE]
"Save & Complete SC Configuration"; extension product flag/UI; scope selector with fake SC/PO values; checklist selection by the Designer; any parameter/unit column in tolerance upload.

## Acceptance (Po tests manually, as ADMIN, PM, DESIGNER; other roles blocked)
1. Page lists real SCs; opening one lists its real products.
2. Choose template for a product; it shows in the row and persists after refresh.
3. Download template; fill; upload at SC level; preview shows errors for wrong product/operation/Min>Max; commit loads values on the right product+operation.
4. Product-level upload shows the replace warning; cancelling changes nothing; confirming replaces.
5. Upload PDF, Word, Excel drawings to a product; 21st file rejected; other types rejected; download/replace/delete work. Same at SC level.
6. Confirm a product with no template and no tolerances works. Mark a product Stock: shows Completed with full quantity; undo works before dispatch.
7. SC status becomes Complete only when all products are confirmed or Stock.
8. Size Card page link opens the correct SC; readiness badge matches.
