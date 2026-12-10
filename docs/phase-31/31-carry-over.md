# Phase 31 — Carry-Over Items for Phase 32 & Operations

1. **Phase 32 (`Replacement release gate`):**
   - Match RM material issue records by `qc_exceptions.ecr_report_number` (renamed from `ecr_reference` in `V037`, `VARCHAR(128) NULL`).
   - Both `ecr_status = 'SENT'` and `ecr_status = 'RESOLVED_MANUALLY'` count as valid ECR report numbers for replacement release matching.
   - OPEN for phase 32 (Po to decide): what happens to a replacement piece in `AWAITING_REPLACEMENT_RELEASE` when its ECR report is `DEAD_LETTER` or `AMBIGUOUS_TIMEOUT` for a long time. Current rule (Po): a replacement is released only when RM reports the ECR-module material as issued, matched by `qc_exceptions.ecr_report_number` (`SENT` or `RESOLVED_MANUALLY`). No manual PM release exists or is decided.
2. **Pre-Go-Live Cancelled SC + Existing Outbox Row (`Q31-15` / `Q31-16`):**
   - Exceptions whose SC is `CANCELLED` are never newly enqueued (`sh.status <> 'CANCELLED'`). If an outbox row was already enqueued *before* the SC was cancelled, the dispatcher still sends it as-is (no cancellation hook on `outbox_events` in Phase 31).
3. **Database Gate Execution (`31.6`):**
   - Run the 6 develop-only DB test classes in [31.6-db-gate-plan.md](31.6-db-gate-plan.md) against a Neon dev branch once `V034`–`V037` are ready to verify.
   - DB gate note: the six 31.6 DB classes are single multi-scenario methods; split them into one method per scenario before or during the consolidated DB gate.
4. **Live ECR Smoke Test:**
   - Execute [31-ecr-live-smoke-checklist.md](31-ecr-live-smoke-checklist.md) in an ECR test environment before switching `ECR_SEND_MODE` to `LIVE`.
