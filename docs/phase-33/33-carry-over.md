# Phase 33 — Carry-Over Items

**Date:** 2026-12-11  
**Phase:** 33 (`PM operation controls`)

---

1. **Develop-only DB gate not yet run:** `docs/phase-33/33.6-db-gate-plan.md` (`Phase33MigrationDbTests`, `OperationBypassDbTests`, `OperationReopenDbTests`, `OperationAddDbTests`, `OperationResequenceDbTests`, `TemplateApplyQ33DbTests`, `OperationControlApiDbTests`, `Phase33VolumeDbTests`) is written and skips without `REQUIRE_DB_TESTS=true`. `V038__operation_control.sql` has not been applied to `public`.
2. **Frontend UI:** PM operation control UI screens (add, bypass, resequence, reopen modals/actions) are deferred to **Phases 43–44**.
3. **`VENDOR` reopen in v1 (`Q33-15`):** Reopening `VENDOR` operations is blocked (`422`) in v1; revisit alongside **Phases 34–35** (vendor tracking manual entry & RM DC link).
