# Phase 26 — Owner Decisions (Po)

**Phase:** 26 (QC Execution)  
**Date:** 2026-12-08  
**Status:** `Q26-1`–`Q26-18` **DECIDED** (Po confirmed `Q26-1`–`Q26-12` and confirmed `Q26-13`–`Q26-18` as recommended Option A on `2026-12-08`).

---

## 1. Confirmed Decisions (`Q26-1` – `Q26-12`)

| ID | Topic | Confirmed Decision | Status |
| --- | --- | --- | --- |
| **Q26-1** | QC value storage separation | QC enters values for the same parameters as the operator, stored separately from operator values so both are kept. | **CONFIRMED** |
| **Q26-2** | Passing operator-flagged pieces | QC may pass a piece that has an operator-flagged cell; no reason is required when QC's own values are in tolerance. | **CONFIRMED** |
| **Q26-3** | Phase 26 outcome scope | Phase 26 builds only `PASS` and `FAIL`. Concession and bypass go to Phase 32. | **CONFIRMED** |
| **Q26-4** | `FAIL` behavior | `piece_operations -> FAILED`, `pieces -> ON_HOLD_QC_FAILED`, with a piece event and 1 audit row. Nothing else: no rework, no ECR, no `qc_exceptions`; `daily_priority_entries` stays `ACTIVE`. | **CONFIRMED** |
| **Q26-5** | `PASS` behavior | `piece_operations -> PASSED`, next in-house operation becomes `READY`; if next step is `VENDOR`, piece waits there (Phase 27); after last operation `pieces -> COMPLETED`; `markDoneIfCompleted` runs in same transaction. | **CONFIRMED** |
| **Q26-6** | QC execution flow & operator value visibility | Same pattern as operator: QC opens sheet (`QC_PENDING -> QC_IN_PROGRESS`, no machine, no start/stop timers), grid, apply-to-all, draft, double-check (confirm screen), submit, immutable after submit. QC sees operator's values read-only next to QC fields (explicit override of Phase 2 `BR-031`). | **CONFIRMED** |
| **Q26-7** | Batch submit with incomplete pieces | Same as `Q25-24` Option B: batch submit submits complete pieces and lists incomplete ones, which stay open (`QC_IN_PROGRESS`). | **CONFIRMED** |
| **Q26-8** | Server-derived `PASS`/`FAIL` | Derived by server from QC's own values at submit (client never sends verdict). Every dynamic numeric QC value inside `[min, max]` -> `PASSED`; any dynamic value outside -> `FAILED`. | **CONFIRMED** |
| **Q26-9** | Static mismatch non-blocking | A QC `STATIC` mismatch (`NUMERIC`, `YES_NO`, `SINGLE_SELECT`) is flagged only (`STATIC_MISMATCH`) and does not fail the piece. Only a `DYNAMIC` out-of-range QC value fails it. | **CONFIRMED** |
| **Q26-10** | Navigation & worklist | SC -> product -> operation is navigation only; QC sees pending piece operations in their own sections, clicks one and fills the form. | **CONFIRMED** |
| **Q26-11** | Required parameters & optional `TEXT` | Same rule as operator: any required QC parameter empty blocks submit; optional `TEXT` parameter (`is_optional = true`) may be empty. | **CONFIRMED** |
| **Q26-12** | `SIGNATURE` and `IMAGE` uploads | Apply to QC on local/in-memory storage (`FileStoragePort`); staging (`disabled`) fails cleanly (`503`) until R2 exists (after Phase 30). | **CONFIRMED** |
| **Perms** | QC permissions & section scoping | Reuse `QC_MEASUREMENTS_WRITE` (seeded to `QC` in `V014`) and Phase 24 section scope rules (`AC-026` / `SectionScopeResolver`). | **CONFIRMED** |
| **25.7** | `markValuesSubmitted` scale fix | Add `piece_operation_id = ANY(?)` (and/or partial `DRAFT` index) in `26.2` as its own step with its own test. | **CONFIRMED** |

---

## 2. Decisions (`Q26-13` – `Q26-18`) — DECIDED (Option A, Po 2026-12-08)

### Q26-13: Reuse & extend `V008` `measurement_values` + `qc_inspections` vs. create a new `qc_values` table?
- **Finding:** `V008` already creates `qc_inspections` and `measurement_values` (wired into `V009` `qc_exceptions.qc_inspection_id` and `V031` `purge_sc`). However, `measurement_values` currently lacks `status` (`DRAFT`/`SUBMITTED`), `UNIQUE (piece_operation_id, step_parameter_id)`, `updated_at`/`updated_by`/`submitted_at`/`submitted_by`, and an immutability trigger, and `chk_meas_one_value` + `NOT NULL` on `result`/`recorded_by` block draft saving/clearing.
- **Options:**
  - **Option A (Recommended):** Alter `measurement_values` and `qc_inspections` in `V033` to mirror `operator_values` (`status IN ('DRAFT','SUBMITTED')`, `UNIQUE (piece_operation_id, step_parameter_id)`, `chk_meas_value_count` + `chk_meas_submitted_complete`, `measurement_values_immutable_guard` trigger), create/claim `qc_inspections` (`CLAIMED_IN_PROGRESS`) at QC open, and set `decision` (`PASSED`/`FAILED`) at QC submit.
  - **Option B:** Create a brand-new `qc_values` table mirroring `operator_values` and update `purge_sc` in `V033`, leaving `V008` `measurement_values` unused (or dropping it).
- **Consequences:**
  - Option A avoids duplicate QC tables, keeps `V009` `qc_exceptions.qc_inspection_id` FK and `V031` `purge_sc` working seamlessly for Phase 32, and aligns DB state 1:1 with Phase 2.
  - Option B leaves `V008` `measurement_values` dead/divergent and forces Phase 32 to rework `qc_exceptions` / `measurement_values` linkage.
- **Recommendation:** **Option A**.

---

### Q26-14: Next-step unlocking when the next step is `VENDOR` or `node_type = 'QC'` (`Q26-5`)
- **Finding:** `V006` `sc_product_template_steps` allows `node_type IN ('DESIGN','RM','OPERATION','QC')` (`operation_id` nullable when `node_type = 'QC'`), and `V003` allows `operations.kind IN ('IN_HOUSE','VENDOR','QC')`. `JdbcMaterialGateRepository.readyFirstPendingOperations` filters `s.node_type IN ('OPERATION', 'QC')`.
- **Options:**
  - **Option A (Recommended):** On `PASSED`, look up the single next `PENDING` `piece_operations` row (`attempt_no = 1`, `is_extra_process = false`, lowest `step_order > current.step_order`).
    - If that next step is `operations.kind = 'IN_HOUSE'`, transition it `PENDING -> READY`.
    - If that next step is `operations.kind = 'VENDOR'`, **leave it `PENDING`** (piece waits there for Phase 27 vendor flow, and later steps stay `PENDING`).
    - Only steps with `node_type = 'OPERATION'` (not `DESIGN`/`RM` or `operation_id IS NULL` `QC` nodes) participate in `piece_operations` progression; if no next `piece_operations` row exists, `pieces.status -> COMPLETED`.
  - **Option B:** Transition a `VENDOR` next step to `READY` too (relying on `op.kind = 'IN_HOUSE'` filters to keep it off operator/QC worklists until Phase 27).
- **Consequences:**
  - Option A matches `Q26-5` literally (*"next in-house operation becomes READY; if vendor, piece waits there"*), prevents premature `READY` vendor steps from affecting Phase 23/25 `READY` counts, and prevents `node_type = 'QC'` template summary nodes (with `operation_id IS NULL`) from blocking `COMPLETED`.
  - Option B would mark vendor steps `READY` before Phase 27 vendor dispatch rules are finalized.
- **Recommendation:** **Option A**.

---

### Q26-15: Can a QC inspector release `QC_IN_PROGRESS` back to `QC_PENDING`?
- **Finding:** Phase 25 (`Q25-17`) confirmed no `OPENED -> READY` release for operators, whereas Phase 2 (`2.5-02` `QC-T03`) describes `CLAIMED_IN_PROGRESS -> SCHEDULED` for QC shift handover.
- **Options:**
  - **Option A (Recommended):** No `QC_IN_PROGRESS -> QC_PENDING` release in Phase 26 (consistent with `Q25-17` and `Q26-6` *"same pattern as the operator"*). Re-opening by the same QC user returns the open sheet cleanly.
  - **Option B:** Add an explicit `POST /api/v1/qc/piece-operations/release` endpoint (`QC_IN_PROGRESS -> QC_PENDING`, clearing `qc_started_by` / `qc_started_at`) only if no QC draft values exist (or discarding drafts).
- **Consequences:**
  - Option A keeps Phase 26 minimal and consistent with Phase 25; however, if a QC user opens a piece and goes on leave before submitting, another QC user cannot claim it until a later phase adds release/reassign.
  - Option B adds one extra endpoint/transition and audit rules in `26.3`.
- **Recommendation:** **Option A** (unless shift-handover release is needed immediately in Phase 26).

---

### Q26-16: QC session grouping key & batch limit (since QC has no `daily_priority_entries`)
- **Finding:** Operator execution (`OperatorExecutionController`) groups grid/open/submit by `entryId` (`daily_priority_entries`). QC has no `daily_priority_entries` assignment (`Q26-10`).
- **Options:**
  - **Option A (Recommended):** Scope QC `open`, `getGrid`, `saveGrid`, `applyToAll`, `review`, and `submit` by `(scProductId, snapshotStepId)` (or `pieceOperationIds` verified to share the same `(scProductId, snapshotStepId)`), with the same `150`-piece batch cap (`150 × 15 = 2,250` cells max per save).
  - **Option B:** Allow mixed operations/products in a single QC grid/submit request.
- **Consequences:**
  - Option A shares the exact same parameter-spec lookup, tolerance interval, `apply-to-all`, and `markDoneIfCompleted(scProductId, snapshotStepId, ...)` semantics as Phase 25, keeping SQL bounded and matching `Q26-10` (SC -> product -> operation).
  - Option B would force multi-step parameter loading and complicate `apply-to-all` and grid rendering.
- **Recommendation:** **Option A**.

---

### Q26-17: QC timestamps/users on `piece_operations` (`qc_decided_*` vs `completed_*`) and `pieces.completed_at`
- **Finding:** `V007` `piece_operations` already has `completed_at` and `completed_by` (unused in Phase 25), and `V007` `pieces` has `updated_at` (no `completed_at` column).
- **Options:**
  - **Option A (Recommended):** Add `qc_started_at`, `qc_started_by`, `qc_decided_at`, `qc_decided_by` on `piece_operations`, and stamp **both** `qc_decided_*` and `completed_*` when QC transitions `QC_IN_PROGRESS -> PASSED | FAILED`. Keep `pieces.updated_at` without adding `pieces.completed_at` (or add `pieces.completed_at` only if needed for reporting).
  - **Option B:** Add only `qc_started_at` and `qc_started_by`, and reuse `completed_at` / `completed_by` for QC decision.
- **Consequences:**
  - Option A preserves the QC inspector's decision user/timestamp even if Phase 32 PM disposition (`CONCESSION_ACCEPTED` / `BYPASSED`) later updates `completed_at` / `completed_by`.
  - Option B saves two columns on `piece_operations` but overwrites `completed_by` if PM later overrides a `FAILED` step.
- **Recommendation:** **Option A** (adding `qc_started_at`, `qc_started_by`, `qc_decided_at`, `qc_decided_by`; keeping `pieces.updated_at`).

---

### Q26-18: `GET /api/v1/worklists/qc` navigation enhancements (`Q26-10`)
- **Finding:** `GET /api/v1/worklists/qc` currently returns a flat paginated list with only optional `date` (`sh.created_at`) filter; it lacks `scId`/`scProductId`/`snapshotStepId`/`status` filters, grouped `SC -> Product -> Operation` summary, and `qcStartedBy` / `submittedAt` fields.
- **Options:**
  - **Option A (Recommended):** Add optional query filters (`scId`, `scProductId`, `snapshotStepId`, `status`) + `submittedAt` and `qcStartedBy` fields to `GET /api/v1/worklists/qc`, plus a lightweight `GET /api/v1/worklists/qc/summary` grouped by `(scId, scProductId, snapshotStepId)` with `qcPendingCount` and `qcInProgressCount` (respecting `SectionScopeResolver`).
  - **Option B:** Keep `GET /api/v1/worklists/qc` unchanged and have the client filter/group paginated results.
- **Consequences:**
  - Option A makes `SC -> product -> operation` navigation (`Q26-10`) direct and fast at scale (even with thousands of pending pieces across SCs) and lets the UI show whether a `QC_IN_PROGRESS` item is claimed by the current user or another QC user.
  - Option B avoids touching Phase 24's worklist endpoint in Phase 26, at the cost of forcing the frontend to fetch multiple pages to build the SC/product/operation selector.
- **Recommendation:** **Option A**.
