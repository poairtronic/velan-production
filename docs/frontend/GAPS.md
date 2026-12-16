# Frontend Gaps (Stage 7 - Oversight)

1. **Analytics (`/analytics`)**:
   - Stitch `management_analytics` widgets without a dedicated backend endpoint (e.g., custom chart series not present in `/api/v1/dashboard/summary`) were removed; `/analytics` renders the live `/api/v1/dashboard/summary` payload with `fromDate`, `toDate`, `scId`, `sectionId`, and `refresh`.
2. **Reconciliation (`/reconciliation`)**:
   - Backend has no `GET /api/v1/reconciliation/items` endpoint to list mismatch items/fingerprints; the UI provides `POST /api/v1/reconciliation/items/{fingerprint}/acknowledge` by fingerprint.
3. **Notification Policy (`/admin/notifications`)**:
   - Backend has no `GET` endpoint for `user_notification_overrides` (only `PUT` and `DELETE`).
