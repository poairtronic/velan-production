# Phase 14 — Carry-Over Register

## Phase 14 (In Progress)

- **14.5 (Outbox Dispatcher):**
  - `redrive(now)` resets `attempts` to `0` so manually re-driven events get a fresh 4-retry budget, while writing an audit row (`audit_logs`) recording the prior attempt count.
  - Sweeper recovers stale `IN_FLIGHT` rows (older than `app.integration.ecr.stale-in-flight-after`, default `PT2M`) by transitioning them to `AMBIGUOUS_TIMEOUT` (never auto-retrying per `BR-062`).
- **14.6 (Admin Outbox API):**
  - Manual re-drive (`POST /outbox/{id}/retry`) of an `AMBIGUOUS_TIMEOUT` row requires an explicit Admin confirmation field attesting that ECR was checked and has no existing report for that exception.
- **14.7 (Gate):**
  - Update `MigrationTests` expected migration count (`21` → `22`) and run full backend verification (`.\mvnw.cmd -B verify`).
  - Live smoke test requires an ECR test environment (or a clearly labelled dummy Size Card that is rejected afterwards) plus `ECR_API_BASE_URL` and `ECR_INTERNAL_SECRET`.

## Phase 31 (ECR Exception Sending)

- Persist the `reportNumber` returned by ECR (`outbox_events.ecr_report_number`) onto `qc_exceptions.ecr_reference` (and update `qc_exceptions.ecr_status`) when outbox delivery or manual Admin resolution succeeds.

## Phase 32 (Replacement Release Gate)

- A replacement piece stays blocked until RM reports the ECR-module material as issued; production work stays committed when ECR delivery fails; how a replacement is released when ECR delivery permanently fails is decided in Phase 32 and must not be assumed now.

## Phase 42 (Reconciliation Screen)

- Read `outbox_events` (`status`, `attempts`, `last_error`, `last_http_status`, `ecr_report_number`) to surface unsent, dead-lettered, or ambiguous-timeout exceptions for cross-system reconciliation.
