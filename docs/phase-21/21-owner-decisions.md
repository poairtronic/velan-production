# Phase 21 — Owner Decisions (Po)

**Phase:** 21 (Dynamic Tolerance — Re-scoped to Read API only in `21.2`)  
**Date:** 2026-12-07  
**Status:** `Q21-1`–`Q21-5` **CONFIRMED** by Po (`2026-12-07`).

---

## Confirmed Decisions (`Q21-1` – `Q21-5`)

| ID | Topic | Confirmed Decision | Status |
| --- | --- | --- | --- |
| **Q21-1** | PM review/approval step for tolerance values | **Option A:** No PM approval before production start; the Designer's Excel import (Phase 17) is final. | **CONFIRMED** |
| **Q21-2** | PDF tolerance extraction | **Option A:** PDF is reference-only (Phase 20); no value extraction. | **CONFIRMED** |
| **Q21-3** | Post-start tolerance revisions (`BR-027`–`BR-031`) | **Option C:** Post-start tolerance revisions deferred until execution and QC exist (after Phase 27); tolerances stay blocked after start as in Phase 17. | **CONFIRMED** |
| **Q21-4** | Explicit `TOLERANCE_VERIFY` step | **Option A:** Phase 17 `POST /preview` then `POST /commit` is the Designer verification; no new `VERIFY` state. | **CONFIRMED** |
| **Q21-5** | Tolerance read API permissions | **Option A:** All six roles can read tolerances via `SC_STATUS_VIEW`. | **CONFIRMED** |
