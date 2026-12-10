# Phase 31 — Carry-Over Items for Phase 32 & Operations

1. **Phase 32 (`Replacement release gate`):**
   - Match RM material issue records by `qc_exceptions.ecr_report_number` (renamed from `ecr_reference` in `V037`, `VARCHAR(128) NULL`).
   - Both `ecr_status = 'SENT'` and `ecr_status = 'RESOLVED_MANUALLY'` count as valid ECR report numbers for replacement release matching.
   - If `ecr_status` is `PENDING`, `DEAD_LETTER`, or `AMBIGUOUS_TIMEOUT` (or `NULL` due to missing PO), PM can still manually release the replacement piece per `D-08` / `Q14-7`.
2. **Pre-Go-Live Cancelled SC + Existing Outbox Row (`Q31-15` / `Q31-16`):**
   - Exceptions whose SC is `CANCELLED` are never newly enqueued (`sh.status <> 'CANCELLED'`). If an outbox row was already enqueued *before* the SC was cancelled, the dispatcher still sends it as-is (no cancellation hook on `outbox_events` in Phase 31).
3. **Database Gate Execution (`31.6`):**
   - Run the 6 develop-only DB test classes in [31.6-db-gate-plan.md](31.6-db-gate-plan.md) against a Neon dev branch once `V034`–`V037` are ready to verify.
4. **Live ECR Smoke Test:**
   - Execute [31-ecr-live-smoke-checklist.md](31-ecr-live-smoke-checklist.md) in an ECR test environment before switching `ECR_SEND_MODE` to `LIVE`.
