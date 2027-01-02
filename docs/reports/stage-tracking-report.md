# Stage Tracking Report — SC Stage & Piece Traceability

> **Scope:** Read-only audit of **SC Stage** (`/orders/sc-stage`) and **Piece Traceability** (`/orders/traceability`) in Velan Production. No code or data was changed.
> Every claim cites exact `file:line` evidence. Items not explicitly implemented or ambiguous in code are marked **UNCLEAR** with options.

---

## 1. Stage Dictionary

### 1A. SC Stage (`stage_status` & badges)

Source: `backend/src/main/java/com/velan/production/order/internal/infrastructure/JdbcScStageRepository.java:223-243`, `frontend/src/features/orders/ScStagePage.tsx:31-106`.

| Screen Label | DB / Computed Value | Colour | Meaning (1 line) | What Sets It | Who Acts Next | Level |
| --- | --- | --- | --- | --- | --- | --- |
| **Completed** / **Completed (Packed)** | `COMPLETED` | Green (`emerald`) | Piece finished all steps (adds `(Packed)` if `sc_products.packed_at IS NOT NULL`) | `p.status = 'COMPLETED'` or no remaining non-terminal `curr_op` | Dispatch / Admin | Piece count (grouped into rows) |
| **Waiting Hall** | `WAITING_HALL` | Yellow/Amber (`amber`) | Piece is ready to assign in Waiting Hall (no priority entry, no vendor mark) | `po.status IN ('WAITING','READY','PENDING')`, no `daily_priority_entry_id`, no `vendor_mark_id`, `p.status IN ('IN_PRODUCTION',...)` | PM (assign in Waiting Hall) | Piece count |
| **QC Pending** | `QC_PENDING` | Purple (`purple`) | Operator submitted; waiting for QC to claim/inspect | `curr.op_status = 'QC_PENDING'` | QC user | Piece count |
| **QC In Progress** | `QC_IN_PROGRESS` | Indigo (`indigo`) | QC user claimed and is inspecting | `curr.op_status = 'QC_IN_PROGRESS'` | QC user | Piece count |
| **In Progress** | `IN_PROGRESS` | Blue (`blue`) | Operator opened/started the operation | `curr.op_status IN ('OPENED','IN_PROGRESS')` | Operator | Piece count |
| **Scheduled** | `SCHEDULED` | Sky Blue (`sky`) | Piece is linked to a `daily_priority_entries` row (**does NOT check `is_released`!**) | `curr.daily_priority_entry_id IS NOT NULL` | Releaser (if unreleased) or Operator (if released) | Piece count |
| **QC Failed / Hold** | `QC_FAILED` | Red/Rose (`rose`) | Piece failed QC, is on hold, scrapped, rejected, or awaiting replacement release | `p.status IN ('ON_HOLD_QC_FAILED','SCRAPPED','REJECTED','AWAITING_REPLACEMENT_RELEASE')` | PM (Attention / RM for Rejection) | Piece count |
| **At Vendor** | `AT_VENDOR` | Orange (`orange`) | Piece's effective route is `VENDOR` (**even before a DC is created!**) | `curr.effective_route = 'VENDOR'` | PM / Vendor DC team | Piece count |
| **Waiting Material** | `WAITING_MATERIAL` | Yellow (`yellow`) | Piece/product is waiting for raw material issue | `p.status = 'AWAITING_MATERIAL'` or draft product with template + design confirmed + `material.status = 'NOT_ISSUED'` | Stores / PM | Piece count (or product `quantity` for drafts) |
| **Draft Intake** | `DRAFT_INTAKE` | Slate Grey (`slate`) | SC has no pieces yet (template/design pending, ready to start) or piece is `CANCELLED` | `draft_product_rows` or `p.status = 'CANCELLED'` | Designer / PM | Product `quantity` (draft) or piece count |

*KPI Card note (`ScStagePage.tsx:266-318`, `JdbcScStageRepository.java:421-434`):*

- **At QC** card combines `QC_PENDING` + `QC_IN_PROGRESS`.
- **Draft / Material** card combines `DRAFT_INTAKE` + `WAITING_MATERIAL` — **but clicking it filters `DRAFT_INTAKE` only** (see Gap #2).

### 1B. Piece Traceability (`sc`, `piece`, and `step` badges)

Source: `frontend/src/features/traceability/traceabilityUtils.ts:20-91`, `backend/src/main/java/com/velan/production/execution/traceability/JdbcPieceTraceabilityRepository.java:108-120, 173-195, 237-310`.

- **SC Status Badges** (`traceabilityUtils.ts:20-34`):
  - `ACTIVE` (Blue), `COMPLETED` (Emerald — computed in filter when all pieces are terminal, `JdbcPieceTraceabilityRepository.java:68-75`), `DRAFT_INTAKE` (Slate), `CANCELLED` (Rose), `ARCHIVED` (Amber).
- **Piece Status Badges** (`traceabilityUtils.ts:37-56`):
  - `COMPLETED` (Emerald) — all steps done.
  - `IN_PRODUCTION` (Blue) — normal active piece.
  - `IN_PRODUCTION_REWORK` / `IN_PRODUCTION_EXTRA_PROCESS` (Amber) — piece in rework or extra process.
  - `ON_HOLD_QC_FAILED` / `REJECTED` / `SCRAPPED` (Rose) — failed, rejected, or scrapped.
  - `AWAITING_MATERIAL` / `AWAITING_REPLACEMENT_RELEASE` (Yellow) — blocked on material or replacement release.
  - `CANCELLED` (Slate) — cancelled.
- **Step Status Badges** (`traceabilityUtils.ts:59-83`):
  - `PASSED` (Emerald), `CONCESSION_ACCEPTED` (Teal), `FAILED` / `SUPERSEDED` (Rose), `BYPASSED` (Orange), `RESOLVED_BY_EXTRA` (Amber), `OPENED` / `QC_IN_PROGRESS` (Sky Blue), `QC_PENDING` / `READY` / `WAITING` (Indigo), `CANCELLED` (Slate), `UPCOMING` / `PENDING` (Slate grey).

---

## 2. How to Read the Screens

### SC Stage (`/orders/sc-stage`)

- **Find an SC / product:** Search box matches `sc_number` or `product_name` (`JdbcScStageRepository.java:368-371`). Stage box matches `previous_stage` or `current_stage` (`:373-376`). Dropdowns filter `stageStatus` and `scStatus`.
- **Find a single piece:** Expand a row (`toggleExpand`, `ScStagePage.tsx:229`) to see the product stage pipeline and its `piece_refs` (serial numbers + piece statuses), or click **`View Trace →`** to jump to Piece Traceability.
- **Mixed stages on one product:** `grouped_rows` groups pieces by `(sc_product_id, previous_stage, current_stage, stage_status)` (`JdbcScStageRepository.java:378-380`). So if 1 product of qty 10 has pieces in 3 different stages, **SC Stage shows 3 separate rows** (e.g., qty 5, qty 3, qty 2) — **not** one averaged stage.
- **Columns:** `SC NUMBER`, `PRODUCT`, `QTY` (number of pieces in that stage group, or `product_total_qty` for drafts), `PREVIOUS STAGE`, `CURRENT STAGE` (adds `QC` suffix via `formatQcLabel`, `ScStageService.java:87-96`), `STATUS`, `STEPS` (`steps_completed / steps_total`), `MOVED / EDITED TIME` (IST).

### Piece Traceability (`/orders/traceability`)

- **4-level drill-down:**
  1. **SC List** (`/orders/traceability`): `SC Number`, `PO Number`, `Status`, `Source`, `Products`, `Pieces`, `Completed`, `Hold / Failed`, `Flagged Issues`, `Created (IST)`.
  2. **SC → Products** (`/orders/traceability/:scId`): Shows per-product `quantity`, `piece_count`, `completed_pieces`, `in_progress_pieces`, `failed_or_hold_pieces`, `scrapped_pieces`, `replacement_pieces`, `issue_count`.
  3. **Product → Pieces** (`/orders/traceability/:scId/products/:scProductId`): One row per piece with serial number, piece status, `current_step_name`, `current_op_status`, `completed_steps / total_steps`, and issue flags (`has_fail`, `has_oot`, `has_exception`, `has_rework`, `has_extra_or_adhoc`). Includes **Issues Only** checkbox.
  4. **Single Piece Trace** (`/orders/traceability/pieces/:pieceId`): Full step-by-step history with operator values, QC values, tolerances, rework cycles, exceptions, PM dispositions, and replacement links.

---

## 3. Lifecycle

| Case | Action & Who | DB Changes | SC Stage Display | Piece Traceability Display | Next Step |
| --- | --- | --- | --- | --- | --- |
| **a. RM received → Waiting Hall** | Material issued (`PM` / RM sync) | `sc_product_material.status = 'ISSUED'`, `pieces.status = 'IN_PRODUCTION'`, `piece_operations.status = 'READY'/'WAITING'` | `WAITING_HALL` (yellow), `Previous: Material Issued` | Piece `IN_PRODUCTION` (blue), step `READY`/`WAITING` (indigo) | PM assigns in Waiting Hall |
| **b. Assigned, NOT released** | Waiting Hall In-House assign (`PM`) | `daily_priority_entries` created with `status='ACTIVE', is_released=FALSE`; `po.daily_priority_entry_id` set | **Shows `SCHEDULED` (sky blue)** — *does NOT distinguish unreleased!* (Gap #1) | Piece `IN_PRODUCTION`, step `READY` (no unreleased label) | Releaser releases in **Assign Work** |
| **c. Released (future / today / pulled back / reassigned / carried forward)** | **Assign Work** (`WORK_RELEASE` user) | Release sets `is_released=TRUE, priority_date=<date>`; pull-back flips `is_released=FALSE`; reassign updates `operator_id` keeping `is_released=TRUE` | **All show `SCHEDULED`** (no difference between future, today, pulled-back, or unreleased!) | Piece `IN_PRODUCTION` / step `READY` (unchanged) | Operator opens on/after release date |
| **d. Operator draft → saved/submitted** | Operator opens, saves draft, submits (`OPERATOR`) | Open sets `po.status='OPENED'`; draft saves rows in `operator_values`; submit sets `po.status='QC_PENDING'` | Open: `IN_PROGRESS` (blue). Submit: `QC_PENDING` (purple) | Open: `OPENED` (sky blue). Submit: `QC_PENDING` (indigo) | QC inspects |
| **e. QC pending → draft → pass / fail** | QC claims, inspects, decides (`QC`) | Claim: `po.status='QC_IN_PROGRESS'`. Pass: `po.status='PASSED'` (next step becomes ready). Fail: `po.status='FAILED'`, `p.status='ON_HOLD_QC_FAILED'` | Claim: `QC_IN_PROGRESS` (indigo). Pass: moves to next op (`WAITING_HALL`). Fail: `QC_FAILED` (red) | Step `PASSED` (green) or `FAILED` (red); piece `ON_HOLD_QC_FAILED` (red) | Next op (if pass) or PM Attention (if fail) |
| **f. Attention (extra op / return / reject & remake / accept as is)** | PM decides disposition (`PM`) | Extra op: `p.status='IN_PRODUCTION_EXTRA_PROCESS'`. Rework/return: `p.status='IN_PRODUCTION_REWORK'`. Concession: `po.status='CONCESSION_ACCEPTED'`. Reject/scrap: `p.status='REJECTED'`/`'SCRAPPED'`. Replacement: new piece with `is_replacement=TRUE` | Extra/rework: `WAITING_HALL`/`SCHEDULED` (when re-queued). Rejected/scrapped/awaiting replacement: **all `QC_FAILED` (red)** (Gap #4) | Extra/rework: amber piece badge. Concession: teal step. Reject/scrap: rose badge. Replacement flagged with `is_replacement=TRUE` | Re-run / replace / complete |
| **g. Vendor flow** | Marked → DC needed → DC created → at vendor → partial/full return → vendor QC → pass/fail → RM | `po.route_type='VENDOR'`, `vendor_mark_id` set, `vendor_dc_tracker_id` linked on DC, `vendor_qc_verdicts` recorded | **All marked/DC-needed/at-vendor pieces show `AT_VENDOR` (orange)** until `QC_PENDING`/`QC_IN_PROGRESS` (Gap #3) | Shows `vendorVerdict`, `vendorDiffersFromRm`, `reworkCycles` in piece detail (`traceabilityUtils.ts:106-107`) | Vendor return → QC verdict |
| **h. Last op → completed / packed / delivered** | Last op QC passes (`QC`), optional packing (`PM`/dispatch) | `p.status='COMPLETED'`; optional `sp.packed_at` timestamp | `COMPLETED` (green), or `Completed (Packed)` if `sp.packed_at IS NOT NULL` (`JdbcScStageRepository.java:203`) | Piece `COMPLETED` (green); SC filter shows `COMPLETED` when all pieces are terminal | Delivered / archived (**UNCLEAR** — see below) |

### UNCLEAR Items

1. **Delivered status:** No `DELIVERED` value exists in `pieces.status` or `SC Stage` (`JdbcScStageRepository.java:201-243`).
   - *Option A:* Keep `Completed` / `Completed (Packed)` as the final state in Velan Production (RM owns delivery).
   - *Option B:* Add a `DELIVERED` status/timestamp synced from RM.
2. **Pull-back & unreleased visibility on SC Stage:** Should `UNRELEASED` appear as its own stage badge separate from `SCHEDULED`?
   - *Option A (Recommended):* Add `ASSIGNED_UNRELEASED` stage status (slate/amber) when `d.is_released = FALSE`, and keep `SCHEDULED` only when `d.is_released = TRUE`.
   - *Option B:* Keep both grouped under `SCHEDULED` with a small `(Unreleased)` label suffix.

---

## 4. Worked Example (1 Product, Qty 10)

Scenario: Product `Valve Body` (qty **10**), Steps: `1. Turning (IN_HOUSE)` → `2. Coating (VENDOR)` → `3. Final QC (QC)`.

| Step | Event | SC Stage Rows (sum = 10) | Piece Traceability Product Summary | Sum |
| --- | --- | --- | --- | --- |
| 1 | Material issued, all 10 in Waiting Hall | `WAITING_HALL`: 10 | `piece_count=10`, `in_progress=10` | **10** |
| 2 | PM assigns 4 to Operator (NOT released), marks 3 to Vendor, leaves 3 in Waiting Hall | `SCHEDULED`: 4 *(actually unreleased!)*, `AT_VENDOR`: 3 *(no DC yet!)*, `WAITING_HALL`: 3 | `piece_count=10`, `in_progress=10` | **10** |
| 3 | Releaser releases 4 to Operator for today; Operator opens 2 | `IN_PROGRESS`: 2, `SCHEDULED`: 2, `AT_VENDOR`: 3, `WAITING_HALL`: 3 | `piece_count=10`, `in_progress=10` | **10** |
| 4 | Operator submits 2 → QC inspects 1 (`PASS`) and 1 (`FAIL`) | `COMPLETED`/`WAITING_HALL` (Step 2): 1, `QC_FAILED`: 1, `SCHEDULED`: 2, `AT_VENDOR`: 3, `WAITING_HALL`: 3 | `piece_count=10`, `in_progress=9`, `failed_or_hold=1` | **10** |
| 5 | PM **rejects** the 1 failed piece & releases **1 replacement piece** (`is_replacement=TRUE`) | `QC_FAILED` (Rejected): 1, `WAITING_HALL` (replacement): 1, plus 1+2+3+3 = **11 rows total** (10 active + 1 rejected) | `piece_count=11` (`quantity=10`, `replacement_pieces=1`, `failed_or_hold=1`) | **10 active + 1 rejected** |

*Note on replacements:* Order `quantity` stays `10`. Physical `pieces` grows to `11` (`10` good/active + `1` rejected/scrapped) because rejected pieces are never deleted — they stay traceable via `piece_replacement_lineage`.

---

## 5. Gaps (Ordered by Importance)

1. **[HIGH] Unreleased jobs appear as `SCHEDULED` on SC Stage (and have no label in Piece Traceability)**
   - **Evidence:** `JdbcScStageRepository.java:240` checks `WHEN curr.daily_priority_entry_id IS NOT NULL THEN 'SCHEDULED'` without checking `daily_priority_entries.is_released`.
   - **Recommended fix:** Left-join `daily_priority_entries` in `latest_ops` and expose `ASSIGNED_UNRELEASED` vs `SCHEDULED_FUTURE` vs `SCHEDULED` (released & ready today).

2. **[HIGH] SC Stage `"Draft / Material"` KPI card click drops `WAITING_MATERIAL` rows**
   - **Evidence:** Card sums `IN ('DRAFT_INTAKE','WAITING_MATERIAL')` (`JdbcScStageRepository.java:433`), but `ScStagePage.tsx:313` passes `key: 'DRAFT_INTAKE'` and `STAGE_STATUS_FILTER` (`JdbcScStageRepository.java:389`) only matches `'DRAFT_INTAKE'`.
   - **Recommended fix:** Add a `'DRAFT_OR_MATERIAL'` branch in `STAGE_STATUS_FILTER` (same pattern as `'AT_QC'` on line 388).

3. **[HIGH] SC Stage lumps all vendor sub-states into `AT_VENDOR`**
   - **Evidence:** `JdbcScStageRepository.java:232` returns `'AT_VENDOR'` for any `effective_route = 'VENDOR'`, including marked-without-DC and unrouted `o.kind = 'VENDOR'` pieces.
   - **Recommended fix:** Split using `vendor_mark_id` and `vendor_dc_tracker_id` (e.g., `Waiting Hall`, `Marked / DC Needed`, `At Vendor`, `Returned / QC Pending`).

4. **[MEDIUM] Terminal step status list differs between SC Stage and Piece Traceability**
   - **Evidence:** SC Stage includes `RESOLVED_BY_RETURN` and `COMPLETED` (`JdbcScStageRepository.java:79-82`), whereas Piece Traceability omits both (`JdbcPieceTraceabilityRepository.java:43, 237`).
   - **Recommended fix:** Share one canonical terminal-status constant set across both repositories.

5. **[MEDIUM] `AWAITING_REPLACEMENT_RELEASE` missing from Piece Traceability hold/failed counts**
   - **Evidence:** SC Stage counts it in `QC_FAILED` (`JdbcScStageRepository.java:226`), whereas Piece Traceability omits it from `failed_or_hold_pieces` (`JdbcPieceTraceabilityRepository.java:108, 178`).
   - **Recommended fix:** Include `AWAITING_REPLACEMENT_RELEASE` in `failed_or_hold_pieces` (or add a dedicated column).

6. **[LOW] Different "current step" tie-breaker between the two screens**
   - **Evidence:** SC Stage orders `FAILED` first then `step_order ASC` (`JdbcScStageRepository.java:113-116`); Piece Traceability tiers `OPENED`/`QC_IN_PROGRESS`/`FAILED` together (`JdbcPieceTraceabilityRepository.java:299-310`).
   - **Recommended fix:** Align both queries to use the same ordering rule.

7. **[LOW] `Completed (Packed)` uses product-level `sp.packed_at`**
   - **Evidence:** `JdbcScStageRepository.java:203` applies `sp.packed_at` to every `COMPLETED` piece of the product, even if packing is partial.
   - **Recommended fix:** Track `packed_at` per piece if partial packing is needed.
