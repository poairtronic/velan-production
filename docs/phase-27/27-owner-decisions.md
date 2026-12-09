# Phase 27 — Owner Decisions (Po)

**Phase:** 27 (QC Module — Remaining Items: Vendor QC, Return Hook Port, Claim Release, QC Independence, Worklist/Summary)  
**Date:** 2026-12-09  
**Status:** `Q27-1`–`Q27-8` **CONFIRMED** by Po (`27.2 Part A` clarifications `1A`–`6A` locked).  
**Status:** `Q27-1`–`Q27-9` **CONFIRMED** by Po (**Change 2026-12-09 (vendor QC flow)**).

---

## 1. Inherited Baseline from Phase 26 (`26-owner-decisions.md` & `26.6-phase-26-gate-report.md`)

| Baseline Item | Locked State | Reference |
| --- | --- | --- |
| QC storage & `V033` | Reuses `qc_inspections` (`CLAIMED_IN_PROGRESS`/`PASSED`/`FAILED`) and `measurement_values` (`DRAFT`/`SUBMITTED`, immutable on `SUBMITTED`); `piece_operations.qc_started_*` / `qc_decided_*` stamped. | `26-owner-decisions.md` `Q26-1`, `Q26-13`, `Q26-17`; `V033` |
| QC execution pattern | `open` -> `grid` -> `apply-to-all` -> file upload -> `review` -> `submit`, scoped by `(scProductId, snapshotStepId)`, `150`-piece cap, server-derived `PASS`/`FAIL` from dynamic numeric `[min, max]`, `STATIC` non-blocking. | `26-owner-decisions.md` `Q26-3`–`Q26-9`, `Q26-11`–`Q26-12`, `Q26-16` |
| `VENDOR` status after preceding pass | Preceding `PASSED` leaves next `VENDOR` step in `PENDING` (`QcExecutionService.java:1341-1344`). `QcExecutionService` currently blocks `VENDOR` in `open`, `grid`, `review`, `submit`. | `26-owner-decisions.md` `Q26-5`, `Q26-14`; `QcExecutionService.java:262, 442, 1021, 1480` |
| `QC`-kind execution | `QC`-kind operations (`OP60_QC`) open from `READY`, skip `operator_values` load in `getGrid`, and pass/fail via the same QC flow. | `26-owner-decisions.md` `Q26-19`; `QcExecutionService.java:265-270, 460` |
| `qc_exceptions` / rework / concession / bypass | Deferred to Phase 32 (`FAIL` -> `piece_operations = FAILED`, `pieces = ON_HOLD_QC_FAILED` only). | `26-owner-decisions.md` `Q26-3`, `Q26-4`; `26.6-phase-26-gate-report.md:108-111` |
| `V010` vendor schema | `vendors`, `vendor_dc_trackers` (`status IN ('RECEIVED', 'PARTIAL', 'NOT_RECEIVED')`), and `piece_operations.vendor_dc_tracker_id` already exist (`V009` has no vendor tables). | `V010__create_vendor_tables.sql:3-39`; `V009__create_qcexception_tables.sql:1-69` |

---

## 2. Confirmed Decisions (`Q27-1` – `Q27-8` & `27.2 Part A` Notes `1A`–`6A`)

| ID | Topic | Confirmed Decision | Status |
| --- | --- | --- | --- |
| **Q27-1** | Vendor return target status (`Scope A/B`) | **Option A + Manual route:** RM route `markReturned` moves `VENDOR` `PENDING -> QC_PENDING`; Manual route `open` moves `VENDOR` `PENDING -> QC_IN_PROGRESS` with no tracker (`vendor_dc_tracker_id IS NULL`) when piece is active (`IN_PRODUCTION`, `IN_PRODUCTION_REWORK`, `IN_PRODUCTION_EXTRA_PROCESS`) and previous op is `PASSED` (or step 1). Route derived from `vendor_dc_tracker_id` (`RM` vs `MANUAL`). | **CONFIRMED** |
| **Q27-2** | Return hook port contract (`Scope B`) | **Option A (`2A`):** Keep 4-arg `VendorReturnQcPort.markReturned(pieceOperationIds, source, actorId, occurredAt)`. Caller (Phases 34/35) sets `vendor_dc_tracker_id` first; fail with `BusinessRuleException` if `vendor_dc_tracker_id` is null or `vendor_dc_trackers.status` is not in `('RECEIVED', 'PARTIAL')`. | **CONFIRMED** |
| **Q27-3** | `BR-065` sequencing & `submitted_at` (`Scope A/B`) | **Option A (`3A`):** Out-of-order vendor completion allowed only via RM route; in-house steps stay strictly sequential. `markReturned` stamps `submitted_at = occurredAt`; `QcExecutionService.submit` stamps `submitted_at = COALESCE(submitted_at, now)` when a `VENDOR` operation reaches `PASSED` or `FAILED`. | **CONFIRMED** |
| **Q27-4** | QC worklist & summary enrichment (`Scope C/E`) | **Option A (`4A`, `6A`):** Include `VENDOR` (RM `QC_PENDING`/`QC_IN_PROGRESS` and eligible Manual `PENDING` with `vendor_dc_tracker_id IS NULL`, active piece, previous op `PASSED` or none) in `/worklists/qc` and `/qc/summary` SQL; add `operationKind`, `vendorDcTrackerId`, `dcNumber`, `vendorName`, `qcRoute` (`null` for `IN_HOUSE`/`QC`, `"RM"`/`"MANUAL"` for `VENDOR`), `qcStartedByName`, `qcStartedByInactive`, `inactiveClaimCount` with backward-compatible constructors. | **CONFIRMED** |
| **Q27-5** | QC claim release authority (`Scope C`) | **Option A (`5A`):** Dedicated `QcClaimReleaseService` scoped by `(scProductId, snapshotStepId)`, `1..150` `pieceOperationIds`, `Idempotency-Key` required, mandatory `reason.trim().length() > 10`. Self-release by `qc_started_by` or supervisor release (`PLANNING_MANAGE`) for any `QC_IN_PROGRESS` claim; `<= 6` repo SQL + `1` audit row. | **CONFIRMED** |
| **Q27-6** | Claim release state & draft cleanup (`Scope C`) | **Option A:** Delete `DRAFT` `measurement_values` of released piece operations, reset `qc_inspections` to `SCHEDULED`, clear `qc_started_by`/`qc_started_at`, and restore `READY` (`QC`), `QC_PENDING` (`IN_HOUSE` and RM-route `VENDOR`), or `PENDING` (`MANUAL`-route `VENDOR`). | **CONFIRMED** |
| **Q27-7** | QC independence (`Scope D`) | **Option A:** For `IN_HOUSE`, `actor.userId()` must not match `operator_values.submitted_by`; enforce at both `open` and `submit` with `422 BusinessRuleException` (no Admin bypass). Not applied to `VENDOR` or `QC`-kind. | **CONFIRMED** |
| **Q27-8** | Supervisor release permission (`Scope C`) | **Option A:** Reuse `PLANNING_MANAGE` (`PermissionService`) for releasing another user's `QC_IN_PROGRESS` claim; self-release allowed for `qc_started_by`. | **CONFIRMED** |
| **Branch** | `phase-27` workflow (`1A`) | Phase 27.2 Part A code and docs (`27.2-part-a-prompt.md`, updated `27-owner-decisions.md`) pushed to branch `phase-27`, leaving `main` untouched for later merge. | **CONFIRMED** |

## 2b. Confirmed Decisions (`Q27-1` – `Q27-9`) — Change 2026-12-09 (vendor QC flow)

| ID | Topic | Confirmed Decision | Status |
| --- | --- | --- | --- |
| **Q27-1** *(revised)* | Vendor QC two routes (`Scope A/B`) | Two routes onto the same single QC check sheet, no `V034`: **(1) RM route** (`VendorReturnQcPort.markReturned`: `PENDING -> QC_PENDING`), **(2) Manual fallback** (`open`: `PENDING -> QC_IN_PROGRESS` with `vendor_dc_tracker_id = NULL`). | **CONFIRMED** |
| **Q27-2** *(revised)* | `vendor_dc_tracker_id` / `BR-041` (`Scope A/B`) | `vendor_dc_tracker_id` (`RECEIVED` or `PARTIAL`) is required **only on the RM route** (`VendorReturnQcPort` and RM `open`/`submit`); manual fallback opens with `vendor_dc_tracker_id = NULL`. | **CONFIRMED** |
| **Q27-3** | `BR-065` sequencing & `submitted_at` (`Scope A/B`) | **Option A:** Out-of-order vendor completion allowed only via RM route; in-house steps stay sequential. `markReturned` stamps `submitted_at = occurredAt`; `submit` stamps `submitted_at = COALESCE(submitted_at, now)` on `VENDOR` `PASSED`/`FAILED`. | **CONFIRMED** |
| **Q27-4** | QC worklist & summary enrichment (`Scope C/E`) | **Option A:** Include `VENDOR` (RM `QC_PENDING`/`QC_IN_PROGRESS` and eligible Manual `PENDING` rows) in `/worklists/qc` and `/qc/summary`; add `operationKind`, `vendorDcTrackerId`, `dcNumber`, `vendorName`, `qcRoute` (`RM`/`MANUAL`/null), `qcStartedByName`, `qcStartedByInactive`, `inactiveClaimCount` with backward-compatible constructors. | **CONFIRMED** |
| **Q27-5** | QC claim release authority (`Scope C`) | **Option A:** Dedicated `QcClaimReleaseService` (`1..150` ops, `Idempotency-Key` required, `reason > 10` chars); self-release by `qc_started_by` or supervisor (`PLANNING_MANAGE`) for any `QC_IN_PROGRESS` claim. | **CONFIRMED** |
| **Q27-6** | Claim release state & draft cleanup (`Scope C`) | **Option A:** Delete `DRAFT` `measurement_values`, reset `qc_inspections` to `SCHEDULED`, clear `qc_started_*`, restore `READY` (`QC`), `QC_PENDING` (`IN_HOUSE` and RM `VENDOR`), or `PENDING` (Manual `VENDOR`). | **CONFIRMED** |
| **Q27-7** | QC independence (`Scope D`) | **Option A:** Enforce `QC user != operator submitter` on `IN_HOUSE` at both `open` and `submit` (`422 BusinessRuleException`, no Admin bypass); not applied to `VENDOR` or `QC`-kind. | **CONFIRMED** |
| **Q27-8** | Supervisor release permission (`Scope C`) | **Option A:** Reuse `PLANNING_MANAGE` (`PermissionService`) for releasing another user's `QC_IN_PROGRESS` claim. | **CONFIRMED** |
| **Q27-9** | Manual vendor open precondition (`Scope A`) | **Option A:** Manual route (`PENDING -> QC_IN_PROGRESS`, `vendor_dc_tracker_id = NULL`) is allowed **only** when the previous operation of that piece is `PASSED` (or no previous operation exists once the piece is active: `IN_PRODUCTION`, `IN_PRODUCTION_REWORK`, `IN_PRODUCTION_EXTRA_PROCESS`) and the Size Card is `ACTIVE`. | **CONFIRMED** |

---

## 3. Detailed Question Records (`Q27-1` – `Q27-8` Archive)

### Q27-1: Target `piece_operations.status` when a vendor-processed piece returns for QC (`Scope A / B`)
- **Finding:** Today, `QcExecutionService.java:1341-1344` leaves a downstream `VENDOR` operation in `PENDING` (`Q26-5`, `Q26-14 A`). Meanwhile, `QcExecutionService.open` (`lines 265-270`) opens `IN_HOUSE` from `QC_PENDING` and `QC`-kind from `READY`. In `JdbcWorklistRepository.java:374-378`, the PM section board counts `po.status = 'READY'` in `ready_cnt` (operator-ready) and `po.status = 'QC_PENDING'` in `qc_pending_cnt`. Also per `26-owner-decisions.md:45`, Material Gate (`T03`) sets step 1 (`node_type IN ('OPERATION','QC')`) to `READY`, which could affect a step-1 `VENDOR` operation before it has ever gone to a vendor. Per Phase 2 (`2.4-05:143`), inward confirmation unlocks internal QC directly (no `OPENED` / `operator_values` step, `BR-044`).
- **Options:**
  - **Option A (Recommended):** The return hook transitions `VENDOR` `piece_operations.status` from `PENDING` (or `READY` if step 1 was readied by Material Gate) to **`QC_PENDING`**, and `QcExecutionService.open` accepts `VENDOR` operations **only** in `QC_PENDING` (not `READY`).
  - **Option B:** The return hook transitions `VENDOR` `piece_operations.status` to `READY` (matching `QC`-kind in `Q26-19`), and `QcExecutionService.open` accepts `VENDOR` from `READY`.
  - **Option C:** Create a `V034` migration adding a dedicated `VENDOR_RETURNED` status to `piece_operations.status`.
- **Consequences:**
  - Option A requires no `V034` migration, aligns with PM board counts (`qc_pending_cnt` rather than `ready_cnt`), guarantees an unreturned step-1 `VENDOR` operation in `READY` cannot be opened in QC before vendor return, and lets `IN_HOUSE` and `VENDOR` share the uniform `QC_PENDING -> QC_IN_PROGRESS -> PASSED | FAILED` flow.
  - Option B mixes vendor-returned QC items into `READY` (`ready_cnt` on PM board) and cannot distinguish an unreturned step-1 `READY` operation from a vendor-returned one without an extra column or join.
  - Option C forces a `V034` migration and updates to every `piece_operations.status` check/switch across modules for no functional gain over `QC_PENDING`.
- **Recommendation:** **Option A**.

---

### Q27-2: Return hook port contract (`Scope B`) and `vendor_dc_tracker_id` / `BR-041` enforcement (`Scope A / B`)
- **Finding:** `BR-041` (`08_Business_Rules.md:47`) requires: *"Only pieces covered by an RM return status of received or partial are eligible for QC after vendor return."* `V010__create_vendor_tables.sql:13-35` already defines `vendor_dc_trackers` (`status IN ('RECEIVED', 'PARTIAL', 'NOT_RECEIVED')`) and `piece_operations.vendor_dc_tracker_id` (FK `(vendor_dc_tracker_id, sc_id)`). Phases 34 (manual vendor tracking) and 35 (RM vendor tracking) are not built yet (`docs/MASTER_PHASE_LIST.md:59-60`).
- **Options:**
  - **Option A (Recommended):** Expose `VendorReturnQcPort` in `quality.api` accepting `(scId, vendorDcTrackerId, pieceOperationIds, actorId, occurredAt)` (`vendorDcTrackerId` non-null). Inside the transaction, lock `sc_headers` (`ACTIVE`), `vendor_dc_trackers` (`sc_id = scId` and `status IN ('RECEIVED', 'PARTIAL')`), `pieces` (`IN_PRODUCTION` / `IN_PRODUCTION_REWORK` / `IN_PRODUCTION_EXTRA_PROCESS`), and `piece_operations` (`operations.kind = 'VENDOR'`, `status IN ('PENDING', 'READY')`); stamp `piece_operations.vendor_dc_tracker_id = vendorDcTrackerId` and transition to `QC_PENDING` with `piece_events` + `audit_logs`. In `QcExecutionService.open` and `submit`, verify `po.vendor_dc_tracker_id IS NOT NULL` and tracker `status IN ('RECEIVED', 'PARTIAL')` as defense-in-depth.
  - **Option B:** Make `vendorDcTrackerId` optional on `VendorReturnQcPort` (e.g., if Phase 34 manual mode skipped `vendor_dc_trackers`) and rely solely on `po.status = 'QC_PENDING'` inside `QcExecutionService`.
- **Consequences:**
  - Option A enforces `BR-041` at both the return boundary and QC execution (`NOT_RECEIVED` or unlinked vendor steps can never enter QC), uses existing `V010` schema (`vendor_dc_trackers` has no RM-only required columns so Phase 34 manual mode can also insert rows there), and needs zero `V034` migration.
  - Option B weakens `BR-041` enforcement in `QcExecutionService` if a future caller transitions status without a `vendor_dc_trackers` link.
- **Recommendation:** **Option A**.

---

### Q27-3: `BR-065` sequencing for vendor returns and `submitted_at` timestamp (`Scope A / B`)
- **Finding:** `BR-065` (`08_Business_Rules.md:71`) and `FR-013` (`02_SRS.md:138`) state: *"A piece returned from a vendor may complete any pending operation (usually the next); in-house operations stay sequential."* Currently, `JdbcQcExecutionRepository.findNextPendingOperationsForPieces` (`lines 833-847`) selects the lowest `step_order` `PENDING` row (`attempt_no = 1`, `is_extra_process = FALSE`) on the piece without checking whether an earlier `IN_HOUSE` step is still `READY`/`OPENED`/`QC_PENDING` (not yet passed). Also, `piece_operations` has `submitted_at` (read in `QcWorklistItem`, `QcWorklistResponse.java:36`), and has no separate `vendor_returned_at` column in `V010`/`V033`.
- **Options:**
  - **Option A (Recommended):**
    1. Allow `VendorReturnQcPort` to unlock **any** `PENDING` (or step-1 `READY`) `VENDOR` operation on an active piece (`BR-065`), even if an earlier `VENDOR` step is still `PENDING`; when a `VENDOR` step passes QC, unlock the lowest-`step_order` `PENDING` `IN_HOUSE`/`QC` step **only if** all preceding non-`VENDOR` operations (`step_order < candidate.step_order`) are already resolved (`PASSED`/`CONCESSION_ACCEPTED`/`BYPASSED`/`CANCELLED`).
    2. Stamp `piece_operations.submitted_at = occurredAt` when the return hook sets `QC_PENDING` (reusing `submitted_at` for QC queue aging/sorting with no `V034` column, while recording `EVENT_VENDOR_RETURNED` in `piece_events`).
  - **Option B:** Restrict `VendorReturnQcPort` strictly to the next sequential operation (rejecting out-of-order `VENDOR` steps despite `BR-065`), and leave `piece_operations.submitted_at = NULL` (adding `vendor_returned_at` via `V034` if queue timestamps are needed).
- **Consequences:**
  - Option A satisfies `BR-065` literally while protecting `IN_HOUSE` sequentiality if a later `VENDOR` step returns and passes QC before an earlier `IN_HOUSE` step finishes, and avoids a `V034` migration by reusing `submitted_at`.
  - Option B blocks valid `BR-065` out-of-order vendor returns or leaves `submittedAt` blank on QC worklist rows unless `V034` adds `vendor_returned_at`.
- **Recommendation:** **Option A**.

---

### Q27-4: QC worklist and summary filtering & payload for `VENDOR` and inactive claims (`Scope C / E`)
- **Finding:** `JdbcWorklistRepository.java:204-207`, `263-266`, and `334-337` restrict `GET /api/v1/worklists/qc` and `GET /api/v1/worklists/qc/summary` to `op.kind = 'IN_HOUSE'` (`QC_PENDING`, `QC_IN_PROGRESS`) and `op.kind = 'QC'` (`READY`, `QC_IN_PROGRESS`). `QcWorklistItem` (`QcWorklistResponse.java:16-38`) and `QcSummaryItem` (`QcWorklistSummaryResponse.java:11-25`) lack `operationKind`, vendor/DC metadata, `qcStartedByName`, and `qcStartedByInactive`.
- **Options:**
  - **Option A (Recommended):**
    1. Update `countQcWorklistItems`, `findQcWorklistItems`, and `findQcWorklistSummary` to include `(op.kind = 'VENDOR' AND po.status IN ('QC_PENDING', 'QC_IN_PROGRESS'))`.
    2. Add optional `operationKind` query param (`IN_HOUSE`, `VENDOR`, `QC`) to `GET /api/v1/worklists/qc`.
    3. Enrich `QcWorklistItem` with `operationKind`, `vendorDcTrackerId`, `dcNumber`, `vendorName`, `qcStartedByName`, and `qcStartedByInactive` (via `LEFT JOIN vendor_dc_trackers`, `LEFT JOIN vendors`, `LEFT JOIN users`), and enrich `QcSummaryItem` with `operationKind` and `inactiveClaimCount` (`SUM(CASE WHEN po.status = 'QC_IN_PROGRESS' AND qcu.active = FALSE THEN 1 ELSE 0 END)`), keeping backward-compatible compact constructors.
  - **Option B:** Add `(op.kind = 'VENDOR' AND po.status IN ('QC_PENDING', 'QC_IN_PROGRESS'))` to the SQL `WHERE` predicates only, keeping existing `QcWorklistItem` and `QcSummaryItem` schemas unchanged.
- **Consequences:**
  - Option A lets QC and PM screens distinguish in-house vs vendor-returned items, display the RM DC & vendor (`BR-040`, `AC-013`), and surface claims stuck on inactive QC users (`Scope C`), while existing record constructors prevent breaking existing test call sites.
  - Option B hides whether a queued row is `VENDOR` vs `IN_HOUSE`, omits DC/vendor context, and gives PM no visibility into inactive-user claims in `/worklists/qc` or `/qc/summary`.
- **Recommendation:** **Option A**.

---

### Q27-5: Who can release a stuck QC claim and under what condition (`Scope C`)
- **Finding:** `QcExecutionController.java:23-107` has no release endpoint (`26-owner-decisions.md` `Q26-15 A`). Currently, if a QC user claims a sheet (`QC_IN_PROGRESS`, `qc_started_by = actor`) and goes inactive or on leave, other QC users get `409 Conflict` on `open` (`QcExecutionService.java:324-328`) and `403 Forbidden` on `saveGrid`/`applyToAll`/`uploadValueFile`/`review`/`submit` (`QcExecutionService.java:1523-1526`).
- **Options:**
  - **Option A (Recommended):** Add `POST /api/v1/qc/piece-operations/release` requiring a mandatory non-blank `reason` (`> 10` chars, consistent with `T03R`/cancel), allowing:
    1. **Self-release** by the claiming QC user (`actor.userId().equals(row.qcStartedBy())`, per Phase 2 `2.5-02` `QC-T03` shift handover), and
    2. **Supervisor release** by an authorized manager (see `Q27-8`) for **any** `QC_IN_PROGRESS` piece operation regardless of whether the claimant's `users.active` is `false` (deactivated) or `true` (on leave / away from terminal).
  - **Option B:** Allow supervisor release **only** when the claimant's `users.active = false` (mirroring Phase 24 `reassign-from-inactive`), plus self-release.
  - **Option C:** Use a scheduled background job to auto-release `QC_IN_PROGRESS` claims after an inactivity timeout (e.g., 60 minutes).
- **Consequences:**
  - Option A unblocks both deactivated accounts and active employees who go on leave or forget to log off (`Q26-15`), preserves accountability via mandatory reason + `piece_events` + `audit_logs`, and never interrupts an active inspector's shift work.
  - Option B leaves pieces stuck whenever an employee goes on sudden leave without Admin deactivating their user record.
  - Option C risks discarding an active QC inspector's in-progress multi-piece sheet during a legitimate delay (shift break or gauge calibration).
- **Recommendation:** **Option A**.

---

### Q27-6: Handling of `DRAFT` `measurement_values` and `qc_inspections` on claim release (`Scope C`)
- **Finding:** `V033:75-97` (`trg_measurement_values_immutable`) allows modifying/deleting `DRAFT` `measurement_values` (only `SUBMITTED` is protected). `V033:108-110` defines `uq_qc_inspections_active_op ON qc_inspections (piece_operation_id) WHERE decision IN ('SCHEDULED', 'CLAIMED_IN_PROGRESS')`, and `JdbcQcExecutionRepository.upsertClaimedQcInspections` (`line 175`) upserts on that exact conflict target. Also, `QcExecutionService.open` expects `QC_PENDING` for `IN_HOUSE` (and `VENDOR` per `Q27-1 A`), but **`READY` for `QC`-kind** (`QcExecutionService.java:270`).
- **Options:**
  - **Option A (Recommended):** On release (`release`):
    1. Transition `piece_operations.status` from `QC_IN_PROGRESS` back to `READY` when `operations.kind = 'QC'`, or `QC_PENDING` when `operations.kind IN ('IN_HOUSE', 'VENDOR')`, clearing `qc_started_at = NULL`, `qc_started_by = NULL`, and incrementing `version`.
    2. Update `qc_inspections` (`decision = 'CLAIMED_IN_PROGRESS'` -> `'SCHEDULED'`, `started_at = NULL`, `version = version + 1`).
    3. **Delete all `status = 'DRAFT'` `measurement_values`** for the released `piece_operation_id`s so the next QC inspector begins with a clean blank sheet (`BR-032`). *(Note: if any deleted `DRAFT` row held a `val_file_id`, leave `files` cleanup to outbox/retention or enqueue `STORAGE_DELETE`.)*
    4. Record `QC_CLAIM_RELEASED` in `piece_events` and `AuditAction.STATUS_CHANGE` in `audit_logs` with `reason`.
  - **Option B:** Keep existing `DRAFT` `measurement_values` on release (or block release if any `DRAFT` value exists, per Phase 2 `2.5-02` `QC-T03`).
- **Consequences:**
  - Option A guarantees any stuck claim can be released even if the inactive QC user saved partial drafts, prevents a second QC user from accidentally submitting unverified draft readings entered by the previous user, handles `QC`-kind (`READY`) correctly, and needs zero `V034` migration.
  - Option B either fails to unblock a stuck sheet once a single draft cell was saved, or exposes one inspector's unsubmitted draft readings to the next inspector's submission.
- **Recommendation:** **Option A**.

---

### Q27-7: Enforcing QC independence (`QC user != operator submitter`) (`Scope D`)
- **Finding:** Exhaustive review of Phase 1 (`00_DECISION_LOG.md` `D-06`, `01_BRD.md`, `02_SRS.md` `FR-011`, `06_Role_Matrix.md`, `08_Business_Rules.md` `BR-032`/`BR-042`/`BR-066`, `10_Acceptance_Criteria.md` `AC-008`/`AC-012`) and Phase 2 (`2.4-01`, `2.5-01`) confirms **no BR or AC explicitly requires `QC user != operator submitter`** — "independent" in all BRs/ACs refers to separate QC measurement records (originally blind QC, modified by `Q26-6`). Currently, `JdbcQcExecutionRepository.findSubmittedOperatorValues` (`line 408`) retrieves `operator_values.submitted_by`, but `QcExecutionService.open` and `submit` never check it against `actor.userId()`.
- **Options:**
  - **Option A (Recommended):** Enforce `QC user != operator submitter` for `IN_HOUSE` piece operations at **both** `QcExecutionService.open` and `QcExecutionService.submit`: query `DISTINCT submitted_by` from `operator_values WHERE piece_operation_id = ANY(?) AND status = 'SUBMITTED'`, and reject if `actor.userId()` matches `submitted_by` (HTTP `422` `BusinessRuleException` — or `403` `AccessDeniedException` — naming the piece/operation). Exempt `QC`-kind and `VENDOR`-kind operations (which have no `operator_values`). No Admin/PM bypass.
  - **Option B:** Do not add a user-ID check; rely strictly on RBAC separation (`ROLE_OPERATOR` vs `ROLE_QC`) and separate `measurement_values` rows (`BR-032`).
- **Consequences:**
  - Option A closes the multi-role / Admin-override segregation-of-duties gap in code, enforces four-eyes verification at both claim and submit, and requires zero schema changes (`operator_values.submitted_by` already exists); note that single-user dev/demo testing of `IN_HOUSE` operator + QC will require two distinct user accounts.
  - Option B lets any user granted both operator execution and `QC_MEASUREMENTS_WRITE` inspect and pass their own work.
- **Recommendation:** **Option A** (with HTTP `422 BusinessRuleException` so callers distinguish self-QC business rule violation from missing RBAC role `403`).

---

### Q27-8: RBAC permission for supervisor QC claim release (`Scope C`)
- **Finding:** `QcExecutionController.java:45` (`GET /api/v1/qc/piece-operations/grid`) and `WorklistController.java:45, 60` (`/worklists/qc`, `/worklists/qc/summary`) already authorize `PLANNING_MANAGE` (PM/Admin) alongside `QC_MEASUREMENTS_WRITE`. Meanwhile, Phase 24 (`MASTER_PHASE_LIST.md:49`) uses `WORK_ASSIGN` for `reassign` and `reassign-from-inactive`.
- **Options:**
  - **Option A (Recommended):** Authorize supervisor QC claim release via **`PLANNING_MANAGE`** (and self-release via `QC_MEASUREMENTS_WRITE` when `actor.userId().equals(row.qcStartedBy())`), requiring zero new permission seeds (`V034`).
  - **Option B:** Authorize supervisor QC claim release via `WORK_ASSIGN` (matching Phase 24 reassignment).
  - **Option C:** Introduce a dedicated `QC_CLAIM_RELEASE` permission via a `V034` seed migration.
- **Consequences:**
  - Option A keeps the QC & PM permissions consistent with `QcExecutionController.getGrid` and `WorklistController.qcWorklist`/`qcSummary` (so a PM who can see stuck items on the QC worklist can also release them immediately) without a `V034` migration.
  - Option B uses `WORK_ASSIGN` even though QC claims do not use `daily_priority_entries`.
  - Option C adds a `V034` permission seed migration for a single action already covered by `PLANNING_MANAGE`.
- **Recommendation:** **Option A**.
