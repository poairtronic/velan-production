# Phase 38 — Owner Decisions

All questions `Q38-1` through `Q38-5` are **RESOLVED** by Owner Decisions `D1`–`D10` (2026-12-14).

## Recorded Decisions

| ID | Decision |
| :--- | :--- |
| `D1` | SMTP on port 587 with STARTTLS. All settings from environment variables. |
| `D2` | From address and credentials from env vars. Nothing secret in the repo. |
| `D3` | Email on/off per event type, Admin only, all OFF by default. |
| `D4` | Recipients = the resolved in-app recipients. Missing or invalid email: skip, log the user id, never fail the in-app notification. |
| `D5` | No user self-service opt-out. |
| `D6` | Immediate, one email per notification per recipient. |
| `D7` | Retry after 1m, 5m, 30m, 2h, then `DEAD_LETTER` (5 attempts). Permanent SMTP error: `DEAD_LETTER`. Outcome unknown after data was sent: `AMBIGUOUS`, no auto retry. Stale `IN_FLIGHT`: `AMBIGUOUS`. |
| `D8` | Retention 30 days. |
| `D9` | Mode `DISABLED` (default) \| `FAKE` \| `LIVE`. `DISABLED` queues nothing. `FAKE` is refused in `prod`. `LIVE` fails at startup if config is missing. |
| `D10` | Plain text email only. |

## Resolution of 38.1 Open Questions

- `Q38-1` → Answered by `D3` (`email_event_settings` per event type, all OFF by default).
- `Q38-2` → Answered by `S1` (`email_outbox.notification_id` FK to `notifications(id) ON DELETE CASCADE`, unique `(notification_id, recipient_user_id)`).
- `Q38-3` → Answered by `D4` (skip missing/invalid email, log user id, never fail in-app notification).
- `Q38-4` → Answered by `D10` (plain text email only).
- `Q38-5` → Answered by `D1` & `D2` (`SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_FROM`).
