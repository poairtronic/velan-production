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
| **Q22-9** | Manual override scope (`hm`/`lm` halves) | Manual override applies to every product of the Size Card sharing the same `rm_item_id` (`hm`/`lm` halves together), and the response lists the affected products. | **CONFIRMED** |
| **Q22-10** | Manual revoke eligibility | Revoke is allowed only for `source = MANUAL` and only while no `piece_operation` of the affected products has started (status other than `PENDING`/`READY`), otherwise `422`; RM-sourced status cannot be revoked. | **CONFIRMED** |
| **Q22-11** | On-demand RM refresh | `PM`/`ADMIN` (`MATERIAL_ISSUED_SET_MANUAL`) can trigger an on-demand RM refresh for one Size Card (`POST /api/v1/size-cards/{scId}/material-status/refresh`). | **CONFIRMED** |
| **Q22-12** | PM notification via attention queue | Use `rm_intake_attention` (no notification/SSE exists): `MATERIAL_REDUCED` (needs PM action) and `MATERIAL_READY` (informational, PM dismisses), severity `WARN`, added to `RmAttentionReasonCode` with no migration. | **CONFIRMED** |
| **Q22-13** | Poller scheduler | Dedicated single-thread `TaskScheduler` (`Q20-27` precedent), ShedLock + local lock, default off via `MATERIAL_SYNC_ENABLED`. | **CONFIRMED** |
| **Q22-14** | Controlled revert transition `T03R` | **Option A:** Add `T03R` (`IN_PRODUCTION -> AWAITING_MATERIAL`, first operation `READY -> PENDING`, `piece_events.event_type = 'MATERIAL_GATE_REVOKED'`), reachable **only** by manual correction of `source = MANUAL` overrides when the Size Card is `ACTIVE` and zero `piece_operations` of affected products have status other than `PENDING`/`READY` (all-or-nothing across products sharing `rm_item_id`). | **CONFIRMED** |
| **Q22-15** | Poller tick time budget & `revoke` | **Option D:** Keep per-Size-Card transactions; `MaterialSyncWorker` enforces `maxSizeCardsPerTick` (default `20`) and `tickTimeBudget` (default `PT60S`, `lockAtMostFor >= tickTimeBudget + 120s`), leaving remaining `PENDING` events oldest-first for the next tick. Step 3 benchmark drains 100 SCs × 16 products across ticks (`tick <= tickTimeBudget + 1 SC`, `per-SC <= 2 s`). `revoke` is already set-based (`11` SQL statements per call). | **CONFIRMED** |
