# Phase 42 — Owner Decisions (Reconciliation)

**Status:** ALL DECIDED (Q42-1..Q42-10)  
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

### Q42-10: Severity of each mismatch type?

- **Decision:** **A** with owner adjustments:
  - **HIGH:** `ECR_DEAD_LETTER`, `ECR_AMBIGUOUS_TIMEOUT`, `SC_MISSING_IN_PRODUCTION`, `SC_QUANTITY_MISMATCH`, `VENDOR_DC_QTY_MISMATCH`, `SC_MISSING_IN_RM`
  - **MEDIUM:** `MATERIAL_ISSUE_MISMATCH`, `ECR_PENDING_STALE` (> 30 min), `ECR_SENT_NO_REPORT`, `VENDOR_DC_UNLINKED`, `VENDOR_DC_STATUS_MISMATCH`
  - **LOW:** `SC_PENDING_REVISION` (already tracked in `sc_revisions`)

### Q42-11: Production shows material issued (`material_issued = true`), but RM has no `MATERIAL_ISSUE` record?
- **Decision:** **A** (`MATERIAL_ISSUE_MISMATCH`), with two guards:
  1. Compare only Size Cards linked to RM (`rm_sc_ref` set, or matched to an RM SC by `sc_number`). Purely manual/Excel SCs are never flagged.
  2. Run the material check only if the `MATERIAL_ISSUE` poll has succeeded at least once (`rm_sync_cursors`).

### Q42-12: Missing SC (`SC_MISSING_IN_PRODUCTION`) that already has an open `rm_intake_attention` item?
- **Decision:** **A** — Show it as a finding and include the open attention item's ID in the finding detail.

### Q42-13: RM `ScStatus` eligibility for `SC_MISSING_IN_PRODUCTION`?
- **Decision:** **C** — Applies to non-baseline, not-imported SCs that:
  - are `SUBMITTED` or `STORES_PENDING` in RM, or
  - have an open intake attention item, whatever their non-`DRAFT`, non-`REJECTED` RM status.
  Other statuses stay in the "available for import" list and are not mismatches.

### Q42-14: Exact definition of the three Vendor DC mismatch types?
- **Decision:** **C** —
  - Match RM lines to trackers only by `(rm_dc_id, rm_dc_line_key)` (no `dc_number` fallback; `source = 'RM'` rows only).
  - `VENDOR_DC_QTY_MISMATCH`: `SUM(quantity_sent)` across all rows of the line != RM dispatched quantity, or `rm_received_qty` != RM received quantity (`rm_received_qty` compared once per line, never summed).
  - `VENDOR_DC_STATUS_MISMATCH`: RM return status != tracker `rm_return_status` only (do not compare tracker `status`; skip `SHORT_CLOSED` and `CANCELLED` trackers).
  - `VENDOR_DC_UNLINKED`: newest RM line with no tracker row.

### Q42-15: How are pre-cutover DCs, manual DCs, and DCs with open attention treated?
- **Decision:** **C** —
  - Manual trackers (`source = 'MANUAL'`) are excluded.
  - Cancelled SCs are excluded.
  - Pre-cutover lines (`rmCreatedAt`, else `first_seen_at`, before `vendor_dc_cutover_at`) not imported are excluded; if `vendor_dc_cutover_at` is null, skip `VENDOR_DC_UNLINKED`.
  - Lines whose attention item was `DISMISSED` by PM are excluded.
  - Other open attention: report the finding with `attentionId` in `detail`.

### Q42-16: How should the first-ever completed run notify?
- **Decision:** **B** — After each completed run (scheduled or manual, including the first), send one summary in-app notification to each `ADMIN` and `PM` only if there are new `HIGH` items: `"N new high-severity reconciliation items"`. No per-item notifications, nothing if `N = 0`, nothing for failed runs, and acknowledged items are not counted. "New" means the fingerprint is in no earlier retained completed run.

---

## Proposed Split for Phase 42.2 Onwards

- **42.2 — Schema, Domain & Permissions:** Flyway migration for `reconciliation_runs` / `reconciliation_items` (with 30-day retention), domain enums, and permissions.
- **42.3 — RM SC, Quantity & Material Checks:** Comparison engine for SCs, set halves (`HM + LM`), baseline/manual/cancelled exclusions, and material issued yes/no.
- **42.4 — Vendor DC & ECR Checks:** Comparison engine for vendor DCs (no deletion detection) and ECR outbox (`PENDING > 30m`, `DEAD_LETTER`, `AMBIGUOUS_TIMEOUT`).
- **42.5 — APIs, Schedule & Dashboard Counts:** `ReconciliationController`, acknowledge/reopen logic, daily schedule + on-demand trigger, dashboard counts, and in-app notifications for new `HIGH` items.
- **42.6 — Tests & Gate:** Unit, integration, security/permission, and architecture boundary tests.
