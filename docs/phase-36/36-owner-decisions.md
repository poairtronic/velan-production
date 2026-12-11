# Phase 36 – Owner Decisions

- **D-10 = Option B (DECIDED 2026-12-11):** Product is **Packed automatically** when all its operations are done; Size Card is **Delivered automatically** when all its products are done. No manual Final QC, packing, dispatch, or delivery step.
- **Q36-1 (DECIDED):** Manual Final QC/packing/dispatch/delivery is disabled behind `app.completion.manual-fulfilment-enabled=false` in all profiles including prod (tables stay).
- **Q36-2 (DECIDED):** Product Packed = all required pieces of `sc_product` `COMPLETED` with count >= ordered qty (`REJECTED`/`CANCELLED` excluded, released replacements count). SC Delivered = every `sc_product` Packed, SC is `ACTIVE`, and no open/partial vendor DC.
- **Q36-3 (DECIDED):** Packed may revert while SC is not Delivered; Delivered is final (mutations return 409 `SC_DELIVERED`).
- **Q36-4 (DECIDED):** Completion is per `sc_product` (set definitions disabled under `Q36-1`).
- **Q36-5 (DECIDED):** SC-level Delivered is blocked while any `vendor_dc_trackers` row on the SC is `OPEN` or `PARTIAL` (`blockedReason = OPEN_VENDOR_DC`).
- **Q36-6 (DECIDED):** After commit, publish `ProductPackedEvent`, `ProductUnpackedEvent`, and `SizeCardDeliveredEvent`. `sc_headers.status` is not changed.
- **Q36-7 (DECIDED):** `V049__option_b_packed_and_delivered_columns.sql` adds `sc_products.packed_at` and `sc_completion_summaries.delivered_at` + `chk_sc_completion_delivered_at` with preflight check.
- **Q36-8 (DECIDED):** Option B `sc_completion_summaries.lifecycle_stage` uses `BUILDING`, `PRODUCTION_COMPLETE` (all products Packed, open DC), and `DELIVERED` (all products Packed, no open DC).
- **Q36-9 (DECIDED):** Engine changes piece status ONLY `IN_PRODUCTION` ↔ `COMPLETED` (`WHERE p.status IN ('IN_PRODUCTION', 'COMPLETED')`). Pieces in any other status are never touched by the engine.

---
## Phase 36.15R Close-Out Decisions
- **D-10 (Option B)**: **DECIDED** — Automatic `sc_products.packed_at` and `sc_completion_summaries.lifecycle_stage` (`BUILDING` / `PRODUCTION_COMPLETE` / `DELIVERED`).
- **Q36-1..Q36-9**: **ALL DECIDED** — Manual fulfilment controllers (`FinalQcController`, `PackingController`, `DispatchController`, `DeliveryController`, `ProductSetCompletionController`) gated behind `app.completion.manual-fulfilment-enabled=false`.
