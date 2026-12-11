# Phase 34 — Carry-Over

1. **DB Gate Not Run (Develop-Only):** All 9 Phase 34 DB test classes (`37` methods) are written and skipped offline without `REQUIRE_DB_TESTS=true`. Run on a Neon branch together with Phase 33 DB tests per `docs/phase-34/34.6-db-gate-plan.md`.
2. **Phase 35 (`Vendor tracking from RM`):**
   - RM `VENDOR_DC` projection maps RM statuses `NOT_RECEIVED` / `PARTIAL` / `RECEIVED`.
   - Never touches `source = 'MANUAL'` rows (`Q34-11`).
   - Flip `app.integration.rm.vendor-dc-live=true` once RM `VENDOR_DC` feed is live (blocks manual DC create `409`; manual inward of existing `MANUAL` DCs remains allowed).
   - RM DC inward serial tagging + dedupe by `(source, rm_dc_id)` using the `uq_vendor_dc_source_rm_dc_id` partial unique index from `V039`.
3. **`Q33-15` Vendor Reopen:** Reopen of `VENDOR` operations remains blocked (`422`); revisit alongside Phase 35 if needed.
4. **In-App Alerts:** Real-time/in-app notification delivery for vendor attention items deferred to Phase 37; Phase 34 provides read-time derived `GET /api/v1/vendor-dcs/attention`.
5. **Frontend:** Vendor DC management, inward serial tagging, and attention UI deferred to Phases 43–44.
