# Phase 39 — Owner Decisions (`Q39-1` to `Q39-8`)

**Status:** All `DECIDED` by owner (Po) on 2026-12-14. Ready for Phase 39.2.

---

### `Q39-1` — Figures per Role — **DECIDED: Option A**
- **Decision:** `ADMIN`, `PM`, `MANAGEMENT`: all 4 sections (Shop Floor, Vendor, Quality, SC Progress); `QC`: Quality + Shop Floor (`QC_PENDING`/`QC_IN_PROGRESS`) + Vendor returns awaiting QC; `OPERATOR`: own scheduled work count + own turnaround/load only; `DESIGNER`: SC Progress + Drawing/Tolerance readiness only.
- **Additional Rule:** Per-user module overrides must also apply.

### `Q39-2` — Exact Definition of "Near-Complete SCs" & "Active Piece" — **DECIDED**
- **Near-complete SC:** An SC not yet delivered (`sc_completion_summaries.lifecycle_stage <> 'DELIVERED'` / `delivered_at IS NULL`) where every unfinished piece has **2 or fewer unresolved operations** (`piece_operations.status NOT IN ('PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'SUPERSEDED', 'RESOLVED_BY_EXTRA', 'CANCELLED')`).
- **Active piece:** `pieces.status NOT IN ('COMPLETED', 'SCRAPPED', 'REJECTED', 'CANCELLED')` (verified against `V036:8-20`).

### `Q39-3` — Date Filters — **DECIDED: Option A (refined)**
- **Decision:** Current-status figures have **no date filter**. Date filters (`fromDate`, `toDate`) apply **only to event history**, using **IST (`Asia/Kolkata`) day boundaries** converted to UTC for querying.
- **RM Vendor DCs:** Use `vendor_dc_trackers.rm_created_at` (`V040:44`), falling back to `vendor_dc_trackers.created_at` (`V010:20`).

### `Q39-4` — Drill-Down Depth — **DECIDED: Option A (refined)**
- **Decision:** Two-level drill-down (`Summary Card -> Filtered List -> Piece List`, reusing `PieceReadService`), with **`scId` and `productId` filters on both lists**.

### `Q39-5` — Data Freshness & Caching (No Redis) — **DECIDED: Option A (refined)**
- **Decision:** Short-TTL Caffeine in-memory cache (`30s`–`60s`) with `?refresh=true` bypass for `PM`/`ADMIN`. **No caching for `OPERATOR`**. Any user- or section-scoped result must include `userId` in the cache key.

### `Q39-6` — Permissions — **DECIDED**
- **Decision:** Add one new permission: `DASHBOARD_VIEW`. Register it in `PermissionCatalog.java` and seed it in the next Flyway migration when `39.2` is built. Data scope is still enforced in the service layer.

### `Q39-7` — Backend Only or Backend + UI — **DECIDED: Option A**
- **Decision:** **Backend only** in Phase 39 (UI in Phase 43, API wiring in Phase 44).

### `Q39-8` — Operator Dashboard Scope — **DECIDED: Option A**
- **Decision:** Operators see only scheduled work using statuses that exist for scheduled work after `V054`: `scheduled_operator_id = currentUserId AND status IN ('PENDING', 'OPENED')`, plus their own `daily_priority_entries`.

### `Q39-9` — Vendor Bucket & Shop Floor Statuses — **DECIDED**
- **Decision:** Vendor work is its own bucket, never counted as in-house `PENDING`. Use the effective route per piece operation. Untagged DC quantity (`quantity_sent` minus tagged, open DCs) is counted by quantity. A vendor step with no DC is `"awaiting DC"`. Shop floor statuses are the real `CHECK` values only (no `IN_PROGRESS`).

### `Q39-10` — Near-Complete SC Preconditions — **DECIDED**
- **Decision:** A near-complete SC must have pieces generated, not be cancelled, and have at least one unfinished piece.

### `Q39-11` — Designer Readiness Scope — **DECIDED**
- **Decision:** Designer drawing/tolerance/template readiness is built in `39.6`.

### `Q39-12` — Common Filters — **DECIDED**
- **Decision:** Common filters include `poId` and `sectionId`. No department filter.

### `Q39-16` — Vendor Dashboard (`39.4`) — **DECIDED**
- **Decision:** Quantity at vendor = `quantity_sent - tagged` (open DCs only, `VendorDcStatus.OPEN_STATES`) by vendor, DC, SC, product, and operation. Include partial returns, capacity conflicts, returns awaiting QC (`VENDOR`-route operations with a DC in `QC_PENDING` or `QC_IN_PROGRESS`), and vendor attention items. `QC` role gets only returns awaiting QC. No vendor dates.

### `Q39-17` — Quality Dashboard (`39.5`) — **DECIDED**
- **Decision:** Out-of-tolerance = distinct `piece_operation_id` with any `FAIL` in `SUBMITTED` `operator_values` or in `measurement_values`, counted once. Decisions waiting = `qc_exceptions` `OPEN` (no date filter). Rejections and rework/extra process from `pm_dispositions` by `decided_at` (`REJECT_AND_RESTART`, `RETURN`, `EXTRA_PROCESS`). History figures use IST date filters.

### `Q39-18` — SC Progress (`39.6`) — **DECIDED**
- **Decision:** Completion % per SC and product = resolved operations (`PASSED`, `CONCESSION_ACCEPTED`, `BYPASSED`, `RESOLVED_BY_EXTRA`) / all operations except `SUPERSEDED` and `CANCELLED`; exclude `SCRAPPED`, `REJECTED`, `CANCELLED` pieces. Near-complete per `Q39-2` and `Q39-10`. Packed = `sc_products.packed_at`; delivered = `sc_completion_summaries.delivered_at`.

### `Q39-19` — Designer Readiness (`39.6`) — **DECIDED**
- **Decision:** Products on open SCs missing a template, drawing, or tolerance import, as three counts with lists. `DESIGNER` sees progress and readiness.

### `Q39-20` — Pagination & Common Rules (`39.4`–`39.6`) — **DECIDED**
- **Decision:** Lists are paginated (default `50`, max `200`) and support `scId` and `productId`. Scope follows `Q39-1` and module overrides. Current-state figures have no date filter. Fixed number of queries. No cache yet.

### `Q39-13` — Active Piece Bucket Precedence — **DECIDED**
- **Decision:** One bucket per active piece, in this order:
  - a) piece status `AWAITING_MATERIAL`, `AWAITING_REPLACEMENT_RELEASE`, or `ON_HOLD_QC_FAILED`
  - b) its operation in `OPENED`, `QC_PENDING`, or `QC_IN_PROGRESS`
  - c) otherwise its lowest `step_order` unresolved operation
  - d) no operations yet: `NOT_STARTED`

### `Q39-14` — Vendor-Route Step Split & Conflict Flag — **DECIDED**
- **Decision:** For a vendor-route step: `AT_VENDOR = min(untagged open-DC quantity, pieces at that sc_product step)`; the remainder is `AWAITING_DC`. Show a capacity conflict flag if DC quantity exceeds eligible pieces.

### `Q39-15` — Machine Load & Turnaround — **DECIDED**
- **Decision:** Machine load uses `scheduled_machine_id`, else `machine_id`, for `PENDING` and `OPENED`. Turnaround = `scheduled_at` to latest `submitted_at` per piece operation; date filters apply to `submitted_at`.
