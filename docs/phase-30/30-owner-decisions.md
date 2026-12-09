# Phase 30 — Owner Decisions (Po)

**Phase:** 30 (`REJECT_AND_RESTART` Execution & Replacement Piece Creation)  
**Date:** 2026-12-09  
**Status:** `Q30-1` through `Q30-8` **CONFIRMED** by Po; `Q30-9` through `Q30-11` **DECIDED** (Option A) and **BUILT** in Phase `30.5` (`9d63d96`); `Q29-16` & `Q29-17` recorded below.

---

## Confirmed Decisions

- **`Q30-1`:** The replacement piece is created at execute time in a new blocked status `AWAITING_REPLACEMENT_RELEASE`. Phase 32 only flips it.
- **`Q30-2`:** The replacement shows the original serial label plus a suffix, e.g. `<SC>/<product>/005-R1`, and `-R2` for a replacement of a replacement (same base number, suffix = lineage depth). The unique `(sc_product_id, serial_no)` `INT` stays, so the replacement gets the next internal `serial_no`. `V028` is not edited.
- **`Q30-3`:** The rejected piece's `PENDING` and `READY` operations become `CANCELLED`. The failed `piece_operations` row stays `FAILED`.
- **`Q30-4`:** SC completion excludes rejected pieces and counts replacements. An SC with a rejected piece and no released replacement cannot complete or deliver.
- **`Q30-5`:** Phase 30 publishes an after-commit event only (carrying the exception id as `productionRef`). Phase 31 enqueues the outbox row and sweeps `EXECUTED` `REJECT_AND_RESTART` exceptions that have no outbox row.
- **`Q30-6`:** No auto-assignment. The replacement's operations go through daily priority once released.
- **`Q30-7`:** `daily_priority_entries` are untouched except the `markDoneIfCompleted` hook in the same transaction when nothing is left unresolved.
- **`Q30-8`:** Only the failed piece is touched. Siblings are untouched.
- **Execution rules:** Execute type must match the decided disposition. Bulk is 1 to 150 exceptions with the same disposition, all-or-nothing, set-based. History is immutable.
- **`Q29-16` (Applied in Phase `30.5`, `9d63d96`):** Both awaiting lists (`/api/v1/qc/exceptions/awaiting-assignment` and `/api/v1/qc/exceptions/awaiting-replacement-release`) allow `PLANNING_VIEW` or `PLANNING_MANAGE`.
- **`Q29-17` (Applied in Phase `29.9b`, `78cce8d`):** `EXTRA_PROCESS` dynamic limits mirror the Phase 17 dynamic values import rules.

---

## Resolved Questions for Po (from 30.1 Alignment — DECIDED & BUILT in `30.5`)

### `Q30-9`: Wiring the 29.7 execute REST endpoint on `QcExceptionController` — **DECIDED (Option A) & BUILT (`9d63d96`)**
`QcExceptionController` exposes unified `POST /api/v1/qc/exceptions/{exceptionId}/execute` and bulk `POST /api/v1/qc/exceptions/execute` (1–150) dispatching all three `ExecutionType` values (`EXTRA_PROCESS`, `RETURN`, `REJECT_AND_RESTART`).

### `Q30-10`: `ExecutionType` enum value name — **DECIDED (Option A) & BUILT (`cb72c45` / `9d63d96`)**
`ExecutionType.REJECT_AND_RESTART` (matching `PmDispositionType.REJECT_AND_RESTART` 1:1).

### `Q30-11`: PM attention item shape for blocked replacements (`AWAITING_REPLACEMENT_RELEASE`) — **DECIDED (Option A) & BUILT (`9d63d96`)**
Read-only PM attention query endpoint `GET /api/v1/qc/exceptions/awaiting-replacement-release` (allowing `PLANNING_VIEW` or `PLANNING_MANAGE` per `Q29-16`) returning `exceptionId`, `rejectedPieceId`, `rejectedSerialNumber`, `replacementPieceId`, `replacementSerialNumber`, `lineageDepth`, `scId`, `scNumber`, `scProductId`, `productName`, `executedAt` (in addition to `?status=AWAITING_REPLACEMENT_RELEASE` on the SC pieces list).
