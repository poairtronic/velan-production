# Phase 20 — Owner Decisions (Po)

**Phase:** 20 (Files and drawings — Cloudflare R2 attachment management)  
**Date:** 2026-12-07  
**Status:** **OPEN** — awaiting Po confirmation on `Q20-1`–`Q20-6` before starting `20.2`.

---

## Open Questions (`Q20-1` – `Q20-6`)

| ID | Topic | Options | Recommended | Status |
| --- | --- | --- | --- | --- |
| **Q20-1** | R2 client implementation | **A:** Add `software.amazon.awssdk:s3` (S3 + `S3Presigner`)<br>**B:** Hand-rolled SigV4 over `HttpClient` | **Option A** | **OPEN** |
| **Q20-2** | Allowed file types & max size | **A:** PDF, PNG, JPEG (magic-byte validated), max `20 MB`<br>**B:** PDF only, max `10 MB` | **Option A** | **OPEN** |
| **Q20-3** | Upload / download transport | **A:** Backend multipart upload + presigned `GET` URL (stream fallback)<br>**B:** Presigned `PUT` + `GET` URLs | **Option A** | **OPEN** |
| **Q20-4** | `DRAWING_VIEW` for `ADMIN`/`PM`/`DESIGNER` | **A:** Allow `DRAWING_VIEW`/`DRAWING_UPLOAD`/`DRAWING_REVIEW` (or seed `DRAWING_VIEW` in `V029`)<br>**B:** Strict `V014` (`OPERATOR`/`QC`/`MANAGEMENT` only) | **Option A** | **OPEN** |
| **Q20-5** | Drawing delete / replace authority | **A:** `RECORD_CANCEL_DELETE` (`ADMIN`, reason `> 10` chars) + `DESIGNER` pre-start replace<br>**B:** `ADMIN` only in all states | **Option A** | **OPEN** |
| **Q20-6** | Module placement (`DrawingKind` / `DrawingController`) | **A:** `engineering` module (with `DrawingKind` accessible without ArchUnit violation)<br>**B:** `order` or `execution` | **Option A** | **OPEN** |
