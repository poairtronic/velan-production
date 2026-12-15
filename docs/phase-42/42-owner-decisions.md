# Phase 42 — Owner Decisions (Reconciliation)

**Status:** Q42-1..Q42-9 DECIDED; Q42-10 PENDING  
**Date:** 2026-12-15

---

### Q42-1: Backend only in Phase 42, or backend plus the screen?
- **Decision:** **A** — Backend APIs/jobs only in Phase 42; UI screen built in Phase 43/44.

### Q42-2: Live comparison on request, scheduled job with saved results, or both?
- **Decision:** **A** — Both: one scheduled run daily plus an on-demand trigger; retain 30 days of runs.

### Q42-3: View only, or acknowledge/resolve with a reason?
- **Decision:** **A** — Acknowledge / resolve with a mandatory reason. An acknowledged item automatically reopens if its compared values change.

### Q42-4: Which roles can view and act?
- **Decision:** View and acknowledge: **Admin and PM only**. Management has no access to reconciliation items. ECR retry/resolve keep their current permissions (`INTEGRATION_SYNC_MANAGE`).

### Q42-5: Which mismatch types to include, including material issue and vendor DC?
- **Decision:** **A** — Include all 6 categories (SC missing in Production, SC missing in RM, SC quantity/item mismatch, Material issue mismatch, Vendor DC mismatch, Unsent/ambiguous ECR exceptions). Material compares issued yes/no only. No DC deletion detection.

### Q42-6: How to treat pre-go-live SCs, cancelled SCs, set splits (HM/LM), and SC revisions so they are not false mismatches?
- **Decision:** **A**, plus:
  - Exclude `rm_sc_registry` rows with `is_baseline = true` and `imported_sc_id IS NULL`.
  - Match manual/Excel SCs by `sc_number` before reporting "missing in Production".
  - Exclude `CANCELLED` SCs from SC/material/DC mismatch checks.
  - Set halves: `HM + LM = RM quantity`.
  - Open `PROPOSED` `sc_revisions` surfaced as pending revision review rather than raw mismatch.

### Q42-7: What does "missing in RM" mean, given the connector only knows what it polled?
- **Decision:** **A** — Reuse the existing `RM_SC_DELETED` attention; no second absence check.

### Q42-8: Is ECR checked from Production's outbox only, or is an ECR change wanted?
- **Decision:** **A** — Production's `outbox_events` and `qc_exceptions` only. Flag `PENDING` only when older than 30 minutes.

### Q42-9: Should mismatches raise notifications or appear in reports/dashboard?
- **Decision:** Counts on the Admin/PM dashboard, in-app notification only for new high-severity items, no email.

### Q42-10: Severity of each mismatch type? *(PENDING)*
- **Options:**
  - **A (Recommended):**
    - **HIGH:** `ECR_DEAD_LETTER`, `ECR_AMBIGUOUS_TIMEOUT`, `SC_MISSING_IN_PRODUCTION`, `SC_QUANTITY_MISMATCH`, `VENDOR_DC_QTY_MISMATCH`
    - **MEDIUM:** `MATERIAL_ISSUE_MISMATCH`, `ECR_PENDING_STALE` (> 30 min), `VENDOR_DC_UNLINKED`, `SC_MISSING_IN_RM` (`RM_SC_DELETED`)
    - **LOW:** `SC_PENDING_REVISION` (already tracked in `sc_revisions`)
  - **B:** All mismatches `HIGH` except `SC_PENDING_REVISION` (`LOW`).
  - **C:** Flat `MEDIUM` for all items (no severity distinction).
- **Consequences:** Option A aligns in-app notifications (`Q42-9`) with actionable data-integrity or delivery-failure risks without flooding Admin/PM with alerts for expected pending revisions.

---

## Proposed Split for Phase 42.2 Onwards

- **42.2 — Schema, Domain & Permissions:** Flyway migration for `reconciliation_runs` / `reconciliation_items` (with 30-day retention), domain enums, and permissions.
- **42.3 — RM SC, Quantity & Material Checks:** Comparison engine for SCs, set halves (`HM + LM`), baseline/manual/cancelled exclusions, and material issued yes/no.
- **42.4 — Vendor DC & ECR Checks:** Comparison engine for vendor DCs (no deletion detection) and ECR outbox (`PENDING > 30m`, `DEAD_LETTER`, `AMBIGUOUS_TIMEOUT`).
- **42.5 — APIs, Schedule & Dashboard Counts:** `ReconciliationController`, acknowledge/reopen logic, daily schedule + on-demand trigger, dashboard counts, and in-app notifications for new `HIGH` items.
- **42.6 — Tests & Gate:** Unit, integration, security/permission, and architecture boundary tests.
