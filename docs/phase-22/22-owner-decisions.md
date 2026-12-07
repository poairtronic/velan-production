# Phase 22 — Owner Decisions (Po)

**Phase:** 22 (Material-Issued Gate)  
**Date:** 2026-12-07  
**Status:** `Q22-1`–`Q22-8` **CONFIRMED** by Po (`2026-12-07`).

---

## Confirmed Decisions (`Q22-1` – `Q22-8`)

| ID | Topic | Confirmed Decision | Status |
| --- | --- | --- | --- |
| **Q22-1** | Source of truth for "issued" | **Option A:** RM polling/sync plus `PM`/`ADMIN` manual override (`MATERIAL_ISSUED_SET_MANUAL`). | **CONFIRMED** |
| **Q22-2** | Full vs. partial issue & set halves | **Option A:** Auto-unblock only when `totalIssuedQty >= requestedQty`; partial issue unblocks only by manual override; material is per product line (`hm`/`lm` halves share one RM item and unblock together). | **CONFIRMED** |
| **Q22-3** | Manual override roles & reason rules | **Option A:** `PM` and `ADMIN` (`MATERIAL_ISSUED_SET_MANUAL`), trimmed reason length `> 10` (`>= 11` chars), `Idempotency-Key`, audited. | **CONFIRMED** |
| **Q22-4** | RM reversal / reduced quantity | **Option A:** Never auto-revert pieces already `IN_PRODUCTION`; audit and alert PM when RM reverses or reduces (`rmShowsLess = true`). | **CONFIRMED** |
| **Q22-5** | Phase 19 carry-over (`startProduction`) | **Option A:** Apply `T03` inside `startProduction` when the product is already `ISSUED`. | **CONFIRMED** |
| **Q22-6** | PM notification on material ready | **Option A:** In-app notification plus SSE, with fallback to a PM attention-queue entry if notification/SSE infrastructure does not exist (Step 0(d) confirmed neither exists today -> use PM attention-queue fallback in `22.3`+). | **CONFIRMED** |
| **Q22-7** | Manual correction (revoke) | Allowed only while no `piece_operation` of that product has started, with a mandatory reason (`> 10` trimmed chars). | **CONFIRMED** |
| **Q22-8** | Data model (`sc_product_material`) | New table `sc_product_material` (absent row = `NOT_ISSUED`, created lazily on the first RM or manual event); RM node status in `sc_product_node_statuses` kept in sync in the same transaction; no new columns on `sc_products`. | **CONFIRMED** |
