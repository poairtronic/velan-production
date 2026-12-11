# Phase 35 — Carry-Over Items

1. **`RM_DC_DELETED` Tombstone Wiring (`Q35-13`, `Q35-D`):**
   - `RmDcAttentionCode.RM_DC_DELETED` and `RmAttentionPolicy` rules are in place, but `VendorReturnNotice` and the RM API do not yet expose a DC deletion/tombstone marker.
   - Once RM adds a tombstone field or deleted-DC endpoint, wire it into `RmPayloadMapper` and `RmVendorDcConsumerService` (never infer deletion from incremental poll absence).
2. **Optional RM Payload Fields (`Q35-A`, `Q35-B`, `Q35-C`):**
   - `RmPayloadMapper` already extracts `rmScId` (`sc.id`/`scId`) and `rmCreatedAt` (`createdAt`) when present, with `sizeCardNo` and `rm_inbox_events.first_seen_at` fallbacks.
   - `targetProductionProcess` is not yet emitted by RM; `RmDcLineResolver` uses `processName` + sole-unresolved-`VENDOR`-step fallback until RM adds it.
3. **Frontend / Reconciliation Wiring:**
   - Phase 42 (Reconciliation) & Phase 43 (Role UI pages) will surface `rmStatus`, `rmReceived`, `awaitingTag`, `batchNo`, and the 6 PM/Admin attention resolution endpoints added in Phase 35.5.

## Part 35.7 Carry-Over & Notes
- `RM_DC_DELETED` tombstones: not wired because RM sends no tombstones; remains a carry-over.
- `rmScId` and `rmCreatedAt` are not sent by RM today; production uses fallbacks `sizeCardNo` and inbox `first_seen_at`.
- Phase 42/43 UI wiring for RM vendor DC attention & split-set resolution.
- **Note (Q35-L):** Effective PM `OPERATION_CONTROL` grant comes from `V045` (Phase 36 commit `f33852e`), because `V038` collided with `V014` row 64.
