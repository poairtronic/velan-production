# Phase 37 — Carry-Over Items

1. **Derived-on-read `AttentionType` (`CAPACITY_CONFLICT`, `RETURNED_AWAITING_QC`, `OPEN_DC_ON_CANCELLED_SC`):** No in-app notification in v1; surfaced on attention views and Phase 39 dashboard.
2. **Q-B role-level module access:** `RecipientResolver` checks `user_module_overrides` (`access_mode = 'DENY'`); a later change to role-level module access is not dynamically reflected in `RecipientResolver`.
3. **SSE:** Single-instance `SseEmitter` only (no multi-instance pub/sub in v1); polling via `GET /api/v1/notifications/unread-count` works independently.
4. **i18n:** Notification `title` and `body` are fixed English templates rendered at write time (`Q-D`); no localization in v1.
5. **Phase 38 (Email/SMTP) reuse:** Phase 38 can reuse `notifications`, `metadata_json`, `notification_policy_rules`, and `user_notification_overrides` without schema rework.
6. **Frontend (Phases 43–44):** Bell icon, inbox drawer, and Admin policy matrix UI belong to Phases 43–44.
7. **Feature flags:** `app.notifications.enabled` and retention job default to `false` and must be enabled per environment.
8. **Consolidated Neon Gate:** Phases 33–37 (`V038`–`V050`) remain unverified on Neon `dev` until the consolidated gate run.
