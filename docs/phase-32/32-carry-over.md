# Phase 32 — Carry-Over Items

**Date:** 2026-12-10  
**Phase:** 32 (`Replacement release, concession & bypass`)

---

## 1. D-10 Automatic Completion (`Packed` / `Delivered`) -> Phase 36

- **Rule (D-10):** A piece/product is marked `Packed` once every operation of all its pieces is completed; when all products of the Size Card are completed, the Size Card is automatically `Delivered` (no packing/dispatch step).
- **Owner phase:** **Phase 36 — `Completion engine`** (`NOT STARTED`, `docs/MASTER_PHASE_LIST.md:61`, `docs/phase-1/15_Application_Master_Plan.md:69-71, 124, 152`).
- **Carry-over:** Phase 32 (`CONTINUE` on last step) sets `pieces.status = 'COMPLETED'` and writes `PIECE_COMPLETED`, and calls `DailyPriorityEntryCompletionPort.markDoneIfCompleted(...)`. Phase 36 will wire the automatic product-`Packed` and Size Card-`Delivered` transitions across normal QC pass and `CONTINUE` piece completion.

---

## 2. Operation Bypass (`BYPASSED`) -> Phase 33

- **Decision (`Q32-7`):** Operation bypass (`piece_operations.status = 'BYPASSED'`) is owned by **Phase 33 (`PM operation controls`)**, not Phase 32.

---

## 3. Consolidated DB Gate (Phases 27–32)

- Run `docs/phase-32/32.6-db-gate-plan.md` (`ReplacementReleaseDbTests`, `ContinueExecutionDbTests`, `Phase32VolumeDbTests`) against an isolated Neon dev schema with `REQUIRE_DB_TESTS=true` (and `RUN_PHASE32_VOLUME=true` for volume).
