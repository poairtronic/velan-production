# Phase 20 — Owner Decisions (Po)

**Phase:** 20 (Files and drawings — Cloudflare R2 attachment management)  
**Date:** 2026-12-07  
**Status:** `Q20-1`–`Q20-12` **CONFIRMED BY PO**.

---

## Confirmed Decisions (`Q20-1` – `Q20-12`)

| ID | Topic | Confirmed Decision | Status |
| --- | --- | --- | --- |
| **Q20-1** | R2 client implementation | AWS SDK v2 `software.amazon.awssdk:s3` for Cloudflare R2 (added in `20.3`). | **CONFIRMED** |
| **Q20-2** | Allowed file types & max size | PDF, PNG, JPEG validated by magic bytes, max `20 MB` (`20,971,520` bytes). | **CONFIRMED** |
| **Q20-3** | Upload / download transport | Backend multipart upload + presigned `GET` URL (`5 min` TTL, `PT5M`). | **CONFIRMED** |
| **Q20-4** | `DRAWING_VIEW` role grants | Seed `DRAWING_VIEW` in `V029` for `ADMIN`, `PM`, `DESIGNER`, `OPERATOR`, `QC` (`MANAGEMENT` retains its `V014` grant; do not revoke). | **CONFIRMED** |
| **Q20-5** | Delete & replace authority | Delete by `ADMIN` (`RECORD_CANCEL_DELETE`) with reason `> 10` characters; replace by `DESIGNER` (`DRAWING_UPLOAD`) before production starts. | **CONFIRMED** |
| **Q20-6** | Module placement | `engineering` module. | **CONFIRMED** |
| **Q20-7** | Attachment scope | Drawings attach to a product in a Size Card (`sc_id`, `sc_product_id`, `product_id`) plus optional Size Card-level files (`sc_id`, `sc_product_id IS NULL`), using existing `drawing_documents` columns. | **CONFIRMED** |
| **Q20-8** | Replace versioning | Replace keeps the old file as superseded (`is_current = FALSE`, `superseded_at`, `superseded_by`, `superseded_by_drawing_id`); latest is current (`is_current = TRUE`, `version_no`). | **CONFIRMED** |
| **Q20-9** | Lifecycle upload gate | Uploads allowed in `DRAFT_INTAKE` and `ACTIVE`, blocked in `CANCELLED` and `ARCHIVED`. | **CONFIRMED** |
| **Q20-10** | Limits & storage keys | Max `20` active files per product; generated UUID storage key with SC/product prefix (no user input in key); sanitized original filename kept (`<= 255` chars). | **CONFIRMED** |
| **Q20-11** | Storage modes & gate | Modes `DISABLED`, `LOCAL`, `R2` (plus `memory` for tests) with fail-fast startup validation; live R2 smoke test at `20.5` gate. | **CONFIRMED** |
| **Q20-12** | Audit scope | Audit upload, replace, and delete only (no download audit). | **CONFIRMED** |
| **Q20-13** | `FileStoragePort` download link signature (Option A) | Add `default Optional<URI> presignedGetUrl(String key, Duration ttl, String fileName, String contentType)` to `FileStoragePort` (default `Optional.empty()`). Existing 2-arg `presignedGetUrl(key, ttl)` delegates with `(null, null)`. `R2FileStoragePort` overrides only the 4-arg method (omits `response-content-disposition`/`response-content-type` when `fileName`/`contentType` is null). `local`, `memory`, and `disabled` keep returning `Optional.empty()`. | **CONFIRMED** |
| **Q20-14** | Drawing permissions (`20.4`) | Upload/replace requires `DRAWING_UPLOAD` (`DESIGNER`; `ADMIN` only via per-user overrides). Delete requires `RECORD_CANCEL_DELETE` (`ADMIN`). View/list/download requires `DRAWING_VIEW`. | **CONFIRMED** |
| **Q20-15** | Upload & replace lifecycle rules | Upload of new drawings allowed in `DRAFT_INTAKE` and `ACTIVE`; blocked in `CANCELLED`/`ARCHIVED`. Replace allowed only in `DRAFT_INTAKE`; after start return `422` (`REVISION_DRAWING` is not creatable in Phase 20). | **CONFIRMED** |
| **Q20-16** | Admin delete & outbox cascade | Reason `> 10` chars (`trimmed.length() >= 11`), SC in `DRAFT_INTAKE` or `ACTIVE`. Deletes whole version chain (current + superseded) and enqueues one `STORAGE_DELETE` outbox row per file in the same transaction (no synchronous storage delete). Audit lists drawing IDs and file IDs. | **CONFIRMED** |
| **Q20-17** | Current drawing caps | Max `20` current (`is_current = TRUE`) drawings per product in a Size Card and max `20` current Size Card-level drawings per Size Card; `422` beyond cap. | **CONFIRMED** |
| **Q20-18** | Upload order & compensation | Validate -> put file in storage -> insert `files` & `drawing_documents` in DB transaction; if DB step fails, best-effort delete stored file (log on failure). | **CONFIRMED** |
| **Q20-19** | `MANAGEMENT` `DRAWING_VIEW` | `MANAGEMENT` retains `DRAWING_VIEW` from `V014`. | **CONFIRMED** |
| **Q20-20** | Multipart limits & error mapping | `max-file-size: 20MB`, `max-request-size: 21MB`. `MaxUploadSizeExceededException` -> `413`; unsupported file type/content-type/magic-byte mismatch -> `422`. | **CONFIRMED** |
| **Q20-21** | `STORAGE_DELETE` worker schedule & budget (Option D) | Scheduled with ShedLock (`storageDeleteCleanup`, `lockAtMostFor = PT4M`). Defaults: `batchSize = 50`, `pollInterval = PT5S`, `batchTimeBudget = PT60S`, `staleInFlightAfter = PT5M`. When `batchTimeBudget` elapses, stop starting new deletes and release remaining claimed rows back to `PENDING`; already-deleted rows are marked `PUBLISHED`. Startup validation: `staleInFlightAfter > batchTimeBudget + 4×30s + 10s` (`> 190s`) and `lockAtMostFor >= batchTimeBudget + 4×30s` (`>= 180s`). | **CONFIRMED** |
| **Q20-22** | Retry & dead-letter schedule | Retry delays `10s / 30s / 2m / 5m` (`RETRY_SCHEDULED`), then `DEAD_LETTER` after the 5th failure (timeouts retried since delete is idempotent). | **CONFIRMED** |
| **Q20-23** | Key prefix guard | Storage keys not starting with `"sc/"` go straight to `DEAD_LETTER` without any storage call. | **CONFIRMED** |
| **Q20-24** | Cleanup enablement & disabled storage | Enabled by default via `STORAGE_CLEANUP_ENABLED=true`. When `STORAGE_CLEANUP_ENABLED=false` or `app.storage.type=disabled`, worker no-ops and leaves rows `PENDING`. | **CONFIRMED** |
| **Q20-25** | Cleanup Admin API permissions | Admin + PM status & dead-letter list (`INTEGRATION_STATUS_VIEW`); Admin-only dead-letter retry (`INTEGRATION_SYNC_MANAGE`, reason `> 10` chars, resets `attempts = 0`, audited). No new permissions; bulk delete deferred to Phase 25. | **CONFIRMED** |
| **Q20-26** | Safe `/content` header | `GET /api/v1/drawings/{drawingId}/content` includes `X-Content-Type-Options: nosniff` alongside `Cache-Control: no-store` and `Content-Disposition: inline`. | **CONFIRMED** |
| **Q20-27** | Dedicated cleanup scheduler (Option 2) | `StorageDeleteDispatcher` runs on its own dedicated single-thread `ThreadPoolTaskScheduler` (`poolSize = 1`, graceful shutdown) scheduled programmatically via `scheduleWithFixedDelay(pollInterval)` when `STORAGE_CLEANUP_ENABLED=true`. Do not alter `spring.task.scheduling.pool.size` or existing schedulers. | **CONFIRMED** |
