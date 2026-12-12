# 08 — Business Rules Document

Updated 2026-11-24 — decisions D-01 to D-19 (see 00_DECISION_LOG.md)

| ID | Rule |
| --- | --- |
| BR-001 | A submitted RM SC creates a Production record through the RM sync; a Designer/PM/Admin can also create an SC by manual entry (SC/PO/Product Excel import dropped 2026-12-02). |
| BR-002 | Preserve the original RM SC/requisition ID and source references. |
| BR-003 | Duplicate sync, import or entry must not create duplicate SCs, products or pieces. *(updated 2026-12-02, Phase 18.1)* `rm_sc_id` (UUID) is the mandatory RM SC identity (`sc_headers.rm_sc_ref`); a different `rm_sc_id` colliding on `sc_number` (`MANUAL`, `EXCEL`, or another `RM` PO/SC) is flagged in the PM/Admin attention queue and never merged or overwritten silently. |
| BR-004 | Preserve PO → SC → product → piece relationships. |
| BR-005 | [REMOVED from baseline — OPEN — BUSINESS DECISION REQUIRED: O-03] Set quantity is the SC target quantity where RM defines it as the number of sets. |
| BR-006 | Piece count per product is the quantity RM supplies for that product (SRG already counted in numbers); never hard-code product composition. *(updated 2026-12-02, Po decision: see BR-071 and BR-072 for set splitting into `hm`/`lm` and 16-product cap.)* |
| BR-007 | Every piece has a unique serial (proposed `SC-2579-APG-001`, OPEN — BUSINESS DECISION REQUIRED: O-02). |
| BR-008 | [REMOVED from baseline — replaced by BR-059 and BR-060 per D-10] |
| BR-009 | Pieces progress independently. |
| BR-010 | [REMOVED from baseline — partial dispatch of sets; OPEN — BUSINESS DECISION REQUIRED: O-03] |
| BR-011 | A piece retains its own operation and measurement history. |
| BR-012 | A replacement piece gets a new serial linked to the scrapped piece; serials are never reused or erased. |
| BR-013 | Piece statuses must conserve quantity: every piece is in exactly one status at any time. |
| BR-014 | A quantity cannot be simultaneously active in two incompatible workflow states. |
| BR-015 | Only pieces passed by QC, or continued by the PM with a reason, advance. |
| BR-016 | PM may add, skip, resequence, reopen or reassign operations only with permission and a reason. |
| BR-017 | A skipped operation remains in history and has no measurement entry for the skipped work. |
| BR-018 | The process flow is snapshotted per product; template revisions never alter existing work. |
| BR-019 | RM is the system of record for stock and material issue/return/additional requests. *(Satisfied in Phases 13 & 22.)* |
| BR-020 | Production displays RM material data and does not create inventory transactions. *(Satisfied in Phase 22 `GET /material-status`.)* |
| BR-021 | Pieces of a product cannot start or take data entry until the material-issued flag is set (RM sync or manual by PM/Admin). *(Satisfied in Phases 19 & 22 `T03`/`T03R`.)* |
| BR-022 | Record the RM issue reference and time when RM supplies them. *(Satisfied in Phase 22 `sc_product_material.rm_issue_ref` & `issued_at`.)* |
| BR-023 | Standard/static parameters come from process templates; SC-specific dynamic tolerance comes from Design's approved sheet. *(Satisfied in Phases 17 & 21.)* |
| BR-024 | Excel is the primary tolerance upload format; PDF is also supported. *(Phase 20: CAD/drawing attachments support PDF, PNG, and JPEG <= 20 MB via `DrawingController`; Excel remains primary for dynamic tolerances in Phases 17/21. Satisfied in Phases 17, 20, & 21.)* |
| BR-025 | Designer verifies extracted values before submission. *(Satisfied via Phase 17 `POST /preview` + `POST /commit` per Q21-4.)* |
| BR-026 | PM approval is required before a tolerance revision becomes active. *(DEFERRED until after Phase 27 per Q21-3.)* |
| BR-027 | Post-start tolerance change is a controlled request; Design cannot overwrite active values directly. *(DEFERRED until after Phase 27 per Q21-3; tolerances stay blocked after start.)* |
| BR-028 | New approved tolerance values apply to eligible data not yet entered/unfinished quantities as approved. *(DEFERRED until after Phase 27 per Q21-3.)* |
| BR-029 | Existing measurement values are never overwritten by a tolerance revision. *(DEFERRED until after Phase 27 per Q21-3.)* |
| BR-030 | Completed quantities retain the tolerance revision used when completed. *(DEFERRED until after Phase 27 per Q21-3.)* |
| BR-031 | Affected unfinished quantities are evaluated against the new approved revision; newly failing quantities are flagged/blocked for QC review. *(DEFERRED until after Phase 27 per Q21-3.)* |
| BR-032 | Operator and QC measurements are separate records; QC must independently enter values. |
| BR-033 | A QC flag raises a non-blocking alert; the flagged piece waits and the PM decides. |
| BR-034 | A PM CONTINUE decision requires a mandatory reason; it never changes the original measurement. |
| BR-035 | Rework may use a temporary operation or route to an earlier existing operation with instructions/tolerance. |
| BR-036 | After rework passes QC, quantity rejoins normal sequence immediately after the original failed operation. |
| BR-037 | Reject and restart scraps the piece and creates a replacement piece that starts at operation 1; history is preserved. |
| BR-038 | Additional process requires QC inspection. |
| BR-039 | ECR owns responsibility and costing; Production sends exceptions to ECR only and stores the returned report number. |
| BR-040 | RM owns vendor DC creation, dispatch and inward; Production reads DC details and return status only. *(Change 2026-12-09 (vendor QC flow): RM-linked route reads DC/inward and links `vendor_dc_tracker_id`; when RM is down, QC uses manual fallback with `vendor_dc_tracker_id = NULL`. **Planned - Phase 52, not built:** RM DC has process name in header only, line items carry no operation name, and Production must never decide the operation by parsing free text (`R8`, `R9`).)* |
| BR-041 | Only pieces covered by an RM return status of received or partial are eligible for QC after vendor return. *(Change 2026-12-09 (vendor QC flow): applies to the RM-linked route via `VendorReturnQcPort`; manual fallback opens `PENDING -> QC_IN_PROGRESS` directly when the previous operation is `PASSED`.)* |
| BR-042 | Production user enters internal QC values for returned vendor quantity. |
| BR-043 | A partial return leaves the remaining pieces at the vendor. |
| BR-044 | Vendor has no Production login and does not enter measurements. *(Change 2026-12-09 (vendor QC flow): vendor operations have a single QC check sheet filled only by QC — no operator values.)* |
| BR-045 | [REMOVED: Packing verification per set eliminated per D-10] |
| BR-046 | [REMOVED: Dispatch Pending status eliminated per D-10] |
| BR-047 | [REMOVED: Dispatch confirmation workflow eliminated per D-10] |
| BR-048 | [REMOVED: Partial dispatch of sets eliminated per D-10; see O-03] |
| BR-049 | Admin alone controls user notification preferences; ordinary users cannot independently disable notification types, including critical types. |
| BR-050 | Admin alone can cancel/delete records; cancellation/deletion must preserve audit history and reason. |
| BR-051 | PM or Admin may accept the final business deliverable. |
| BR-052 | Backend APIs enforce permissions; absent grant means deny. |
| BR-053 | Admin permission override takes precedence; absent override, deny wins among conflicting roles. |
| BR-054 | Every approval, override, cancellation, reschedule, bypass, reassignment and material/exception change is audited. |
| BR-055 | PM sees production activity permitted to PM but not security/admin logs; Admin sees all relevant logs. |
| BR-056 | Billing is outside Production. |
| BR-057 | MERC and Velan Dashboard: no integration now; read access later; write only if required in future. |
| BR-058 | AI Agent/Velan AI is excluded from this application project. |
| BR-059 | A piece becomes Packed automatically when all its operations are passed. |
| BR-060 | A product is complete when all its pieces are Packed; the SC becomes Delivered automatically when all products are complete. Billing is outside Production. |
| BR-061 | A replacement piece is blocked until RM shows the ECR material as issued (matched by ECR report number) or the PM releases it manually with a reason. |
| BR-062 | Each exception is sent to ECR once; Production never waits for ECR and never auto-resends after an ambiguous timeout. |
| BR-063 | Manual, Excel and RM-sourced SCs follow identical rules after creation. |
| BR-064 | RM revisions after submit (quantity changes, deleted lines) are applied by diff and audited. *(updated 2026-12-02, Phase 18.1)* Pre-start (`DRAFT_INTAKE`, zero pieces/started ops) applies safe additions/quantity edits and re-links regenerated `rm_item_id` by normalized name with audit, but never wipes a selected template or dynamic values silently (`17.7` confirmation required) and treats product swaps as delete + add; post-start stores the proposed diff and flags PM/Admin; deleted SCs/items and post-intake `REJECTED` flag PM/Admin only and never auto-cancel or auto-delete. |
| BR-065 | A piece returned from a vendor may complete any pending operation (usually the next); in-house operations stay sequential. *(Change 2026-12-09 (vendor QC flow): out-of-order vendor completion is allowed only on the RM-linked route; manual fallback requires the previous operation to be `PASSED`. **Planned - Phase 52, not built:** any operation can be done in-house or by a vendor when its turn comes (`R1`, `R2`); after previous step passes QC, piece is `WAITING` for the next operation (`R3`) until scheduled to `PENDING` (`R5`).)* |
| BR-066 | QC is required on every operation. |
| BR-067 | Production never writes to RM; it writes to ECR only to send exceptions. |
| BR-068 | Quantities and statuses are derived from piece records, never edited by hand. |
| BR-069 | An in-progress SC is imported from RM only when the PM requests it. *(updated 2026-12-02, Phase 18.1)* First successful sync establishes a baseline (`available for on-demand import`, zero auto-created); post-baseline auto-sync creates only newly seen `SUBMITTED` or `STORES_PENDING` SCs in `DRAFT_INTAKE`; later active RM statuses (`PARTIALLY_ISSUED`, `ISSUED`, `IN_PRODUCTION`, `ADDITIONAL_REQUEST`, `COMPLETED`, `CLOSED`, `ACTIVE`) enter the `available for import` list for PM/Admin (`SC_RM_IMPORT`). |
| BR-070 | An extra process creates a new operation with its own tolerance list; after QC pass the piece continues after the originally failed operation. |
| BR-071 | *(updated 2026-12-02, Po decision; `O-03` & `D17-1` confirmed)* Set products (e.g. `SRG`, `SPG`, `SD`) split via shared `SetProductSplitter` into two individually tracked products `"<part name> hm"` and `"<part name> lm"` with even split (`total NOS / 2`); odd totals and names already ending in `hm`/`lm` with `Set = Y` (`D17-2`) are rejected (`422`). In manual entry and RM intake, `Set = Yes` quantity is total NOS (max `300` total, `150` per half). |
| BR-072 | *(updated 2026-12-02, Po decision)* Maximum products per Size Card is `16` (`MAX_PRODUCTS_PER_SIZE_CARD = 16`); maximum quantity `150` applies per product (per half for sets). |
| BR-073 | **SUPERSEDED 2026-12-02 by Dynamic Interval Values Excel import** (SC/PO/Product Excel import dropped). Replacement: Dynamic Interval Values Excel import (`DRAWING_UPLOAD`, `.xlsx` only, max 2 MB, max 1,000 rows, 6 columns `Product Code`, `Operation Code`, `Parameters Name`, `Min`, `Max`, `Target` in SC/PO scope) validates against selected process templates and `products.is_extension`, previews without persisting values, commits atomically per valid product (`sc_product_step_parameters` snapshot + `sc_product_dynamic_values` + `DESIGN` node completion), requires `confirmOverwriteDynamicValues=true` (with 500-row-capped audit) on pre-start template switch or product deletion, and stores summary + per-row results without storing the uploaded file (R2 not created yet). |
