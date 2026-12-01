# Phase 13 — Carry-Over Register

## Phase 13 (Completed)

- **13.7 (Gate):** Completed (`V001`–`V021`, `224` tests passing).
- **13.8 (Inbox Poll Performance):** Completed (`BATCH_CHUNK_SIZE = 500` batched inbox lookup/touch/supersede/insert; unchanged poll reduced from `97.6 s` to `1.16 s`, `24` SQL statements).

## Phase 14 (ECR Sender)

- Must store the `reportNumber` returned by ECR (`POST /api/internal/rm-intake`) on the Production exception record (`qc_exceptions`), because RM's `ecr_material_pending` matches replacement material issues by ECR `reportNumber` (not a separate `productionRef` column).

## Phase 22 (Material-Issued Gate)

- Decide partial-issue behavior: Phase 13 exposes `issued = (totalIssuedQty > 0)` plus exact `totalIssuedQty` and `requestedQty` in the normalized DTO/inbox; Phase 22 must decide whether partial material issue unlocks all pieces, unlocks proportionally, or waits for full issue.
