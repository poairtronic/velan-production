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
