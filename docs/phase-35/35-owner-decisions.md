# Phase 35 — RM `VENDOR_DC` Consumer: Owner Decisions (Po)

**Phase:** 35 (`Vendor tracking from RM`)  
**Date:** 2026-12-11  
**Status:** `Q35-1`–`Q35-14` and `Q35-A`–`Q35-F` **DECIDED** (Po confirmed on `2026-12-11`).

---

## Decided (`Q35-1`–`Q35-14`)

- **Q35-1 (`DECIDED`):** DC -> SC lookup by `rm_sc_id` (`sc_headers.rm_sc_ref`) first (see `Q35-A` for `sizeCardNo` fallback); unknown SC raises attention `RM_DC_SC_UNKNOWN` with re-evaluate support.
- **Q35-2 (`DECIDED`):** DC line -> `sc_product` by normalized part name (`ProductNameNormalizer`) within that SC; 0 or 2+ matches raises `RM_DC_PRODUCT_UNMATCHED`. `itemNode.id` (`rmItemId`) is used **only** as `rm_dc_line_key`, never for product matching.
- **Q35-3 (`DECIDED`):** Set items (`hm`/`lm`): no auto-split; PM splits DC quantity into `hm` / `lm` on the `RM_DC_SET_SPLIT_REQUIRED` attention item (see `Q35-E`).
- **Q35-4 (`DECIDED`):** Step resolution: match `processName` (normalized) against `operations.name` on a `VENDOR` step of that `sc_product`, else pick the sole unresolved `VENDOR` step, else raise `RM_DC_STEP_AMBIGUOUS` and PM picks (see `Q35-B`).
- **Q35-5 (`DECIDED`):** Unknown vendor code: auto-create vendor from RM (`code` + `name`, audited).
- **Q35-6 (`DECIDED`):** One `vendor_dc_trackers` row per DC line (or 2 rows `hm`/`lm` for a split set line per `Q35-E`), unique on `(rm_dc_id, rm_dc_line_key, sc_product_id)` for `source = 'RM'`.
- **Q35-7 (`DECIDED`):** Store `rm_received_qty` (cumulative) + `rm_return_status`; awaiting tag = `rm_received_qty - quantity_received` (tagged).
- **Q35-8 (`DECIDED`):** Reuse Phase 34.4 `POST /api/v1/vendor-dcs/{dcId}/inward` for `RM` DCs, removing the `MANUAL`-only 422 (`JdbcVendorDcRepository.java:252-255`) and capping inward at `rm_received_qty - tagged` (and at line level for split set trackers per `Q35-E`).
- **Q35-9 (`DECIDED`):** No auto-tagging in v1.
- **Q35-10 (`DECIDED`):** RM DC over capacity is recorded and surfaced as `CAPACITY_CONFLICT` on read/attention views (never rejected).
- **Q35-11 (`DECIDED`):** When `app.integration.rm.vendor-dc-live=false`, consumer worker is off and `VENDOR_DC` inbox events stay `PENDING`; on switch-on, only DCs created after cutover (`Q35-F`) auto-import, older open DCs go to `RM_DC_PRE_CUTOVER` (PM imports or dismisses), and open `MANUAL` DCs stay manual.
- **Q35-12 (`DECIDED`):** RM DC duplicating an open `MANUAL` DC raises `RM_DC_DUPLICATES_MANUAL`; PM short-closes or dismisses (no auto-merge).
- **Q35-13 (`DECIDED`):** Revisions: quantity changes before tagging are applied; values dropping below `tagged` are not applied and raise `RM_DC_QTY_BELOW_TAGGED` (never untagged); `received > sent` raises `RM_DC_RECEIVED_EXCEEDS_SENT`; status regressions raise `RM_DC_STATUS_REGRESSED`; DC deleted in RM raises `RM_DC_DELETED` and PM short-closes (`Q35-D`).
- **Q35-14 (`DECIDED`):** DC for a `CANCELLED` Size Card is not recorded and raises dismiss-only `RM_DC_SC_CANCELLED`.

**Unresolved Line Rule (`DECIDED`):** An unresolved DC line creates **no** `vendor_dc_trackers` row; the `rm_intake_attention` item carries the full line context, and PM resolution creates the tracker row(s).

**Permissions & Scope Constants (`DECIDED`):**
- No new permissions: `VENDOR_DC_MANAGE` (resolve/import/split/short-close), `VENDOR_RETURN_TAG` (inward tag), `INTEGRATION_SYNC_MANAGE` (re-evaluate).
- `batch_no` stored for display only. No vendor expected/actual return dates.

---

## Decided Follow-Ups (`Q35-A`–`Q35-F`)

- **Q35-A (`DECIDED`):** SC lookup by `rmScId -> sc_headers.rm_sc_ref`; else `sizeCardNo` only against RM-source Size Cards (`rm_sc_ref IS NOT NULL`) with exactly 1 match; if `sizeCardNo` matches a non-RM Size Card (`rm_sc_ref IS NULL`), raise `RM_DC_SC_MATCH_NON_RM` (PM links).
- **Q35-B (`DECIDED`):** Step by normalized `processName = operations.name` on a `VENDOR` step of that `sc_product`, else the sole unresolved `VENDOR` step, else `RM_DC_STEP_AMBIGUOUS`.
- **Q35-C (`DECIDED`):** Cutover comparison uses `rmCreatedAt` (nullable) when present, else `rm_inbox_events.first_seen_at`, compared against `rm_sync_cursors.vendor_dc_cutover_at`.
- **Q35-D (`DECIDED`):** RM `quantity_sent` or `received` dropping below `tagged` is not applied and raises `RM_DC_QTY_BELOW_TAGGED`; `RM_DC_DELETED` triggers only on a future explicit tombstone (carry-over; no absence inference).
- **Q35-E (`DECIDED`):** A set line splits into 2 `vendor_dc_trackers` rows (`hm`, `lm`) sharing `(rm_dc_id, rm_dc_line_key)` with distinct `sc_product_id`; PM split sets `quantity_sent` per half; `rm_received_qty` cap is enforced at the line level (sum of tagged `hm` + `lm`).
- **Q35-F (`DECIDED`):** Cutover timestamp is `rm_sync_cursors.vendor_dc_cutover_at`, set once by the first worker run with `app.integration.rm.vendor-dc-live=true`, audited, and never changed automatically.

## Part 35.7 Close-Out Decisions
- **Q35-G (DECIDED):** `POST /api/v1/vendor-dcs/attention/{attentionId}/re-evaluate` accepts `VENDOR_DC_MANAGE` OR `INTEGRATION_SYNC_MANAGE`.
- **Q35-H (DECIDED):** Admin keeps `VENDOR_DC_MANAGE` through a per-user override only (no role grant change).
- **Q35-I (DECIDED):** All 6 attention POST endpoints require `Idempotency-Key` (missing key -> rejected; same key + same body -> replayed; same key + different body -> 409).
- **Q35-J (DECIDED):** `V048__vendor_dc_rm_keys_require_product_and_step.sql` created with preflight check and `chk_vendor_dc_rm_keys` requiring `rm_dc_id`, `rm_dc_line_key`, `sc_product_id`, and `snapshot_step_id` when `source = 'RM'`. `V040` untouched.
- **Q35-K (DECIDED):** `SeedRowIdCollisionTests` and `RolePermissionGrantMatrixTests` added and passing; no additional lost grants beyond `V038` (already repaired by `V045`).
- **Q35-L (DECIDED):** Effective PM `OPERATION_CONTROL` grant comes from `V045` (commit `f33852e`).
