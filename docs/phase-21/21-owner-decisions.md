# Phase 21 — Owner Decisions (Po)

**Phase:** 21 (Dynamic Tolerance)  
**Date:** 2026-12-07  
**Status:** `Q21-1`–`Q21-5` **OPEN** (awaiting Po confirmation).

---

## Open Questions (`Q21-1` – `Q21-5`)

| ID | Topic | Options | Recommended | Status |
| --- | --- | --- | --- | --- |
| **Q21-1** | PM review/approval step for tolerance values | **(A)** No pre-start approval; Designer's Excel import is final until start and post-start revisions need a separate controlled flow; **(B)** PM approval before production start only; **(C)** Full verify/review/approve workflow as in the Master Plan | **Option A** | **OPEN** |
| **Q21-2** | PDF tolerance extraction | **(A)** Drop PDF tolerance extraction (PDF is reference drawing only via Phase 20; `.xlsx` is sole numeric source); **(B)** Keep PDF tolerance extraction | **Option A** | **OPEN** |
| **Q21-3** | Post-start tolerance revisions (`BR-027`–`BR-031`) | **(A)** Controlled post-start revision request + PM approval + `REVISION_DRAWING` now, deferring `BR-031` measurement re-evaluation to Phases 25–26; **(B)** Block all post-start tolerance changes permanently; **(C)** Defer entire post-start revision workflow to Phases 26–27 | **Option A** | **OPEN** |
| **Q21-4** | Explicit `TOLERANCE_VERIFY` step | **(A)** Phase 17 `POST /preview` + `POST /commit` counts as Designer verification; **(B)** Add explicit `TOLERANCE_VERIFY` step/status | **Option A** | **OPEN** |
| **Q21-5** | Tolerance read API permissions | **(A)** Allow all 6 roles (`SC_STATUS_VIEW` / `DRAWING_VIEW`); **(B)** Restrict to `DESIGNER`, `PM`, `ADMIN` | **Option A** | **OPEN** |
