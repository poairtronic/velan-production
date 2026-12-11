# Phase 34 — Vendor DC Flow: Owner Decisions (Po)

**Phase:** 34 (`Vendor tracking manual entry`, aligned with Phase 35 `Vendor tracking from RM`)  
**Date:** 2026-12-11  
**Status:** `Q34-1`–`Q34-16` **DECIDED** (Po confirmed on `2026-12-11`)

---

## Q34-1. How is a DC linked to pieces when serials are tagged only at inward?

- **Decision (`Option A`):** DC is linked at dispatch by `(sc_product_id, snapshot_step_id of a VENDOR step, vendor_id, quantity_sent)`; piece serials are tagged only at inward.
- **Status:** `DECIDED` (2026-12-11)

## Q34-2. `VENDOR` operation status while physically at the vendor

- **Decision (`Option A`):** `VENDOR` `piece_operations` stay `PENDING` while at the vendor; at-vendor quantity equals outstanding quantity (`quantity_sent - tagged`).
- **Status:** `DECIDED` (2026-12-11)

## Q34-3. Partial inward (`PARTIAL`): which pieces count as returned & who picks serials

- **Decision (`Option A`):** On partial inward, `QC`/`PM` picks exactly the serials returned (`tagged <= quantity_received <= quantity_sent`); remainder stays at the vendor.
- **Status:** `DECIDED` (2026-12-11)

## Q34-4. "Not inwarded" / DC closed short: what happens to remaining pieces?

- **Decision (`Option A`):** PM short-closes a DC (`SHORT_CLOSED`) with mandatory `reason.trim().length() > 10`; untagged operations stay `PENDING`.
- **Status:** `DECIDED` (2026-12-11)

## Q34-5. Returned piece completing a non-next `PENDING` operation (`D-05`)

- **Decision (`Option A`):** Tag/QC any `PENDING` `VENDOR` operation of a non-terminal, non-blocked piece; `IN_HOUSE` operations stay sequential.
- **Status:** `DECIDED` (2026-12-11)

## Q34-6. Manual DC entry while RM integration is off (Phase 34 scope)

- **Decision (`Option A`):** Full manual DC create + inward in Phase 34, with `source = 'MANUAL'`.
- **Status:** `DECIDED` (2026-12-11)

## Q34-7. Permissions (`CHANGED`)

- **Decision (`CHANGED`):** New permission **`VENDOR_DC_MANAGE`** granted to `PM` for DC create/short-close; **`VENDOR_RETURN_TAG`** granted to `QC` and `PM` in `V039` (in addition to `OPERATOR` in `V014`); **`VENDOR_TRACKING_VIEW`** granted to `QC` in `V039` (roles that see QC worklist); `ADMIN` via override.
- **Status:** `DECIDED` (2026-12-11)

## Q34-8. `Q33-15` revisit & Phase 33 quantity-based guards (`CHANGED`)

- **Decision (`CHANGED`):** `VENDOR` reopen stays `422`. Phase 33 guards are **quantity-based** per `(sc_product_id, VENDOR step)`, where `outstanding = SUM(quantity_sent - tagged)` over open DCs (`NOT_RECEIVED`/`OPEN`/`PARTIAL`):
  - Bypass is allowed only if untagged `PENDING` ops remaining after bypass `>= outstanding`, else `409 Conflict`.
  - Resequence or add at/before a `VENDOR` step with `outstanding > 0` -> `409 Conflict`.
- **Status:** `DECIDED` (2026-12-11)

## Q34-9. Capacity guard across DCs

- **Decision (`Option A`):** Create guard: `outstanding + new quantity_sent <= untagged PENDING VENDOR ops` of non-terminal pieces for that step; `quantity_received <= quantity_sent`.
- **Status:** `DECIDED` (2026-12-11)

## Q34-10. Out-of-order vendor op QC pass (`NEW`)

- **Decision (`NEW`):** QC pass of an out-of-order vendor op readies nothing; the next step becomes `READY` only when all earlier non-`SUPERSEDED` steps are resolved.
- **Status:** `DECIDED` (2026-12-11)

## Q34-11. Manual DC gate when RM `VENDOR_DC` feed is LIVE (`NEW`)

- **Decision (`NEW`):** Manual DC create is allowed only while the RM `VENDOR_DC` feed is not LIVE (`app.integration.rm.vendor-dc-live = false`); existing manual DCs stay; Phase 35 never touches `source = 'MANUAL'` rows.
- **Status:** `DECIDED` (2026-12-11)

## Q34-12. Size Card cancel cascade (`NEW`)

- **Decision (`NEW`):** Size Card cancel short-closes/cancels its open DCs (`status = 'CANCELLED'`, audited); pieces handled by the existing cascade.
- **Status:** `DECIDED` (2026-12-11)

## Q34-13. Revoke `VENDOR_RETURN_TAG` from `OPERATOR` (`NEW`)

- **Decision (`NEW`):** `V039` revokes `VENDOR_RETURN_TAG` from `OPERATOR` (`QC` + `PM` only). Confirmed no production code path requires `OPERATOR` to tag.
- **Status:** `DECIDED` (2026-12-11)

## Q34-14. Incremental inward (`NEW`)

- **Decision (`NEW`):** Inward is incremental: the pieces tagged in one call are the quantity received in that call (`quantity_received += pieceIds.size()`); status `PARTIAL` while `quantity_received < quantity_sent`, `RECEIVED` when equal. No received-but-untagged state.
- **Status:** `DECIDED` (2026-12-11)

## Q34-15. Untracked vendor-QC fallback capacity guard (`NEW`)

- **Decision (`NEW`):** Phase 27 untracked vendor-QC fallback (`vendor_dc_tracker_id IS NULL`) stays, but only if untagged `PENDING` ops of that `(sc_product_id, snapshot_step_id)` remaining after it `>= outstanding` on open DCs; else `409 Conflict` ("inward through the DC").
- **Status:** `DECIDED` (2026-12-11)

## Q34-16. Capacity drift visibility & resolution (`NEW`)

- **Decision (`NEW`):** Capacity drift (`outstanding > eligible` for a `sc_product_id` + `VENDOR` step) is not blocked at the source (hold/reject/rework); it is shown as `CAPACITY_CONFLICT` on the read side and in the PM vendor attention list; PM resolves by short-closing the DC.
- **Status:** `DECIDED` (2026-12-11)
