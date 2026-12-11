# Phase 34 — Vendor DC Flow: Owner Decisions (Po)

**Phase:** 34 (`Vendor tracking manual entry`, aligned with Phase 35 `Vendor tracking from RM`)  
**Date:** 2026-12-11  
**Status:** `Q34-1`–`Q34-9` **PENDING** (awaiting Po confirmation before `34.2` implementation)

---

### Q34-1. How is a DC linked to pieces when serials are tagged only at inward?
- **Finding:** Phase 19 generates piece serials at SC start; `D-05` / `AC-013` state piece serials are tagged to the vendor return at inward.
- **Options:**
  - **Option A (Recommended):** At DC creation/dispatch, record `(sc_id, sc_product_id, snapshot_step_id, vendor_id, dc_number, quantity_sent)` at the **product + step + quantity** level (no serials required at dispatch). At inward, the user selects up to `quantity_received` eligible piece serials (`piece_operations`), which sets `piece_operations.vendor_dc_tracker_id` and calls `VendorReturnQcPort.markReturned(...)`.
  - **Option B:** Require selecting exact piece serials at DC dispatch time as well.
- **Consequences:** Option A matches `D-05` / `AC-013` (*"pieces are tagged to the return at inward"*) and works seamlessly with RM DCs (which carry product + quantity, not serial numbers). Option B forces manual serial selection twice and breaks RM-originated DCs.
- **Recommendation:** **Option A**.
- **Status:** `PENDING`

---

### Q34-2. `VENDOR` operation status while physically at the vendor
- **Finding:** `V017` / `V035` have no `AT_VENDOR` status; `Q26-14` keeps `VENDOR` steps in `PENDING` until returned.
- **Options:**
  - **Option A (Recommended):** Keep `piece_operations.status = 'PENDING'` (no new `AT_VENDOR` enum value) while at the vendor; derive "at vendor" from open `vendor_dc_trackers` (`quantity_sent - quantity_received`) or an optional `dispatched_dc_tracker_id` / tracker link, and transition `PENDING -> QC_PENDING` at inward tagging.
  - **Option B:** Add `AT_VENDOR` to `piece_operations.status` (`V039` + `PieceOperationStatus`).
- **Consequences:** Option A avoids changing `chk_piece_operations_status`, `PieceOperationStatus`, and all 12+ existing `PENDING`-based queries (worklists, `findNextPendingOperationsForPieces`, `VendorReturnQcService` which requires `PENDING`, and Phase 27 manual fallback). Option B requires updating `VendorReturnQcService`, `QcExecutionService`, `PieceOperationSqlAuditTests`, and `EnumToDatabaseTests`.
- **Recommendation:** **Option A** (keep `PENDING`, track dispatch/at-vendor via `vendor_dc_trackers`).
- **Status:** `PENDING`

---

### Q34-3. Partial inward (`PARTIAL`): which pieces count as returned & who picks serials
- **Options:**
  - **Option A (Recommended):** On `PARTIAL` (`0 < quantity_received < quantity_sent`), the Production user (`VENDOR_RETURN_TAG`, or `PM` via `PLANNING_MANAGE`) picks the exact `quantity_received` piece serials that physically returned. Only those tagged pieces move `PENDING -> QC_PENDING`; the remaining `quantity_sent - quantity_received` quantity stays open at the vendor (`BR-043`) until a subsequent inward updates `quantity_received`.
  - **Option B:** Auto-pick the lowest `serial_no` pieces without user selection.
- **Consequences:** Option A ensures physical serial traceability (`AC-013`) because vendors do not always return pieces in sequential serial order. Option B risks tagging the wrong physical serials for QC.
- **Recommendation:** **Option A**.
- **Status:** `PENDING`

---

### Q34-4. "Not inwarded" / DC closed short: what happens to remaining pieces?
- **Options:**
  - **Option A (Recommended):** Keep `NOT_RECEIVED` / `PARTIAL` DCs open for subsequent inward updates. Allow PM (`PLANNING_MANAGE` / `OPERATION_CONTROL`) to explicitly **close short** a DC with a mandatory reason (`> 10` chars) once no more pieces will return on that DC; remaining untagged `piece_operations` stay `PENDING` so they can be dispatched on a new DC (or bypassed/reworked via Phase 33/29).
  - **Option B:** Automatically scrap/fail remaining pieces when a DC is closed short.
- **Consequences:** Option A preserves piece traceability and lets PM decide whether to re-dispatch, bypass, or scrap. Option B destroys pieces without QC inspection.
- **Recommendation:** **Option A**.
- **Status:** `PENDING`

---

### Q34-5. Returned piece completing a non-next `PENDING` operation (`D-05`)
- **Finding:** `D-05` states *"A returned piece may complete any pending operation (usually the next); in-house operations stay sequential."* `VendorReturnQcService` currently allows any `PENDING` `VENDOR` op, while `findNextPendingOperationsForPieces` advances sequentially on `PASSED`.
- **Options:**
  - **Option A (Recommended):** Allow tagging & QC on any `PENDING` `VENDOR` operation of the piece (matching `D-05` and `VendorReturnQcService`), **except** when `pieces.status` is terminal (`COMPLETED`/`SCRAPPED`/`CANCELLED`/`REJECTED`) or blocked (`ON_HOLD_QC_FAILED`, `AWAITING_REPLACEMENT_RELEASE`, `IN_PRODUCTION_EXTRA_PROCESS`, `IN_PRODUCTION_REWORK`). On `PASSED` of a non-next `VENDOR` op, existing `findNextPendingOperationsForPieces` continues to ready the earliest `PENDING` `IN_HOUSE`/`QC` step whose predecessors are resolved (leaving earlier uncompleted `IN_HOUSE` steps sequential).
  - **Option B:** Restrict tagging strictly to the piece's immediate next `PENDING` step.
- **Consequences:** Option A honors `D-05` literally without breaking sequential `IN_HOUSE` execution. Option B would block legitimate out-of-order vendor processing.
- **Recommendation:** **Option A**.
- **Status:** `PENDING`

---

### Q34-6. Manual DC entry while RM integration is off (Phase 34 scope)
- **Options:**
  - **Option A (Recommended):** Support full manual DC creation + inward update (`NOT_RECEIVED` / `PARTIAL` / `RECEIVED`) in Phase 34 (`source = 'MANUAL'`), with the same validation (`quantity_sent > 0`, `0 <= quantity_received <= quantity_sent`, active SC, active vendor, `VENDOR` step) and `Idempotency-Key`, mirroring the PM material-issued manual fallback (Phase 22).
  - **Option B:** Only allow Phase 27's `vendor_dc_tracker_id = NULL` manual QC fallback without creating `vendor_dc_trackers`.
- **Consequences:** Option A delivers Phase 34's explicit roadmap scope (*"Vendor tracking manual entry"*) and preserves DC number + vendor + quantity traceability even when RM is down. Option B leaves `vendor_dc_trackers` empty when RM is off.
- **Recommendation:** **Option A**.
- **Status:** `PENDING`

---

### Q34-7. Permissions (who creates/inwards DCs, who tags serials, who sees alerts)
- **Options:**
  - **Option A (Recommended):** Reuse existing seeded permissions in `PermissionCatalog`:
    - Create/update/close-short manual DC: `PM` (`PLANNING_MANAGE` or `VENDOR_TRACKING_VIEW`? Recommend **`PLANNING_MANAGE`** for PM writes, or `VENDOR_RETURN_TAG` for inward/tag!). Specifically: `VENDOR_RETURN_TAG` (`OPERATOR`, plus `PM` via `PLANNING_MANAGE` or grant `VENDOR_RETURN_TAG` to `PM`/`QC` if needed) for tagging returned pieces & recording inward; `PLANNING_MANAGE` for closing short; `VENDOR_TRACKING_VIEW` (`PM`, `DESIGNER`, `MANAGEMENT`) + `VENDOR_RETURN_TAG` / `VENDOR_RETURN_INSPECT` for reading DC status/alerts.
  - **Option B:** Add new permissions in `V039` (e.g., `VENDOR_DC_MANAGE`).
- **Consequences:** Option A reuses `V014`-seeded permissions (`VENDOR_RETURN_TAG`, `VENDOR_TRACKING_VIEW`, `PLANNING_MANAGE`) with zero role-matrix drift unless Po wants `PM` or `QC` to also hold `VENDOR_RETURN_TAG`.
- **Recommendation:** **Option A** (confirm whether `PM` and/or `QC` should also be granted `VENDOR_RETURN_TAG` in `V039`, or only `OPERATOR` + `PM`).
- **Status:** `PENDING`

---

### Q34-8. `Q33-15` revisit (reopen `VENDOR` step) & Phase 33 open-DC bypass guard
- **Options:**
  - **Option A (Recommended):**
    1. Keep `VENDOR` reopen blocked (`422`) in v1 (reopening an already-inwarded/QC-passed vendor step requires physical re-dispatch, which is a new `EXTRA_PROCESS` or `RETURN` exception).
    2. Add a Phase 33 bypass guard: block `BYPASS` (`409 Conflict`) if the `VENDOR` `piece_operations` row already has `vendor_dc_tracker_id IS NOT NULL` (piece is on/returned from a DC).
  - **Option B:** Allow bypassing or reopening `VENDOR` steps even with an attached DC.
- **Consequences:** Option A prevents orphaning physical pieces tracked on DCs. Option B creates mismatches between `vendor_dc_trackers` and `piece_operations`.
- **Recommendation:** **Option A**.
- **Status:** `PENDING`

---

### Q34-9. Capacity guard across DCs for the same `(sc_product_id, snapshot_step_id)`
- **Options:**
  - **Option A (Recommended):** Enforce `SUM(quantity_sent)` across non-cancelled/open DCs for a `(sc_product_id, snapshot_step_id)` <= total eligible pieces (non-terminal pieces at that step), and `tagged_count <= quantity_received <= quantity_sent` per DC, preventing over-dispatching or over-tagging.
  - **Option B:** Allow arbitrary `quantity_sent` without checking piece count.
- **Consequences:** Option A catches manual entry typos immediately (`422`) and keeps `AC-013` counts consistent.
- **Recommendation:** **Option A**.
- **Status:** `PENDING`
