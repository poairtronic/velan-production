# Phase 25 — Owner Decisions (Po)

**Phase:** 25 (Operator Execution)  
**Date:** 2026-12-08  
**Status:** `Q25-1`–`Q25-21` and Result Mapping **CONFIRMED** by Po (`2026-12-08`).

---

## Confirmed Decisions (`Q25-9`, `Q25-12` – `Q25-21`, Result Mapping)

| ID | Topic | Confirmed Decision | Status |
| --- | --- | --- | --- |
| **Q25-9** | `daily_priority_entries` `DONE` timing | **Option A:** Entry stays `ACTIVE` after operator submit; transitions to `DONE` only when all pieces' operator values are submitted **AND** QC has passed. | **CONFIRMED** |
| **Q25-12** | `target_quantity` counting at Open/Start | **Option A:** Count non-`PENDING` and non-`CANCELLED` `piece_operations` of `(sc_product_id, snapshot_step_id)` + pieces in current request; reject `422` if `> target_quantity`. | **CONFIRMED** |
| **Q25-13** | Grid optimistic locking granularity | **Option A:** Use `piece_operations.version` per `piece_operation_id`; no `version` column on `operator_values`. | **CONFIRMED** |
| **Q25-14** | Optional `TEXT` parameter storage on Submit | **Option A:** `is_optional` allowed only for `TEXT`; blank optional `TEXT` omits/deletes `DRAFT` row on submit; `chk_op_vals_submitted_complete` unchanged. | **CONFIRMED** |
| **Q25-15** | Operator write & read permissions | **Option A:** Reuse `OPERATOR_MEASUREMENTS_WRITE` for all operator writes; `PLANNING_VIEW` or `PLANNING_MANAGE` for reads; no new permission. | **CONFIRMED** |
| **Q25-16** | `submitted_at` / `submitted_by` on `piece_operations` | **Option A:** Add `submitted_at` and `submitted_by` to `piece_operations` in `V032`. | **CONFIRMED** |
| **Q25-17** | Operator releasing `OPENED` job back to `READY` | **Option A:** No `OPENED -> READY` release in Phase 25. | **CONFIRMED** |
| **Q25-18** | Idempotency on opening tolerance sheet | `Idempotency-Key` header is required on `POST /api/v1/piece-operations/open`. | **CONFIRMED** |
| **Q25-19** | Machine concurrency | One machine can run many operations concurrently; no machine-busy check. | **CONFIRMED** |
| **Q25-20** | How opening the tolerance sheet moves `READY` → `OPENED` | **Option A:** Explicit idempotent `POST /api/v1/piece-operations/open` (no start/stop time or machine in request); re-opening pieces already `OPENED` by the same operator returns them cleanly. | **CONFIRMED** |
| **Q25-21** | Automatic machine from `operation_machines` | **Option B (no blocking):** Machine is auto-filled from `operation_machines` (first active linked machine by `code ASC, id ASC`, or `NULL` if none) for monthly machine reporting; never block when multiple machines are linked. | **CONFIRMED** |
| **Result Mapping** | `operator_values.result` vs `ToleranceFlag` (Phase 25.4) | **Option A:** Store `PASS`/`FAIL`/`NA` in `operator_values.result` and derive `STATIC_MISMATCH` / `OUT_OF_TOLERANCE` from `sc_product_step_parameters.kind` + `result` on read/save/submit. | **CONFIRMED** |
