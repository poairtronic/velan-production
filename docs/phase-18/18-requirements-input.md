# Phase 18 — RM Size Card Intake Requirements Input

**Phase:** 18 (SC Intake from RM)  
**Date:** 2026-12-02  
**Status:** Phase `18.1` alignment complete (`18-owner-decisions.md`, `18.1-alignment-report.md`, `18.1-rm-payload-contract.md`); ready for `18.2`–`18.6` implementation.

---

## 1. Po's Requirements & Phase 18.1 Confirmed Baseline (`2026-12-02`)

1. **Core Intake Behavior (`Q1`–`Q3`, `Q8`, `Q10`, `Q11`, `Q13`):**
   - Read `SC` events from `rm_inbox_events` (populated by Phase 13 `RmInboxService`), with zero silent drops in `RmPayloadMapper` (`Q13`).
   - Mandatory `rm_sc_id` (`sc_headers.rm_sc_ref`, unique among non-null `RM` records); never fall back to `sc_number` as identity (`Q2`).
   - Product name comes strictly from `part_name` (never `material` or header `product_name`); null/blank `part_name` flags the whole SC and creates nothing (`Q1`).
   - Create `purchase_orders`, `sc_headers` (`status = 'DRAFT_INTAKE'`, `source = 'RM'`), and `sc_products` (`rm_item_id`, `is_extension` handled per `Q4`).
   - Split set products (`is_set = true`) via shared `SetProductSplitter` (`"<part name> hm"` and `"<part name> lm"`, even split `total NOS / 2`); missing `is_set` in transition payloads defaults to `false` with PM/Admin pre-start convert-to-set (`Q3`).
   - Whole-SC rejection/flagging for fractional/invalid/odd/over-limit quantities, `hm`/`lm`+`is_set`, in-SC duplicate product names, or `> 16` expanded products (`Q10`, `Q11`).
   - Remain **idempotent** across repeated polls and inbox replays.

2. **Clash & Attention Queue Rules (`Q2`, `Q4`, `Q6`, `Q8`):**
   - Any `sc_number` clash with an existing `MANUAL`, `EXCEL`, or other-PO `RM` Size Card in `sc_headers` is **flagged for the PM/Admin to resolve** — **never merged or overwritten silently** (global `sc_number` unique index preserved).
   - Attention queue is visible to and resolvable by both `PM` and `ADMIN` (`Q8`).

3. **Go-Live & Status Rules (`BR-069`, `D-17`, `Q7`):**
   - First successful sync after go-live is a **BASELINE**: all existing RM SCs are recorded as `available for on-demand import` and NOT auto-created.
   - Post-baseline auto-sync creates Production SCs only for newly seen SCs in `SUBMITTED` or `STORES_PENDING`.
   - SCs first seen in `PARTIALLY_ISSUED`, `ISSUED`, `IN_PRODUCTION`, `ADDITIONAL_REQUEST`, `COMPLETED`, `CLOSED`, or legacy `ACTIVE` appear in the `available for import` list and are imported only on PM/Admin request (`SC_RM_IMPORT`).
   - `DRAFT` and `REJECTED` are never imported; an already-imported SC keeps receiving revisions across all statuses except `REJECTED` (which flags PM/Admin without altering Production data).

4. **Diff Revisions & Deletion Rules (`Q5`, `Q6`, `Q9`, `Q14`):**
   - `rm_item_id` regenerated for the same normalized product name in the same SC is re-linked in place with audit (`Q5`).
   - Pre-start (`DRAFT_INTAKE`, zero pieces/started ops) applies safe additions/qty edits, never silently wipes a selected template or dynamic values (`17.7` confirm rule required), and treats product swaps as delete + add; post-start stores the proposed diff and flags PM (`Q9`).
   - Tombstones (`deletedAt`) or absence from a complete, successful full snapshot poll flag PM/Admin only (never auto-cancel or auto-delete) (`Q6`).
   - Fix `SizeCardProductService.updateProduct` in `18.2` so `product_id` swaps with existing templates/dynamic values require `confirmOverwriteDynamicValues = true` (`409 ERR_CONFLICT` otherwise) (`Q14`).

---

## 2. Target RM Payload Contract (`Q12`, `Q15`)

- Production builds and tests Phase 18 (`18.2`–`18.6`) in **`FAKE` mode** against the frozen target contract in [18.1-rm-payload-contract.md](file:///C:/Users/Admin/OneDrive/Desktop/velan%20production/velan-production/docs/phase-18/18.1-rm-payload-contract.md) (`GET /api/integration/sc`: paginated, `updatedSince`, `version`, `status`, `createdAt`, `updatedAt`, `customer`, `poNumber`, `scNumber`, `rmScId`, `rmItems` with `rmItemId`, `partName`, `quantity`, `isSet`, `qtyPerUnit`, `isExtension`, `materialIssued`, and `tombstones` with `deletedAt`).
- Phase 13 polling continues on RM's existing `GET /api/sc` endpoint until RM implements `GET /api/integration/sc` and a read-only service role.
- All open questions from `17.7` (`isSet`, `is_extension`) are now **resolved and frozen** in `18-owner-decisions.md` and `18.1-rm-payload-contract.md`.
