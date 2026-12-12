# 00_DECISION_LOG.md — Velan Production Decision Log

Updated 2026-11-24 — decisions D-01 to D-19 (see 00_DECISION_LOG.md)

**Date:** 2026-11-24  
**Rule:** these decisions override the conflicting statements in files 01–15. The `*_UPDATES.md` files reference the IDs below (D-xx = confirmed, O-xx = open).

## A. Confirmed decisions

| ID | Decision |
| --- | --- |
| D-01 | **Root record:** the SC created in RM (SC number). One Production SC record per RM SC. SCs can also be created in Production by **manual entry** (permanent, also after RM integration; *SC/PO/Product Excel import was dropped 2026-12-02*). |
| D-02 | **Tracking:** individual **piece** tracking. Piece count per product = the quantity RM sends for that product (one RM line per product; SRG is a set = 2 numbers and RM already sends the number; e.g. APG 50 means 100 SRG). Proposed serial: `SC-2579-APG-001` (see O-02). *(updated 2026-12-02, Po decision: Set products — e.g. `SRG`, `SPG`, `SD` — are split by `SetProductSplitter` into two individually tracked products `"<part name> hm"` and `"<part name> lm"` with even split `total NOS / 2` and odd totals rejected; max products per Size Card raised from `8` to `16` and max `150` per product/half; `D17-1` confirmed `Set = Yes` quantity is total NOS.)* |
| D-03 | **Roles (6):** Admin, PM, Designer, Operator, QC, Management (dashboard view). RBAC rules unchanged (Admin override, deny wins, no grant = deny). Packing, Dispatch, Stores, Vendor Coordinator and Department Head are **not** roles. **Individual login** per employee. |
| D-04 | **Material gate:** Stores marks material issued in RM; Production only needs issued yes/no per product. Until the RM sync is live, PM/Admin sets the flag manually. Operators cannot start or enter data until it is set. |
| D-05 | **Vendor:** RM creates, dispatches and inwards the DC. Production does not choose the vendor, does not alert RM, and tracks **no vendor dates**. Production records DC details (vendor, DC number, process name, product, quantity) and whether the return is received / partial / not received. After return, QC enters values; pieces are tagged to the return at inward. A returned piece may complete any pending operation (usually the next); in-house operations stay sequential. *(Change 2026-12-09 (vendor QC flow): see D-20 for RM-linked and manual fallback QC routes. **Planned - Phase 52, not built:** see D-21 & `docs/updates/2026-12-12-flexible-routing.md` for flexible per-piece-operation routing, header-only RM DC process name, and no free-text parsing.)* |
| D-06 | **QC:** required on every process; QC enters independent values; operator and QC values are stored separately. RM's own DC QC gate stays in RM and only records the received quantity to close the DC; all measurements are recorded in Production only. |
| D-07 | **QC decision:** a flagged piece waits for the PM. Options: **CONTINUE** (mandatory reason), **EXTRA PROCESS**, **RETURN TO EARLIER OPERATION**, **REJECT AND RESTART**. Flags raise non-blocking alerts. There is no separate override request/approval workflow; an "override" is the PM choosing CONTINUE with a reason. |
| D-08 | **Reject and restart:** the piece is scrapped (history kept); a **replacement piece with a new serial linked to the old one** is created and starts at operation 1. It is blocked until RM shows the ECR material as issued (matched by ECR report number) or the PM releases it manually. |
| D-09 | **Exceptions go only to ECR** (not to RM). ECR returns only an acknowledgement (report number). No costing/responsibility returns. Production never waits for ECR. |
| D-10 | **Completion:** a piece is **Packed** when all its operations are passed; a product is complete when all its pieces are Packed; the **SC becomes Delivered automatically** when all products are complete. No packing/dispatch screens, statuses, roles or dispatch confirmation. Billing is outside Production. |
| D-11 | **Integration is built inside the flow, not at the end.** *(updated 2026-12-02, Phase 18.1)* Production reads RM with a read-only service account (polling + "refresh now") and sends exceptions to ECR's existing intake. Phase 13 polls RM's existing `GET /api/sc` endpoint; Phase 18 builds against the frozen `GET /api/integration/sc` contract (`18.1-rm-payload-contract.md`) in `FAKE` mode first, and RM will be updated later to produce that contract and provide a read-only service role. ECR stays unchanged. |
| D-12 | **MERC and Velan Dashboard:** read access only, later; write access only if required in future. |
| D-13 | **Stack:** Java 21 + Spring Boot, React + TypeScript + Vite, PostgreSQL on Neon, Cloudflare R2, Docker on Render, GitHub Actions, SMTP email. **No Redis** (in-process Caffeine cache). **No RabbitMQ** (database outbox/inbox). |
| D-14 | **Parameters:** types numeric, yes/no, text, signature, image. Tolerance Excel carries SC number, product name and operation values (format TBD). Machine and operator are fixed per operation; a vendor may occasionally do a process. *(updated 2026-12-02, Po decision: Dynamic-values Excel for Phase 21 uses columns `Product Code`, `Operation Code`, `Parameters Name`, `Min`, `Max`, `Target` with no PO/SC/quantity columns; uploaded inside a chosen SC or PO scope; `hm`/`lm` entered as separate rows; `min <= target <= max`, target-only allowed.)* |
| D-15 | **Planning:** the PM daily priority list per operator **and** the full scheduling / capacity / forecast engine are both in scope. |
| D-16 | **Operator UX:** no start/stop buttons; time comes from ready / opened / submitted timestamps. Operators pick pieces from their own queue (no scanning) and enter values in a bulk grid (rows = pieces). *(**Planned - Phase 52, not built:** operators see only scheduled jobs (`PENDING`), no Start/Stop actions, turnaround time = scheduling to operator submit; see D-21.)* |
| D-17 | **Go-live:** new SCs only; an in-progress SC is imported only when the PM asks. *(updated 2026-12-02, Phase 18.1)* First successful sync after go-live records a **baseline** (`available for on-demand import`, zero auto-created). Post-baseline auto-sync creates only newly seen SCs in `SUBMITTED` or `STORES_PENDING`; SCs first seen in later active statuses (`PARTIALLY_ISSUED`, `ISSUED`, `IN_PRODUCTION`, `ADDITIONAL_REQUEST`, `COMPLETED`, `CLOSED`, `ACTIVE`) enter the `available for import` list for PM/Admin (`SC_RM_IMPORT`). |
| D-18 | **Unchanged from the documents:** notification settings are Admin-only; deletion/cancellation is Admin-only; final acceptance by PM or Admin. |
| D-19 | **Rework** supports both extra process (new operation with its own tolerance list) and return to an earlier operation with new instructions; after QC pass the piece continues after the originally failed operation. |
| D-20 | **Vendor QC two routes (RM-linked and manual fallback)** *(Change 2026-12-09 (vendor QC flow))*: A `VENDOR` operation has one QC check sheet (no operator values) reached via **(1) RM-linked route** (`VendorReturnQcPort`: `PENDING -> QC_PENDING` with `vendor_dc_tracker_id` `RECEIVED`/`PARTIAL`) or **(2) Manual fallback** (when RM is down: QC opens `PENDING -> QC_IN_PROGRESS` directly with `vendor_dc_tracker_id = NULL` when the previous operation is `PASSED` and piece/SC are active). `PASS` advances to the next operation; `FAIL` triggers the same 4 PM options. *(**Planned - Phase 52, not built:** see D-21.)* |
| D-21 | **Flexible routing and waiting queue (Planned - Phase 52, not built)** *(Change 2026-12-12)*: Template operation type is only the default route; any operation can be done in-house or by a vendor, decided when its turn comes (`R1`, `R2`). After previous step passes QC, piece is `WAITING` for the next operation (calculated, e.g. `M1TR-I`, `R3`). Waiting queue is filterable by operation and used to schedule jobs to `PENDING` (`R4`, `R5`). Operators see only scheduled jobs, no Start/Stop, turnaround = scheduling to operator submit (`R6`, `R7`). Vendor route: DC raised in RM, inwarded in RM, QC values entered in Production, then piece waits for next operation; RM DC has process name in header only, no free-text parsing (`R8`, `R9`). Proposed items `P1`–`P6` to be decided in `52.1`. |

## B. Open items

| ID | Open item |
| --- | --- |
| O-01 | Source of the delivery/due date (RM `purchase_orders.reference_date` vs manual/Excel per SC). Scheduling priority depends on it. |
| O-02 | Confirm the piece serial format. |
| O-03 | **Set concept.** *[CLOSED 2026-12-02]* Po decided that set items split evenly (`total NOS / 2`) into `"<part name> hm"` and `"<part name> lm"` via `SetProductSplitter`, and the SC remains the automatic delivery unit (`D-10`). |
| O-04 | Confirm D-11 (RM read-only polling, ECR existing intake, ADDITIONAL_PROCESS sent to ECR as REWORK with a label). |
| O-05 | SC cancellation / quantity reduction after work has started. |
| O-06 | Excel format for Dynamic Interval Values (6-column `.xlsx` delivered in Phase 17) and PDF drawing/tolerance extraction details (Phase 21). *(SC/PO/Product Excel import was dropped 2026-12-02.)* |
| O-07 | Real-time mechanism: SSE vs WebSocket. |
| O-08 | QR codes and scanning are removed from the baseline (operators pick from their queue). Confirm they stay out. |
| O-09 | Credential type and minimum length for shop-floor roles. |
| O-10 | Final status vocabulary and reason master. |
| O-11 | Backup, retention and performance targets. |
| O-12 | Who may edit process templates (assumed Admin/PM; Designer selects only). |
| O-13 | *(Phase 52, O1)* Can the PM unschedule or reassign a pending job, and what happens to the timer? |
| O-14 | *(Phase 52, O2)* Is "scheduling" the existing PM daily priority assignment, or a separate action? |
