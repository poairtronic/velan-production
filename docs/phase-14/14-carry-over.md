# Phase 14 — Carry-Over Register

## Phase 14 (In Progress)

- **14.7 (Gate):** Update `MigrationTests` expected migration count (`21` → `22`) and verify full backend suite (`.\mvnw.cmd -B verify`).

## Phase 31 (ECR Exception Sending)

- Persist the `reportNumber` returned by ECR (`outbox_events.ecr_report_number`) onto `qc_exceptions.ecr_reference` (and update `qc_exceptions.ecr_status`) when outbox delivery or manual Admin resolution succeeds.

## Phase 32 (Replacement Release Gate)

- Decide replacement release behavior when ECR delivery permanently fails (`DEAD_LETTER` / `AMBIGUOUS_TIMEOUT`): shop-floor execution never waits for ECR (`D-09`), and PM can manually release replacement pieces (`D-08`).

## Phase 42 (Reconciliation Screen)

- Read `outbox_events` (`status`, `attempts`, `last_error`, `last_http_status`, `ecr_report_number`) to surface unsent, dead-lettered, or ambiguous-timeout exceptions for cross-system reconciliation.
