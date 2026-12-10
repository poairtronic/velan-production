# Phase 32 — Replacement Release, Concession & Bypass: Owner Decisions (Po)

**Phase:** 32 (Part 32.1 — Alignment)  
**Date:** 2026-12-10  
**Instructions:** Please confirm or choose an option for each question below. No Phase 32 code or migrations will be written until Po decides.

---

## Q32-1. Keep Phase 30 Auto-Created Blocked Replacement + PM Release

**Status:** `PENDING`

- **Option A (Recommended):** **Keep Phase 30 behavior** — `REJECT_AND_RESTART` auto-creates the replacement piece in `AWAITING_REPLACEMENT_RELEASE`, and Phase 32 adds PM manual Release (`AWAITING_REPLACEMENT_RELEASE` → `IN_PRODUCTION`, first op `PENDING` → `READY`).
  - *Consequence:* Zero rework of Phase 30; clean separation between scrap/create (30) and release (32).
- **Option B:** Change Phase 30 so PM creates replacement pieces by hand.
  - *Consequence:* Reopens and modifies Phase 30 (`JdbcExceptionExecutionRepository`, `V036`, tests).

---

## Q32-2. Who Can Release a Replacement Piece

**Status:** `PENDING`

`PermissionCatalog.java:52` already defines `REPLACEMENT_PIECE_RELEASE` (`V014:38` seeds it for `PM` only).

- **Option A (Recommended):** **PM only** via existing `REPLACEMENT_PIECE_RELEASE` (`ADMIN` via per-user override or `ROLE_PERMISSION_MANAGE` if needed).
  - *Consequence:* Reuses existing `V014` permission with no migration needed.
- **Option B:** Grant `REPLACEMENT_PIECE_RELEASE` to `ADMIN` as well in a new migration.
  - *Consequence:* Allows Admin to release replacements without an override.

---

## Q32-3. Does Replacement Release Require a Reason?

**Status:** `PENDING`

- **Option A (Recommended):** **Optional note** (`reason` optional), **always audited** in `audit_logs` and `piece_events` with actor and timestamp.
  - *Consequence:* Fast bulk release for PM on normal replacements while preserving full audit trail.
- **Option B:** Mandatory reason (`> 10` characters) on every release.
  - *Consequence:* Safer if every release needs justification, but slows down bulk release of 1–150 pieces.

---

## Q32-4. Can a Released Replacement Be Un-Released?

**Status:** `PENDING`

- **Option A (Recommended):** **No** — once released (`IN_PRODUCTION`, first op `READY`), it cannot be un-released back to `AWAITING_REPLACEMENT_RELEASE` (normal SC cancel or Phase 33 PM controls apply if needed).
  - *Consequence:* Keeps state machine monotonic and avoids conflicts if an operator already opened/started op 1.
- **Option B:** Allow un-release while op 1 is still `READY` (not `OPENED`).
  - *Consequence:* Adds reverse state transition and race-condition guards.

---

## Q32-5. Bulk Release Limit & Same-SC Rule

**Status:** `PENDING`

- **Option A (Recommended):** **1–150 pieces, any Size Cards, all-or-nothing**, set-based SQL with `Idempotency-Key`.
  - *Consequence:* Matches Phase 29/30 bulk execution limit (`150`) and lets PM release replacements across multiple SCs in one action.
- **Option B:** Require all pieces in a bulk release to belong to the same SC.
  - *Consequence:* Forces PM to submit separate requests per SC.

---

## Q32-6. Concession (`CONTINUE`) Execution Behavior

**Status:** `PENDING`

`QcExceptionController#decide` already records `PmDispositionType.CONTINUE` (`DECIDED`), but no execution path exists yet.

- **Option A (Recommended):** **Add `CONTINUE` execution** (`ExecutionType.CONTINUE`, single + bulk `1..150` via `POST /api/v1/qc/exceptions/execute`):
  1. Failed `piece_operations` row: `FAILED` → `CONCESSION_ACCEPTED`
  2. `qc_exceptions` row: `DECIDED` → `EXECUTED` (or `RESOLVED`)
  3. Next `PENDING` operation on the piece (by `step_order`): `PENDING` → `READY`, and piece: `ON_HOLD_QC_FAILED` → `IN_PRODUCTION` (or if no next `PENDING` op exists, piece → `COMPLETED` and `markDoneIfCompleted` runs).
  - *Consequence:* Uniform 2-step `decide` → `execute` flow across all 4 dispositions, with full audit and bulk support.
- **Option B:** Auto-execute `CONTINUE` immediately when `decide(CONTINUE)` is called (no separate `execute` call).
  - *Consequence:* Breaks symmetry with `EXTRA_PROCESS`, `RETURN`, and `REJECT_AND_RESTART`, and prevents changing `CONTINUE` before execution.

---

## Q32-7. Operation Bypass (`BYPASSED`): Phase 32 vs Phase 33

**Status:** `PENDING`

`piece_operations.chk_piece_operations_status` (`V017:70`, `V035:28`) already allows `'BYPASSED'`, and `JdbcQcExecutionRepository` treats `'BYPASSED'` as terminal. `MASTER_PHASE_LIST.md:58` lists Phase 33 ("PM operation controls: Add, skip, resequence, and reopen operations with mandatory reason").

- **Option A (Recommended):** **Keep operation bypass/skip in Phase 33** (`PM operation controls`), and keep Phase 32 focused on **Replacement Release** and **Concession (`CONTINUE`)** only.
  - *Consequence:* Avoids duplicating/splitting PM operation-control UX and rules across Phase 32 and Phase 33.
- **Option B:** Build a PM `bypass` endpoint (`PENDING`/`READY`/`FAILED` → `BYPASSED` with mandatory reason) inside Phase 32 now.
  - *Consequence:* Delivers bypass earlier, at the cost of expanding Phase 32 scope.
