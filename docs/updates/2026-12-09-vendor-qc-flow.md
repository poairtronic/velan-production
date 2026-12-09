# Change 2026-12-09 (vendor QC flow)

**Date:** 2026-12-09  
**Author:** Po (Owner Decision)  
**Scope:** Targeted documentation alignment for Phase 27 (`QC module`), Phase 34 (`Vendor tracking manual entry`), and Phase 35 (`Vendor tracking from RM`).

---

## Summary of Change

1. **Vendor Operation QC Flow (`in-house -> vendor -> in-house`):**
   - A `VENDOR` operation has **one QC check sheet** filled only by QC (no operator values).
   - `PASS` advances to the next operation; `FAIL` triggers the same 4 PM exception options (deferred to Phase 32).
2. **Two Routes onto the Same Vendor QC Sheet:**
   - **RM-linked route:** RM generates DC, sends to vendor, and inwards pieces; `VendorReturnQcPort.markReturned` transitions `PENDING -> QC_PENDING` (requires `vendor_dc_tracker_id` non-null with `status IN ('RECEIVED', 'PARTIAL')`).
   - **Manual fallback route:** When RM is down, QC opens `PENDING -> QC_IN_PROGRESS` directly with `vendor_dc_tracker_id = NULL` (allowed only when the previous operation is `PASSED` or none exists, piece is active, and SC is `ACTIVE`).
   - Route is derived from `vendor_dc_tracker_id` (`null` = `MANUAL`, non-null = `RM`); no new migration (`V034`) is needed.
3. **Phasing:**
   - **Phase 27:** QC side only (`VendorReturnQcPort`, manual open, `QcClaimReleaseService`, `IN_HOUSE` QC independence, worklist/summary enrichment).
   - **Phase 34:** Manual vendor tracking fallback.
   - **Phase 35:** RM DC link (read DC, inward status, tag returned pieces, call `VendorReturnQcPort`).
4. **Updated Files:**
   - `docs/MASTER_PHASE_LIST.md` (Phases 25–27, 34, 35)
   - `docs/phase-1/00_DECISION_LOG.md` (`D-05`, new `D-20`)
   - `docs/phase-1/08_Business_Rules.md` (`BR-040`, `BR-041`, `BR-044`, `BR-065`)
   - `docs/phase-1/15_Application_Master_Plan.md` (Section `3.9 Vendor tracking`)
   - `docs/phase-2/2.4-operation-lifecycle-state-machine/02-operation-state-transitions-and-events.md` (`OP-T16`, `OP-T17`, `OP-T18`)
   - `docs/phase-27/27-owner-decisions.md` (`Q27-1`–`Q27-9` `CONFIRMED`)
