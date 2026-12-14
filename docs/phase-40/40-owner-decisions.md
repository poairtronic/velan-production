# Phase 40 — Owner Decisions Required

**Status:** `CONFIRMED` — `Q40-1`–`Q40-10 = Option A`, `Q40-11` confirmed, `Q40-12 = Option A`.

---

### Q40-1: Report List & Contents
What reports should Phase 40 support beyond the daily 9 AM report?
- **Option A (Recommended):** Daily 9 AM Consolidated Excel Report (reusing Phase 39 Shop Floor, Vendor, Quality, SC Progress) + on-demand Excel export of the same workbook.
- **Option B:** Separate per-section Excel exports (Shop Floor, Vendor, Quality, SC Progress) in addition to the consolidated 9 AM report.
- **Option C:** Consolidated Excel + PDF export (`FEAT-037` mentions Excel/PDF).
- **Consequences:** Option A keeps scope tight and avoids PDF rendering complexity; Option C adds a PDF library and layout maintenance.
- **Status:** `CONFIRMED (Option A)`

---

### Q40-2: Recipients of the 9 AM Report
Who should receive the daily 9 AM report?
- **Option A (Recommended):** `MANAGEMENT` and `ADMIN` roles by default, configurable by `ADMIN` via notification/report policy.
- **Option B:** `MANAGEMENT`, `ADMIN`, and `PM` roles.
- **Option C:** Explicit `ADMIN`-managed recipient list (any user with `REPORTS_VIEW`).
- **Consequences:** Option A matches executive reporting (`MGT-US-005`); Option B includes PMs who already have live dashboard access.
- **Status:** `CONFIRMED (Option A)`

---

### Q40-3: Period Covered by the 9 AM Report
What time window does the 9 AM IST report cover?
- **Option A (Recommended):** Previous IST calendar day (`00:00:00` to `23:59:59` IST) for activity/events (rejections, rework, out-of-tolerance, completed pieces) + live snapshot as of 09:00 IST for current WIP/open DCs/SC progress.
- **Option B:** Rolling 24 hours (`09:00` yesterday to `09:00` today IST).
- **Option C:** Month-to-date (MTD) + yesterday's delta.
- **Consequences:** Option A aligns cleanly with IST calendar days (`DashboardFilter` IST dates); Option B splits calendar days.
- **Status:** `CONFIRMED (Option A)`

---

### Q40-4: Delivery Mechanism (Email, Download, or Both)
How should the 9 AM report be delivered?
- **Option A (Recommended):** Both — store in Cloudflare R2 for on-demand download **and** email as an `.xlsx` attachment via extended `SmtpMailGateway` (`MimeMessageHelper`).
- **Option B:** Store in R2 and email a download link only (no `SmtpMailGateway` attachment changes needed).
- **Option C:** Email `.xlsx` attachment only (no R2 storage or download history).
- **Consequences:** Option A satisfies `AC-027` / `MGT-US-005` directly and provides an audit/download trail; Option B avoids email size limits; Option C loses historical downloads.
- **Status:** `CONFIRMED (Option A)`

---

### Q40-5: Excel Layout & Charts
What sheets and charts should the `.xlsx` workbook contain?
- **Option A (Recommended):** 5 sheets: `Summary` (KPIs + bar/pie charts for piece status & SC progress), `Shop Floor`, `Vendor`, `Quality`, `SC Progress` — all matching Phase 39 dashboard totals.
- **Option B:** Single `Summary` sheet with charts + 1 raw data sheet.
- **Consequences:** Option A is clean, executive-ready, and maps 1:1 to Phase 39 sections; Option B is simpler but harder to read.
- **Status:** `CONFIRMED (Option A)`

---

### Q40-6: Non-Working Days (Sundays / Holidays)
Should the 9 AM report run on Sundays or holidays when there is no production?
- **Option A (Recommended):** Run every day (365 days/year) so Management sees current WIP, open vendor DCs, and pending QC even on non-working days.
- **Option B:** Skip Sundays (run Monday–Saturday).
- **Consequences:** Option A guarantees no gaps in daily snapshots; Option B requires holiday/calendar configuration (which belongs to Phase 41).
- **Status:** `CONFIRMED (Option A)`

---

### Q40-7: No-Data Days
What should happen if there are zero active SCs or zero events for the period?
- **Option A (Recommended):** Still generate and send the report with `0` counts and a clear "No activity recorded for period" note.
- **Option B:** Skip sending the email on zero-activity days, but still record the `daily_report_runs` row.
- **Consequences:** Option A confirms the job ran and nothing was missed; Option B risks ambiguity over whether the job failed.
- **Status:** `CONFIRMED (Option A)`

---

### Q40-8: Failure & Retry Policy
What should happen if report generation or email delivery fails at 09:00 IST?
- **Option A (Recommended):** Retry generation via the periodic catch-up sweep (e.g., every 15 min) up to a max window (e.g., 12:00 IST); email delivery uses the existing `EmailOutboxDispatcher` retry/backoff. Alert `ADMIN` on permanent failure.
- **Option B:** Single attempt at 09:00 IST; manual `ADMIN` re-trigger endpoint only.
- **Consequences:** Option A prevents missed days from transient Render/DB/SMTP hiccups; Option B requires manual intervention.
- **Status:** `CONFIRMED (Option A)`

---

### Q40-9: File Retention
How long should generated `.xlsx` report files be retained (if stored in R2 / DB)?
- **Option A (Recommended):** 90 days in R2, then cleaned up by a scheduled retention job (metadata row in `daily_report_runs` kept permanently).
- **Option B:** 30 days in R2.
- **Option C:** 365 days in R2.
- **Consequences:** Option A balances storage cost with quarterly audit needs.
- **Status:** `CONFIRMED (Option A)`

---

### Q40-10: Permissions
Which permission code should gate report viewing, downloading, and on-demand export?
- **Option A (Recommended):** Reuse `REPORTS_VIEW` (`PermissionCatalog.java:67`) for viewing/downloading reports (while `DASHBOARD_VIEW` gates the live dashboard), and restrict manual/re-trigger 9 AM generation to `ADMIN`.
- **Option B:** Introduce a new `REPORTS_EXPORT` permission for on-demand Excel downloads.
- **Consequences:** Option A reuses the existing `REPORTS_VIEW` grant already seeded in `V014`; Option B requires a new migration and role grant decisions.
- **Status:** `CONFIRMED (Option A)`

---

### Q40-11: Storage Disabled Handling
What should happen if file storage (`FileStoragePort`) is disabled when generating a scheduled 9 AM report?
- **Decision:** Mark the `daily_report_runs` row `FAILED`, alert `ADMIN` (via `NotificationProducerPort`), and send no email.
- **Status:** `CONFIRMED`

---

### Q40-12: Stored 9 AM Report Access (List & Download)
Stored 9 AM reports have full management scope. Which roles may list and download them?
- **Option A (Recommended):** `ADMIN` and `MANAGEMENT` only, and they also require `REPORTS_VIEW`. `PM`, `DESIGNER`, `OPERATOR`, and `QC` get `403`. A per-user `DENY` on the reports module still blocks access. An `ALLOW` override alone does not open stored reports to another role.
- **Option B:** `ADMIN`, `MANAGEMENT`, and `PM`.
- **Option C:** Any role with `REPORTS_VIEW`.
- **Status:** `CONFIRMED (Option A)`
