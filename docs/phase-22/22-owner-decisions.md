# Phase 22 — Owner Decisions (Po)

**Phase:** 22 (Material-Issued Gate)  
**Date:** 2026-12-07  
**Status:** `Q22-1`–`Q22-6` **OPEN** (awaiting Po confirmation before `22.2`).

---

## Open Questions (`Q22-1` – `Q22-6`)

### `Q22-1` — Source of truth for "material issued"
- **Option A (Recommended):** Both RM polling/sync (`GET /api/material-issues` / `GET /api/integration/sc`) AND manual PM/Admin override (`MATERIAL_ISSUED_SET_MANUAL`).
  - *Consequences:* Matches `BR-021` & `AC-006`; shop floor is never blocked if RM is offline or delayed.
- **Option B:** RM polling only (no manual override).
  - *Consequences:* Contradicts `BR-021` and leaves `MATERIAL_ISSUED_SET_MANUAL` unused; blocks shop floor if RM is down.
- **Option C:** Manual PM/Admin toggle only (ignore RM issue status).
  - *Consequences:* Contradicts `FR-009` / `BR-022` and adds manual work for PMs.

### `Q22-2` — Full vs. partial material issue behavior
- **Option A (Recommended):** Require full issue (`totalIssuedQty >= requestedQty`) to auto-unblock all pieces of the product; partial issue (`0 < totalIssuedQty < requestedQty`) marks `material_status = 'PARTIAL'` and leaves pieces in `AWAITING_MATERIAL` unless PM/Admin manually overrides.
  - *Consequences:* Prevents starting a full batch when only a fraction of steel is issued, while allowing PM/Admin override for urgent partial runs.
- **Option B:** Any issue (`totalIssuedQty > 0`) auto-unblocks all pieces of the product (matching Phase 13/18.1 `issued = totalIssuedQty > 0`).
  - *Consequences:* Allows operators to start machining immediately on first issue, but risks running out of stock mid-batch.
- **Option C:** Proportional per-piece unblocking (unblock `floor(totalIssuedQty)` pieces).
  - *Consequences:* Contradicts Phase 2 per-product `material_ready` design and complicates set/replacement tracking.

### `Q22-3` — Who may manually override and reason rules
- **Option A (Recommended):** `PM` and `ADMIN` (via `MATERIAL_ISSUED_SET_MANUAL` in `V014`), mandatory reason (`>= 10` chars), `Idempotency-Key`, audited.
  - *Consequences:* Matches `V014` permission seeding and `SizeCardService.cancel` reason convention.
- **Option B:** `PM` only.
  - *Consequences:* Requires removing `MATERIAL_ISSUED_SET_MANUAL` from `ADMIN` in `V014`.
- **Option C:** `ADMIN` only.
  - *Consequences:* Blocks PMs from unblocking urgent shop-floor work without IT intervention.

### `Q22-4` — Material un-issued or RM status reversal after pieces unblock
- **Option A (Recommended):** Once pieces are unblocked (`IN_PRODUCTION`), `material_ready` is never auto-reverted; if RM later reports reduced/zero qty, log an audit entry and alert PM.
  - *Consequences:* Protects in-progress machining and measurements; PM handles physical exceptions.
- **Option B:** Auto-revert unstarted `IN_PRODUCTION` pieces (op 1 still `READY`) back to `AWAITING_MATERIAL`.
  - *Consequences:* Can surprise operators who already have the piece on their worklist.
- **Option C:** Immediately block all pieces regardless of operation state.
  - *Consequences:* Disruptive to active machining.

### `Q22-5` — Phase 19 carry-over (material marked issued before `startProduction`)
- **Option A (Recommended):** `SizeCardService.startProduction` checks `sc_products.material_ready` inside the same transaction and immediately applies `T03` (pieces start in `IN_PRODUCTION`, operation 1 `READY`).
  - *Consequences:* Zero manual re-trigger needed; resolves Phase 19 carry-over cleanly.
- **Option B:** Always generate in `AWAITING_MATERIAL` and wait for the next polling cycle or manual re-trigger.
  - *Consequences:* Leaves ready pieces unnecessarily blocked after `startProduction`.

### `Q22-6` — Notification to PM when material becomes ready
- **Option A (Recommended):** Create an in-app notification and emit an SSE event to PM when `T03` unlocks pieces.
  - *Consequences:* Gives PM immediate visibility without polling.
- **Option B:** Read API / dashboard status only (no notification).
  - *Consequences:* PM must manually check Size Card status to know material arrived.
