# Phase 17 — Owner Decisions (Po)

**Phase:** 17 (Set Products & Dynamic Interval Values Excel Import — *SC/PO/Product Excel import dropped 2026-12-02*)  
**Date:** 2026-12-02  
**Status:** Executed & Closed (`17.1`–`17.6`, `V025`, `MASTER_PHASE_LIST.md` marked `DONE`).

> **Scope Update (2026-12-02):** Per Po's updated requirement (*"users won't import any SC, PO, or product via Excel; they import only dynamic interval values for that product and SC"*), SC/PO/Product Excel import was **dropped** in `17.3`. `SetProductSplitter`, `8 -> 16` cap, and additive manual `set` flag from `17.2` were kept; `17.3`–`17.6` delivered the 6-column Dynamic Interval Values `.xlsx` import; Phase 21 retains Designer verification, PM approval, revisions, and PDF/R2 drawings. See `docs/phase-17/17.6-phase-17-gate-report.md` for the full `17.3`–`17.5` decisions table.

---

## 1. Accepted by Po (`2026-12-02`)

1. **Phase 17 Excel Import Scope:**
   - Excel import of Size Cards (POs, Size Cards, products) in the Production app (`.xlsx` only, max **2 MB**, max **1,000 rows**).
   - One row per product: `PO Number`, `Size Card Number`, `Product Name`, `Quantity`, optional `Set` (`Y`/`N`). Multiple POs per file allowed.
   - System validates, shows a preview, and after user confirmation creates records through Phase 16 intake rules with `source = 'EXCEL'`.
   - Each Size Card is **all-or-nothing**: valid Size Cards are imported; failed Size Cards are reported with row-level errors.
   - Unmatched product names are listed in the preview and confirmed **once** for the whole file.
   - An existing `ACTIVE` PO gets new Size Cards added; an existing Size Card number is **rejected and never updated**.
   - No template column (Designer selects templates in the app afterwards).
   - Permission: `SC_MANUAL_EXCEL_INTAKE` (`ADMIN`, `PM`, `DESIGNER`).
   - Uploaded file is **not stored** (Cloudflare R2 is not created yet); the import record keeps the summary and per-row results.

2. **Set Products (`hm` / `lm` Split):**
   - Every set item is split into two individually tracked products named `"<part name> hm"` (`hm` = high master) and `"<part name> lm"` (`lm` = low master).
   - Names stay unique; operations are identical for both; each half has its own template selection, its own pieces, and its own dynamic values.
   - Quantities are split evenly (`total NOS / 2` for each half; odd total is rejected). Production adds no quantity logic beyond the even split.

3. **Shared `SetProductSplitter` Across All Three Intake Channels:**
   - Applies identically in manual entry (Phase 16 create-Size-Card and add-product requests get an optional additive `set` flag), Excel import (optional `Set` column), and RM intake (Phase 18). One shared `SetProductSplitter` service is used by all three.

4. **Product Cap Increase (`8` → `16`):**
   - `IntakeConstraints.MAX_PRODUCTS_PER_SIZE_CARD` changes from `8` to `16` (so 8 RM lines that are all sets still fit).
   - The `150` quantity limit applies **per product** (i.e. per half).

---

## 2. Pending Po Confirmation

- **[PENDING PO CONFIRMATION] Quantity convention for `Set = Yes` in manual and Excel entry:**
  > In manual and Excel entry, when `Set = Yes`, is the entered `Quantity` the **total NOS** exactly as RM shows it (`20` for 10 sets -> `10 hm` + `10 lm`), rather than the number of sets (`10`)?

---

## 3. Decisions to Be Taken from `17.1-alignment-report.md` (§15)

| # | Topic | Question for Po | Report Recommendation |
|---|---|---|---|
| **D17-1** | `Set = Yes` quantity convention | Confirm total NOS (`20` -> `10 hm` + `10 lm`, odd rejected) vs. number of sets. | Total NOS (matches RM). |
| **D17-2** | Name already ending in `hm`/`lm` with `Set = Y` | Reject or append suffix? | Reject with `422` to prevent `"<name> hm hm"`. |
| **D17-3** | Preview-to-commit carry-over | Stored preview token (`import_batches`, 30-min expiry + DB re-validation at commit) vs. re-uploading `.xlsx` on commit? | Stored preview token (`importBatchId`) + `Idempotency-Key`. |
| **D17-4** | Formulas & hidden rows in `.xlsx` | Fail affected rows or evaluate/include? | Fail affected rows (never evaluate formulas). |
| **D17-5** | Import history/detail permission | `SC_MANUAL_EXCEL_INTAKE` (`ADMIN`, `PM`, `DESIGNER`) vs. `SC_STATUS_VIEW` (all 6 roles)? | `SC_MANUAL_EXCEL_INTAKE`. |
