# Engineering & Design — Phases S1 to S15

Numbering restarts at S1 for this module. Every phase = backend + frontend + API calls + linking (a phase touches only what its concern needs, but never ships backend-only). Every phase starts with an **alignment part (x.0)**: read-only, no code, open decisions go to Po, build nothing until Po answers. Each part ends with a DONE / NOT DONE checklist with file:line evidence. Phase report ends with a click-by-click manual test checklist per role. Tests: compile + fast no-DB unit tests only.

Build order follows dependency: permissions -> shared base + simple masters -> parameters -> checklists -> operations -> templates -> design inputs -> linking -> cleanup.

| Phase | Concern |
|---|---|
| S1 | Permissions, DB cleanup, sidebar/route access |
| S2 | Shared master-data frontend base + Units page |
| S3 | Sections page |
| S4 | Machines page |
| S5 | Vendors page |
| S6 | Parameters page |
| S7 | Checklists page |
| S8 | Operations page + operator checksheet link |
| S9 | Process Templates: list, create/edit, ordered steps |
| S10 | Process Templates: clone, activate/deactivate, in-use rules, role views |
| S11 | Design Inputs: SC list, products table, choose template, Stock, Confirm |
| S12 | Design Inputs: tolerance sheet |
| S13 | Design Inputs: drawings |
| S14 | Cross-module linking and readiness |
| S15 | Stitch cleanup, docs, consolidated verification |

---
## S1 — Permissions, DB cleanup, sidebar/route access
- **1.0 Alignment:** read-only list of exact DB columns/APIs/UI fields to remove (Supervisor, Machine Running/Idle, template dependencies/gates, unit Category/Decimal Precision, operation kind VENDOR/vendor link, extension flag) and whether any other module uses them; confirm G1, G2, G3.
- **1.1 Backend:** new Flyway migration (next number) revoking `TEMPLATE_MANAGE` from DESIGNER and granting `MASTER_DATA_VIEW` to all roles / `MASTER_DATA_MANAGE` to ADMIN, PM; all master controllers and templates: GET -> view, writes -> manage (`SectionController` fixed). Column drops happen in each page's own phase (S2-S10), not here, so nothing is dropped before its page is rebuilt.
- **1.2 Frontend:** `navigation.ts` shows the 8 master pages to all roles (read), Design Inputs to ADMIN, PM, DESIGNER; route guards match.
- **Success:** compile; permission unit tests (DESIGNER 403 on template write; PM and DESIGNER can GET sections).
- **Po tests:** sidebar per role.

## S2 — Shared master-data frontend base + Units
- **2.0 Alignment:** unit-in-use deactivation rule (G1), symbol uniqueness.
- **2.1 Frontend base:** reusable master-data page shell (table, search, status filter, create/edit drawer, status toggle, role-gated buttons, loading/empty/error), typed API client + hooks, following the Intake & Orders pattern.
- **2.2 Backend (Units):** migration dropping Category and Decimal Precision; validations; unit tests.
- **2.3 Units page** (doc 07) on the shell; route switched from Stitch.
- **Po tests (ADMIN, PM, DESIGNER):** 6 seeded units, add/edit/toggle, no Category/Decimal Precision, DESIGNER read-only.

## S3 — Sections
- **3.0 Alignment:** none expected beyond G1-G3; confirm.
- **3.1 Backend:** migration dropping Supervisor; operation count per section; permissions already fixed in S1.
- **3.2 Sections page** (doc 10); route switched.
- **Po tests:** PM and DESIGNER open page without 403; only ADMIN/PM write; no Supervisor.

## S4 — Machines
- **4.0 Alignment:** extra machine fields (default none); whether Running/Idle feeds any other module.
- **4.1 Backend:** migration removing Running/Idle; assigned-operations read.
- **4.2 Machines page** (doc 08); route switched.
- **Po tests:** create/edit/toggle; no Running/Idle.

## S5 — Vendors
- **5.0 Alignment:** which vendor fields; created here only or also RM sync.
- **5.1 Backend:** confirmed fields, remove any operation link, validations.
- **5.2 Vendors page** (doc 09); route switched.
- **Po tests:** create/edit/toggle; no operation selector; no fake codes.

## S6 — Parameters
- **6.0 Alignment:** type lock after use, minimum options for single-select.
- **6.1 Backend:** the 5 types, unit only for numeric, options rules.
- **6.2 Parameters page** (doc 06): type-aware drawer, options editor; route switched.
- **Po tests:** one parameter per type; options only for single-select; unit only for numeric.

## S7 — Checklists
- **7.0 Alignment:** per-parameter mandatory flag; checklist with zero parameters rule.
- **7.1 Backend:** add/remove/reorder parameters, active-only picker, "used in N operations".
- **7.2 Checklists page** (doc 05): ordered parameter list + operator preview; route switched.
- **Po tests:** checklist with 3 types of parameters, reorder persists, preview per type.

## S8 — Operations + operator checksheet link
- **8.0 Alignment:** one vs many checklists; direct operation-parameter link (remove?); target days keep/remove and use; Section mandatory; unique operation name.
- **8.1 Backend:** remove kind/vendor; section, checklist, machines links; "used in N templates".
- **8.2 Operations page** (doc 04): drawer with section, checklist, machines; route switched.
- **8.3 Linking:** operator checksheet read path: operation -> checklist -> ordered parameters with types/options/units.
- **Po tests:** create operation with section, checklist, machines; operator sees the checklist.

## S9 — Process Templates: list, create/edit, ordered steps
- **9.0 Alignment:** same operation twice in a template; min steps to activate; code rule.
- **9.1 Backend:** migration removing dependencies/gates; Admin/PM-only writes; steps add/reorder/remove from active operations.
- **9.2 Templates page** (doc 03): list, create/edit with simple ordered list (no canvas); route switched.
- **Po tests:** ADMIN/PM build a template step by step; DESIGNER sees read-only.

## S10 — Process Templates: clone, activate/deactivate, in-use rules, role views
- **10.0 Alignment:** edit rules when a template is in use (block / affect only new products / require clone); clone default status.
- **10.1 Backend:** clone, activate/deactivate/reactivate, in-use rule enforcement; `ProcessTemplateApplyController` left untouched.
- **10.2 Frontend:** Clone, Activate/Deactivate, in-use warnings, read-only view for other roles; Locked-Prefix Apply hidden.
- **Po tests:** inactive template absent from picker (checked fully in S11); in-use edit rule behaves as decided.

## S11 — Design Inputs: SC list, products table, choose template, Stock, Confirm
- **11.0 Alignment (big):** Stock details (quantity, packing/dispatch/delivery interaction, undo limits, Size Card/Overview display); sub-products handling; template change rules; reopen/edit after Confirm; design permission name for the Designer; layout of the 2 SC-level buttons; derived status labels.
- **11.1 Backend:** SC list summary API; product design state (template, Stock on/off, Confirm, Reopen if allowed); derived SC status.
- **11.2 Frontend (`/engineering/design-inputs`):** Level 1 SC list (search, status filter), Level 2 products table with Choose Template picker (active templates only), Stock toggle, Confirm; deep link `?scId=`; role gating; states; route switched.
- **Po tests (ADMIN, PM, DESIGNER; others blocked):** choose template, Confirm without template/tolerances, Stock, SC status derivation.

## S12 — Design Inputs: tolerance sheet
- **12.0 Alignment:** blank cells, name matching, commit of valid rows when others fail, products without template, how the operator screen uses Min/Max/Target, adaptation of `sc_product_dynamic_values` and old rows.
- **12.1 Backend:** 5-column parser (Product, Operation, Min, Max, Target) with validations, prefilled template download, preview, commit, SC and product scope, replace warning with explicit confirm flag, import history, errors CSV.
- **12.2 Frontend:** Upload Tolerance Sheet dialogs at SC and product level (preview, error rows, replace warning), Download Template, Import History tab, per-product tolerance view.
- **Po tests:** error rows (wrong product/operation, Min > Target, non-numeric); SC-level fill; product-level replace warning (cancel changes nothing).

## S13 — Design Inputs: drawings
- **13.0 Alignment:** max file size; SC-level file count; allowed extensions list (.xls/.xlsx/.doc/.docx/.pdf).
- **13.1 Backend:** PDF/Excel/Word validation, 20 per product, SC-level diagram, replace/delete/download.
- **13.2 Frontend:** Upload Diagram buttons (SC and product), Drawings tab, counts, rejection messages.
- **Po tests:** upload 3 types; 21st file rejected; other types rejected; replace/delete/download.

## S14 — Cross-module linking and readiness
- **14.0 Alignment:** exact readiness rule; how Stock shows on Size Card, Overview, packing/dispatch.
- **14.1 Backend:** `start-readiness` = confirmed or Stock per product, SC derived; piece generation reads template steps and tolerance values and skips Stock products; Shop Floor/Quality read masters, drawings, checklists.
- **14.2 Frontend:** Size Card page link to `design-inputs?scId=` and readiness badge; Overview design status.
- **Po tests:** end-to-end by hand: Size Card -> Design Inputs -> confirm -> start -> shop floor shows the template operations with tolerance values.

## S15 — Stitch cleanup, docs, consolidated verification
- **15.1 Cleanup:** delete the 9 Stitch screens, registry entries, `StitchScreenHost` use for /engineering, unrouted files in `frontend/src/features/engineering/`.
- **15.2 Docs:** update module docs and the decision log (Po approves wording).
- **15.3 Consolidated verification:** one run on the database, only when Po asks. Produces the full module manual test document per role.
