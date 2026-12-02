# Phase 18 — RM Size Card Intake Requirements Input

**Phase:** 18 (SC Intake from RM)  
**Date:** 2026-12-02  
**Status:** Requirements capture only (pending Phase 18 alignment & implementation).

---

## 1. Po's Requirements (`2026-12-02`)

1. **Core Intake Behavior:**
   - Read `SC` events from `rm_inbox_events` (populated by Phase 13 `RmInboxService`).
   - Create `purchase_orders`, `sc_headers`, and `sc_products` with `source = 'RM'`.
   - Split set products via the shared `SetProductSplitter` service (`"<part name> hm"` and `"<part name> lm"`, even split `total NOS / 2`).
   - Remain **idempotent** across repeated polls and inbox replays.

2. **Clash Rule (Manual / Excel vs. RM):**
   - If an RM Size Card number (`sc_number`) clashes with an existing `MANUAL` or `EXCEL` Size Card in `sc_headers`, **flag it for the PM to resolve** — **never merge silently**.

3. **Go-Live Rule (`BR-069`, `D-17`):**
   - New RM Size Cards after launch flow as a fresh start.
   - An in-progress RM Size Card moves over **only if the PM explicitly requests it**.

---

## 2. RM Size Card Entry Screen Reference

- **Header fields:** `SC number`, `manufactured product name`, `target qty`.
- **Item row fields:** `RM product master`, `part name`, `auto part number` (`PRD 001...`), `spec/grade`, `description`, `quantity per unit`, **`SET (x2)` checkbox**, and **total in `NOS`**.
- **RM Example:**
  - `target qty = 50`
  - `apg` item: `1 per unit` -> `50 NOS` (not a set -> `50` `apg`)
  - `srg` item: `1 per unit` with `SET (x2)` checked -> `100 NOS` -> `50 hm` + `50 lm`
  - Families such as `SRG`, `SPG`, `SD` are always sets. Production adds no quantity logic beyond the even split (`total NOS / 2`).

---

## 3. What Phase 13 Already Provides vs. Missing `SET` Flag

- **Existing Phase 13 contract (`SizeCardIntakeNotice` & `RmPayloadMapper`):**
  - `SizeCardIntakeNotice`: `rmScId`, `poNumber`, `sizeCardNo`, `customerCode`, `customerName`, `drawingNumber`, `revisionNumber`, `submittedAt`, `List<SizeCardIntakeItem> items`.
  - `SizeCardIntakeItem`: `rmItemId`, `partNumber`, `partName`, `productName`, `material`, `grade`, `size`, `quantity`.
  - `rm_inbox_events` (`V021`) stores both `normalized_payload` and `raw_payload` (90-day retention).
- **Missing fields (to check in Phase 18.1):**
  - Neither `SizeCardIntakeItem` nor `RmPayloadMapper` currently exposes a `SET (x2)` flag or multiplier. **Po will check RM separately; if missing in RM's API, RM will be changed later to expose it (not part of Phase 17).**
  - **Open question for Phase 18.1 (`products.is_extension`):** Can RM expose an `is_extension` / extension-product flag per item/product in its API so the Phase 18 RM mapper can populate `products.is_extension` automatically (in addition to the Admin/PM `PATCH /api/v1/products/{productId}/extension` endpoint added in Phase 17.7)?
