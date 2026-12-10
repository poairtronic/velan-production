# Phase 32 — Replacement Release, Concession & Bypass: Owner Decisions (Po)

**Phase:** 32  
**Date:** 2026-12-10  
**Status:** `Q32-1`–`Q32-8` **DECIDED** by Po.

---

## Q32-1. Keep Phase 30 Auto-Created Blocked Replacement + PM Release

**Status:** `DECIDED` — **Option A (Keep Phase 30 replacement; PM Release starts it; ECR never blocks/releases)**

- `REJECT_AND_RESTART` continues to auto-create replacement pieces in `AWAITING_REPLACEMENT_RELEASE`.
- PM Release starts the replacement piece (`AWAITING_REPLACEMENT_RELEASE` → `IN_PRODUCTION`, first op `PENDING` → `READY`).
- ECR status never blocks or releases anything.

---

## Q32-2. Who Can Release a Replacement Piece

**Status:** `DECIDED` — **Option A (`REPLACEMENT_PIECE_RELEASE`, `PM` in `V014:38`; Admin via override)**

---

## Q32-3. Does Replacement Release Require a Reason?

**Status:** `DECIDED` — **Option A (Optional note; always audited in `audit_logs` + `piece_events`)**

---

## Q32-4. Can a Released Replacement Be Un-Released?

**Status:** `DECIDED` — **Option A (No un-release)**

---

## Q32-5. Bulk Release Limit & Same-SC Rule

**Status:** `DECIDED` — **Option A (`1..150` pieces, any Size Cards, all-or-nothing)**

---

## Q32-6. Concession (`CONTINUE`) Execution Behavior

**Status:** `DECIDED` — **Option A (`CONTINUE` executed via existing execute endpoints, single + bulk `1..150`)**

- Executed through `POST /api/v1/qc/exceptions/{id}/execute` and `POST /api/v1/qc/exceptions/execute` (same disposition, `1..150`).
- Failed `piece_operations` row → `CONCESSION_ACCEPTED`.
- Next step of that piece → `READY` (if none left, piece → `COMPLETED` via existing completion check).
- `qc_exceptions` → `RESOLVED` with `executed_at` / `executed_by` set.
- Reason mandatory (`> 10` chars); **NOT** sent to ECR (`Q31-1`); siblings untouched.

---

## Q32-7. Operation Bypass (`BYPASSED`): Phase 32 vs Phase 33

**Status:** `DECIDED` — **Option A (Operation bypass is Phase 33, not Phase 32)**

---

## Q32-8. Guards on Replacement Release & `CONTINUE` Execution

**Status:** `DECIDED`

- Replacement release requires `sc_headers.status = 'ACTIVE'` (any other status `DRAFT_INTAKE`, `ARCHIVED`, `CANCELLED` → `422` listing IDs; supersedes `CANCELLED`-only for release per `Q32-9`). `CONTINUE` execution is rejected (`422`) when the Size Card is `CANCELLED`.
- Replacement release is allowed only for pieces in `AWAITING_REPLACEMENT_RELEASE` (otherwise `409`).

---

## Q32-9. Replacement First-Op `READY` vs Material Gate (`sc_product_material`)

**Status:** `DECIDED` — **Option A (Require `sc_headers.status = 'ACTIVE'`; move `pieces` `AWAITING_REPLACEMENT_RELEASE` → `IN_PRODUCTION` and always ready first op)**

- Release requires `sc_headers.status = 'ACTIVE'` (any other status → `422` listing IDs).
- `pieces`: `AWAITING_REPLACEMENT_RELEASE` → `IN_PRODUCTION`.
- First operation: always set `PENDING` → `READY` using the **same** selection as `readyFirstPendingOperations` (lowest `step_order`, `node_type IN ('OPERATION', 'QC')`, `is_extra_process = FALSE`, `attempt_no = 1`), with no `sc_product_material` re-check.
- Reason: a replacement exists only after its original piece passed the material gate for the same `sc_product_id`; PM Release is the replacement gate (PO rule 2026-12-10).
- `MaterialUnblockService` and `JdbcMaterialGateRepository` remain untouched; `JdbcReplacementReleaseRepository` uses identical `WHERE` / `ORDER BY` SQL.

---

## Q32-10. `CONTINUE` Requires `sc_headers.status = 'ACTIVE'`

**Status:** `DECIDED`

- `CONTINUE` execution requires `sc_headers.status = 'ACTIVE'` (any other status → `422`), same as replacement release (`Q32-9`), superseding the `CANCELLED`-only check in `Q32-8` for `CONTINUE`.
