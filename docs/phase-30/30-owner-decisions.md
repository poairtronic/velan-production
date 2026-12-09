# Phase 30 — Owner Decisions (Po)

**Phase:** 30 (`REJECT_AND_RESTART` Execution & Replacement Piece Creation)  
**Date:** 2026-12-09  
**Status:** `Q30-1` through `Q30-8` **CONFIRMED** by Po; `Q30-9` through `Q30-11` **OPEN** (discovered during 30.1 alignment).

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

---

## Open Questions for Po (from 30.1 Alignment)

### `Q30-9`: Wiring the 29.7 execute REST endpoint on `QcExceptionController`
`QcExceptionController` currently exposes `list`, `detail`, and `decide` (`POST /api/v1/qc/exceptions/{exceptionId}/disposition`), but does **not** yet expose the 29.7 execute endpoint (`ExtraProcessExecutionService` and `ReturnExecutionService` have no REST controller caller).
- **Options:**
  - **Option A (Recommended):** In Phase 30.5, add `POST /api/v1/qc/exceptions/{exceptionId}/execute` and `POST /api/v1/qc/exceptions/execute` (bulk 1–150) on `QcExceptionController` dispatching all three `ExecutionType` values (`EXTRA_PROCESS`, `RETURN`, `REJECT_AND_RESTART`).
  - **Option B:** Expose only `REJECT_AND_RESTART` in 30.5 and leave `EXTRA_PROCESS` / `RETURN` REST wiring separate.
- **Consequences:** Option A completes the unified `/execute` API contract across Phases 29 and 30 without creating a second endpoint; Option B leaves Phase 29 services unreachable over HTTP.

### `Q30-10`: `ExecutionType` enum value name
- **Options:**
  - **Option A (Recommended):** `ExecutionType.REJECT_AND_RESTART` (matching `PmDispositionType.REJECT_AND_RESTART` 1:1, just as `EXTRA_PROCESS` and `RETURN` match).
  - **Option B:** `ExecutionType.REJECT`.
- **Consequences:** Option A avoids mapping/translation mismatches between `PmDispositionType` and `ExecutionType`.

### `Q30-11`: PM attention item shape for blocked replacements (`AWAITING_REPLACEMENT_RELEASE`)
- **Options:**
  - **Option A (Recommended):** Add a read-only PM attention query endpoint (e.g., `GET /api/v1/qc/exceptions/awaiting-replacement-release` with `QC_DISPOSITION_DECIDE` or `PLANNING_VIEW`) returning `exceptionId`, `rejectedPieceId`, `rejectedSerialNumber`, `replacementPieceId`, `replacementSerialNumber`, `lineageDepth`, `scId`, `scNumber`, `scProductId`, `productName`, `executedAt` (in addition to `GET /api/v1/size-cards/{scId}/products/{scProductId}/pieces?status=AWAITING_REPLACEMENT_RELEASE`).
  - **Option B:** Rely solely on the existing SC pieces filter `?status=AWAITING_REPLACEMENT_RELEASE` without a cross-SC PM attention endpoint.
- **Consequences:** Option A gives PMs a single cross-SC list of blocked replacements awaiting Phase 32 release; Option B requires querying SC-by-SC.
