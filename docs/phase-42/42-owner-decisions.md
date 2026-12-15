# Phase 42 — Owner Decisions (Reconciliation)

**Status:** ALL PENDING  
**Date:** 2026-12-15

---

### Q42-1: Backend only in Phase 42, or backend plus the screen?
- **Options:**
  - **A (Recommended):** Backend APIs/jobs only in Phase 42; UI screen built in Phase 43/44 (consistent with `docs/updates/2026-12-12-flexible-routing.md:88` and the rest of the roadmap).
  - **B:** Build both backend and frontend screen in Phase 42.
- **Consequences:** Option A keeps frontend work aligned with Phase 43 role-page standards; Option B delivers the UI immediately but mixes backend and frontend phases.

### Q42-2: Live comparison on request, scheduled job with saved results, or both?
- **Options:**
  - **A (Recommended):** Both — scheduled/periodic snapshot job saving `reconciliation_runs` / `reconciliation_items` for fast dashboard/history, plus an on-demand "Run Reconciliation Now" trigger for Admin/PM.
  - **B:** Live comparison on request only (no persisted history).
  - **C:** Scheduled job only.
- **Consequences:** Live-only queries across `sc_headers`, `rm_inbox_events`, `vendor_dc_trackers`, and `outbox_events` can be heavy; saving results enables trend tracking and acknowledgement state.

### Q42-3: View only, or acknowledge/resolve with a reason?
- **Options:**
  - **A (Recommended):** Acknowledge / resolve with a mandatory reason (e.g., `note >= 10` chars, matching `RmAttentionController` in `18.4-attention-notes.md:30-31`) for items not already backed by an existing attention queue, while linking directly to existing attention/outbox endpoints for items that are.
  - **B:** View only (all actions happen in existing attention/outbox screens).
- **Consequences:** Option A prevents repeated false alarms on accepted variances; Option B is simpler but leaves no way to clear reconciliation-specific mismatches.

### Q42-4: Which roles can view and act?
- **Options:**
  - **A (Recommended):** View: `Admin`, `PM`, `Management` (`INTEGRATION_STATUS_VIEW` or new `RECONCILIATION_VIEW`). Act (trigger run / acknowledge / resolve): `Admin` and `PM` (`RECONCILIATION_MANAGE` / `SC_RM_IMPORT` / `INTEGRATION_SYNC_MANAGE`).
  - **B:** `Admin` only for both view and act.
- **Consequences:** `PM` needs visibility into SC/vendor/material mismatches to coordinate with RM; `Management` benefits from read-only visibility.

### Q42-5: Which mismatch types to include, including material issue and vendor DC?
- **Options:**
  - **A (Recommended):** Include all 6 categories: (1) SC missing in Production, (2) SC missing in RM, (3) SC quantity/item mismatch, (4) Material issue mismatch, (5) Vendor DC mismatch (qty/status/unlinked), (6) Unsent/ambiguous ECR exceptions.
  - **B:** SCs and ECR only (exclude Material Issue and Vendor DC).
- **Consequences:** Option A satisfies `FEAT-049` and `35-carry-over.md:10`; Option B leaves material gate and vendor DC discrepancies invisible.

### Q42-6: How to treat pre-go-live SCs, cancelled SCs, set splits (HM/LM), and SC revisions so they are not false mismatches?
- **Options:**
  - **A (Recommended):**
    - **Pre-go-live / manual / Excel SCs** (`rm_sc_id IS NULL`): exclude from RM-side checks.
    - **Cancelled SCs** (`status = 'CANCELLED'`): exclude from SC/material/DC mismatch checks (and note `Q31-15`: pre-existing outbox rows still send).
    - **Set splits (`HM`/`LM`)**: compare `HM + LM` sum against RM `targetQuantity` / `rmItem.quantity`.
    - **SC revisions**: if an open `PROPOSED` `sc_revisions` row exists, surface as "Pending Revision Review" rather than a raw mismatch.
  - **B:** Flag all differences raw without filtering.
- **Consequences:** Option B will flood the screen with false positives.

### Q42-7: What does "missing in RM" mean, given the connector only knows what it polled?
- **Options:**
  - **A (Recommended):** "Missing in latest full RM poll" (leveraging `rm_sc_registry` + `PT10M` absence grace period from `18.5-revision-notes.md:26`), clearly labelled as *"Not seen in latest RM poll"* rather than claiming absolute deletion in RM.
  - **B:** Treat any absence as deleted in RM.
- **Consequences:** Production is read-only to RM and cannot query RM synchronously per row; Option A is honest about connector semantics.

### Q42-8: Is ECR checked from Production's outbox only, or is an ECR change wanted?
- **Options:**
  - **A (Recommended):** Production's `outbox_events` and `qc_exceptions` only (`PENDING`, `DEAD_LETTER`, `AMBIGUOUS_TIMEOUT`, `SENT` without `ecr_report_number`), per `BR-062` and `31-carry-over.md:3-4`.
  - **B:** Request a read-back/reconciliation API in the ECR repository.
- **Consequences:** Option B requires cross-repo changes outside this repository (`SKILLS.md:84`).

### Q42-9: Should mismatches raise notifications or appear in reports/dashboard?
- **Options:**
  - **A (Recommended):** Surface summary counts on the Admin/PM dashboard and allow optional scheduled summary notifications for `HIGH`/critical mismatches (no per-row notification spam).
  - **B:** Reconciliation screen only (no notifications, no dashboard widget).
- **Consequences:** Option A ensures critical integration drifts (e.g., `DEAD_LETTER` ECR or missing SCs) are noticed promptly without alert fatigue.

---

## Proposed Split for Phase 42.2 Onwards

- **42.2 — Schema & Domain Model:** Flyway migration for `reconciliation_runs` and `reconciliation_items` (if persisted per `Q42-2`), enums, and permission codes.
- **42.3 — Reconciliation Engine:** Read-only comparison services across `sc_headers`/`sc_products`, `rm_inbox_events`/`rm_sc_registry`, `vendor_dc_trackers`, and `outbox_events`/`qc_exceptions`, with false-positive filters (`Q42-6`).
- **42.4 — API & Integration:** `ReconciliationController`, DTOs, OpenAPI spec, acknowledge/resolve endpoints (`Q42-3`), and scheduled job (`Q42-2`).
- **42.5 — Tests & Gate:** Unit, integration, security/permission, and architecture boundary tests.
