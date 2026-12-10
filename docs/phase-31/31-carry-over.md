# Phase 31 — Carry-Over Items for Phase 32 & Operations

1. **Phase 32 (`Replacement release` — PO RULE 2026-12-10):**
   - ECR is send-only. Nothing comes back from ECR or RM to drive production. `qc_exceptions.ecr_status` (`SENT`, `DEAD_LETTER`, `AMBIGUOUS_TIMEOUT`, `RESOLVED_MANUALLY`, etc.) and `ecr_report_number` are information only and never block or release a piece.
   - The old rule ("replacement released when RM issues ECR-module material, matched by `ecr_report_number`") is **DROPPED**.
   - Replacement pieces in `AWAITING_REPLACEMENT_RELEASE` are released manually by the PM (or PM adds `EXTRA_PROCESS`/`RETURN` manually).
2. **Pre-Go-Live Cancelled SC + Existing Outbox Row (`Q31-15` / `Q31-16`):**
   - Exceptions whose SC is `CANCELLED` are never newly enqueued (`sh.status <> 'CANCELLED'`). If an outbox row was already enqueued *before* the SC was cancelled, the dispatcher still sends it as-is (no cancellation hook on `outbox_events` in Phase 31).
3. **Database Gate Execution (`31.6`):**
   - Run the 6 develop-only DB test classes in [31.6-db-gate-plan.md](31.6-db-gate-plan.md) against a Neon dev branch once `V034`–`V037` are ready to verify.
   - DB gate note: the six 31.6 DB classes are single multi-scenario methods; split them into one method per scenario before or during the consolidated DB gate.
4. **Live ECR Smoke Test:**
   - Execute [31-ecr-live-smoke-checklist.md](31-ecr-live-smoke-checklist.md) in an ECR test environment before switching `ECR_SEND_MODE` to `LIVE`.
