# S0 Backend Manual Test Checklist (Swagger)

1. **D1 (Schedule -> Operator opens directly):**
   - As `PM`: `POST /api/v1/pm/waiting-queue/schedule` with `pieceOperationIds`, `operatorId`, `machineId` -> `200 OK`, operation becomes `READY` and `daily_priority_entries` row is auto-created.
   - As `OPERATOR`: `GET /api/v1/worklists/operator` -> `200 OK`, shows only scheduled jobs.
   - As `OPERATOR`: `POST /api/v1/piece-operations/open` -> `200 OK`.
   - As `PM`: unschedule (`WaitingQueueService.unschedule`) with `reason >= 10 chars` -> `200 OK`, `scheduled_at = NULL` and `daily_priority_entries` removed; blocked (`409 Conflict`) if any operator value (draft or submitted) exists.
   - As `PM`: reassign (`WaitingQueueService.reassign`) with `reason >= 10 chars` -> `200 OK`, `scheduled_at = now` and `daily_priority_entries` updated; blocked (`409 Conflict`) if any operator value exists.
2. **D3 (`QcExceptionController` read endpoints):**
   - As `PM` or `QC`: `GET /api/v1/qc/exceptions` and `GET /api/v1/qc/exceptions/{id}` -> `200 OK`.
   - As `OPERATOR` or `MANAGEMENT`: `GET /api/v1/qc/exceptions` -> `403 Forbidden`.
3. **D4 (`Worklist` board):**
   - As `PM`: `GET /api/v1/worklists/board` and `GET /api/v1/worklists/board/pieces` -> `200 OK`.
   - As `OPERATOR`: `403 Forbidden` (via `@PreAuthorize`).
4. **D8 (Tolerance & Warnings):**
   - As `OPERATOR`: submit static mismatch -> `200 OK` (not blocked).
   - As `QC`: submit static mismatch -> piece `PASSED`; submit dynamic out-of-range -> piece `FAILED`.
5. **D9 (`ACCEPT_AS_IS` disposition):**
   - As `PM`: `POST /api/v1/qc/exceptions/{id}/disposition` with `disposition = "ACCEPT_AS_IS"` and `reason.length >= 10` -> `200 OK`.
6. **D10 (`TEMPLATE_MANAGE` for `DESIGNER`):**
   - As `DESIGNER`: `POST /api/v1/process-templates` -> `201 Created` / `200 OK`.
7. **SSE Ticket + Stream:**
   - `POST /api/v1/notifications/sse-ticket` -> `200 OK` (ticket).
   - `GET /api/v1/notifications/stream?ticket=...` -> `200 OK` (`text/event-stream`).
