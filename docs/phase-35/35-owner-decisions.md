# Phase 35 — RM `VENDOR_DC` Consumer: Owner Decisions (Po)

**Phase:** 35 (`Vendor tracking from RM`)  
**Date:** 2026-12-11  
**Status:** `Q35-1`–`Q35-14` **PROPOSED**; `Q35-A`–`Q35-D` **OPEN (raised by Step 0)** — awaiting Po confirmation before `35.2`.

---

## Proposed Decisions (`Q35-1`–`Q35-14`)

- **Q35-1 (`PROPOSED` — see `Q35-A`):** DC -> SC lookup by `rm_sc_id` only; unknown SC raises attention `RM_DC_SC_UNKNOWN` with re-evaluate support.
- **Q35-2 (`PROPOSED`):** DC line -> `sc_product` by normalized part name (`ProductNameNormalizer`) within that SC; 0 or 2+ matches raises `RM_DC_PRODUCT_UNMATCHED`.
- **Q35-3 (`PROPOSED`):** Set items (`hm`/`lm`): no auto-split; PM splits DC quantity into `hm` / `lm` on the attention item.
- **Q35-4 (`PROPOSED` — see `Q35-B`):** Step resolution: match target process on a `VENDOR` step, else pick the only unresolved `VENDOR` step, else raise `RM_DC_STEP_AMBIGUOUS` and PM picks.
- **Q35-5 (`PROPOSED`):** Unknown vendor code: auto-create vendor from RM (`code` + `name`, audited).
- **Q35-6 (`PROPOSED`):** One `vendor_dc_trackers` row per DC line, unique on `(rm_dc_id, rm_dc_line_key)` for `source = 'RM'` (requires `V040` index/constraint update).
- **Q35-7 (`PROPOSED`):** Store `rm_received_qty` (cumulative) + `rm_return_status`; awaiting tag = `rm_received_qty - quantity_received` (tagged).
- **Q35-8 (`PROPOSED`):** Reuse Phase 34.4 `POST /api/v1/vendor-dcs/{dcId}/inward` for `RM` DCs, removing the `MANUAL`-only 422 (`JdbcVendorDcRepository.java:252-255`) and capping inward at `rm_received_qty - tagged`.
- **Q35-9 (`PROPOSED`):** No auto-tagging in v1.
- **Q35-10 (`PROPOSED`):** RM DC over capacity is recorded and surfaced as `CAPACITY_CONFLICT` on read/attention views (never rejected).
- **Q35-11 (`PROPOSED` — see `Q35-C`):** When `app.integration.rm.vendor-dc-live=false`, consumer worker is off and `VENDOR_DC` inbox events stay `PENDING`; on switch-on, only DCs created after cutover auto-import, older open DCs go to an attention list (PM imports or dismisses), and open `MANUAL` DCs stay manual.
- **Q35-12 (`PROPOSED`):** RM DC duplicating an open `MANUAL` DC raises `RM_DC_DUPLICATES_MANUAL`; PM short-closes or dismisses (no auto-merge).
- **Q35-13 (`PROPOSED` — see `Q35-D`):** Revisions: quantity changes before tagging are applied; values dropping below `tagged` are flagged (never untagged, `quantity_sent` not lowered below `tagged`); DC deleted in RM raises `RM_DC_DELETED` and PM short-closes; status regressions are flagged.
- **Q35-14 (`PROPOSED`):** DC for a `CANCELLED` Size Card is not recorded and raises a dismiss-only attention item.

**Permissions & Scope Constants (`PROPOSED`):**
- No new permissions: `VENDOR_DC_MANAGE` (resolve/import/split/short-close), `VENDOR_RETURN_TAG` (inward tag), `INTEGRATION_SYNC_MANAGE` (re-evaluate).
- `batch_no` stored for display only. No vendor expected/actual return dates.

---

## New Questions Raised by Step 0 (`Q35-A`–`Q35-D`)

### Q35-A. `VendorReturnNotice` lacks `rmScId` (Blocks `Q35-1`)
- **Fact (`VendorReturnNotice.java:12-24`, `RmPayloadMapper.java:421`):** `VendorReturnNotice` carries `sizeCardNo` (`sc.scNumber`) only; there is no `rmScId` field.
- **Options:**
  - **Option A (`Recommended`):** Extract `rmScId` (`sc.id` / `scId`) in `RmPayloadMapper.mapVendorReturns` and `VendorReturnNotice` when present, matching `sc_headers.rm_sc_ref` first and falling back to `sc_headers.sc_number` (`sizeCardNo`) when `rmScId` is absent (e.g. current `FakeRmFixtures`).
    - *Consequence:* Works immediately with existing `FakeRmFixtures` and current RM payloads while preferring `rm_sc_id` as soon as RM sends it.
  - **Option B:** Strictly require `rmScId` in RM's DC payload (no `sizeCardNo` fallback); payloads without `rmScId` raise `RM_DC_SC_UNKNOWN`.
    - *Consequence:* Blocks live/fake DCs until RM and `FakeRmFixtures` are updated.
  - **Option C:** Match by `sizeCardNo` (`sc_headers.sc_number`) only.
    - *Consequence:* Works with zero RM changes (Production enforces global `sc_number` uniqueness), but cannot distinguish recreated SCs with the same `sc_number`.

### Q35-B. Target Process Field & "Unresolved `VENDOR` Step" (`Q35-4`)
- **Fact (`VendorReturnNotice.java:20`):** `VendorReturnNotice` has `processName` only (no `targetProductionProcess` field).
- **Options:**
  - **Option A (`Recommended`):** Match `VendorReturnNotice.processName` (normalized) against `operations.name` of `VENDOR` steps on that `sc_product`'s template; if 0 name matches, pick the only `VENDOR` step with `> 0` `PENDING` non-`SUPERSEDED` `piece_operations` on `IN_PRODUCTION` pieces (or the sole `VENDOR` step if none have started); otherwise raise `RM_DC_STEP_AMBIGUOUS`.
    - *Consequence:* Handles both exact process-name matches and single-vendor-step templates cleanly.
  - **Option B:** Match by `processName` only (no fallback to sole unresolved `VENDOR` step).
    - *Consequence:* More `RM_DC_STEP_AMBIGUOUS` attention items when RM process names differ slightly from Production operation names.

### Q35-C. Cutover Timestamp Source (`Q35-11`)
- **Fact (`VendorReturnNotice.java:12-24`, `FakeRmFixtures.java:98-137`):** Neither `VendorReturnNotice` nor `FakeRmFixtures.VENDOR_RETURNS` carries a DC `createdAt` timestamp.
- **Options:**
  - **Option A (`Recommended`):** Add nullable `rmCreatedAt` (`Instant`) to `VendorReturnNotice` / `RmPayloadMapper` (`dcNode.createdAt`) and treat `rmCreatedAt >= cutoverAt` as post-cutover; when `rmCreatedAt` is null, fall back to a baseline/first-seen check (`rm_inbox_events.first_seen_at >= cutoverAt` after baseline).
    - *Consequence:* Accurate when RM supplies `createdAt`, deterministic fallback when absent.
  - **Option B:** Use `rm_inbox_events.first_seen_at >= cutoverAt` only.
    - *Consequence:* No `VendorReturnNotice` change needed, but a newly polled pre-cutover open DC in RM would look "new" unless baselined on first poll.

### Q35-D. RM DC Deletion Detection (`Q35-13`)
- **Fact (`VendorReturnNotice.java:12-24`, `RmPayloadMapper.java:403-466`):** `VendorReturnNotice` has no deletion/tombstone field.
- **Options:**
  - **Option A (`Recommended`):** Implement `RM_DC_DELETED` attention + PM short-close workflow in Phase 35, triggered only when RM sends an explicit deletion/cancellation signal (future contract tombstone), never from absence in a single incremental poll.
    - *Consequence:* Safe against false-positive deletions on incremental polls.
  - **Option B:** Infer deletion from absence in `fetchVendorReturns()`.
    - *Consequence:* High risk of false-positive `RM_DC_DELETED` alerts if RM paginates or filters by `updatedSince`.
