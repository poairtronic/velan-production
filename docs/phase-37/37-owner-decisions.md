# Phase 37 — Owner Decisions (`Q37-1` – `Q37-12`)

**Phase:** 37 (Notifications)  
**Date:** 2026-12-12  
**Status:** **OPEN** — awaiting owner answers before `37.2`+ implementation.

---

| ID | Topic | Options & Consequences | Recommendation | Status |
| --- | --- | --- | --- | --- |
| **Q37-1** | **Recipient rules** (role, section, assigned operator, SC owner) | **A:** Role-based from policy matrix, scoped by `user_sections` for `OPERATOR`/`QC` and `daily_priority_entries.operator_id` for assigned work.<br>**B:** Role-only broadcast (all users of that role, no section/assignee filter). | **Option A** (prevents noisy cross-section alerts for operators/QC). | OPEN |
| **Q37-2** | **Visibility** (who can see which notifications) | **A:** Strict per-user `notification_recipients` rows only; `ADMIN` sees policy, not other users' inboxes.<br>**B:** `ADMIN` can also inspect any user's notification inbox. | **Option A** (clean privacy & simple `user_id = :me` query). | OPEN |
| **Q37-3** | **Priority levels** | **A:** 4 levels per `FR-015`: `CRITICAL`, `HIGH`, `NORMAL`, `LOW`.<br>**B:** 3 levels (`HIGH`, `NORMAL`, `LOW`). | **Option A** (matches `docs/phase-1/02_SRS.md:153`). | OPEN |
| **Q37-4** | **Grouping of bulk events** (16 × 150 pieces) | **A:** One grouped notification per bulk call / product / SC (with count in body).<br>**B:** One notification per piece. | **Option A** (prevents 2,400-row storms per SC). | OPEN |
| **Q37-5** | **Read/unread & dismiss** | **A:** `is_read` + `is_dismissed` (dismiss hides from inbox; `read-all` marks all unread as read).<br>**B:** Read/unread only (no dismiss). | **Option A** (keeps inbox clean while preserving read history). | OPEN |
| **Q37-6** | **Retention period** | **A:** 30 days default (`expires_at = created_at + 30d`), cleaned by scheduled sweep.<br>**B:** 90 days.<br>**C:** Keep forever. | **Option A** (30 days keeps table small; audit logs hold permanent history). | OPEN |
| **Q37-7** | **Delivery: SSE vs. Polling** | **A:** SSE (`SseEmitter`) + 30s–60s polling fallback.<br>**B:** Polling-only (`unread-count` every 30s–60s) in Phase 37. | **Option A** (satisfies `Q22-6` SSE carry-over with safe fallback). | OPEN |
| **Q37-8** | **Per-user mute** | **A:** No self-mute; only `ADMIN` can toggle per-user overrides (`FR-015`).<br>**B:** Users can mute `LOW`/`NORMAL` themselves. | **Option A** (strictly matches `02_SRS.md:154`). | OPEN |
| **Q37-9** | **Admin policy screen scope** | **A:** Event × Role matrix (enabled + default priority) + per-user enable/disable overrides.<br>**B:** Event × Role matrix only (no per-user overrides in v1). | **Option A** (matches `PermissionCatalog` `NOTIFICATION_SETTINGS_MANAGE`). | OPEN |
| **Q37-10** | **Attention items -> notifications** | **A:** Keep attention queues separate; emit one notification when a new attention item is raised.<br>**B:** Replace attention queues with notifications.<br>**C:** No notifications for attention items. | **Option A** (attention queues stay actionable; notifications alert PM). | OPEN |
| **Q37-11** | **Which operational events notify in v1** | **A:** All 6 key events: QC pending disposition, material ready/reduced, vendor DC returned/issue, ECR failed (`DEAD_LETTER`/`AMBIGUOUS_TIMEOUT`), replacement awaiting release, SC delivered.<br>**B:** Subset only (e.g. material ready + QC pending + SC delivered). | **Option A** (covers all carry-overs from Phases 22, 23, 31, 32, 35, 36). | OPEN |
| **Q37-12** | **Daily priority list publish/update (`Q23-9`)** | **A:** Notify assigned `OPERATOR` when PM adds/removes/reorders their daily priority list.<br>**B:** Keep silent (operator checks worklist). | **Option A** (resolves `Q23-9` carry-over). | OPEN |
