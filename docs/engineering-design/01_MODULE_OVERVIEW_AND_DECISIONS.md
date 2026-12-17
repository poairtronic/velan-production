# Engineering & Design — Overview and Locked Decisions

## What the module is
Sidebar section "Engineering & Design" with 9 pages. It holds the master data that production runs on, and the Designer's workspace.

Dependency order (build order too):
```
Units, Sections, Machines, Vendors, Parameters
   -> Checklists (built from parameters)
      -> Operations (section + checklist + machines)
         -> Process Templates (ordered list of operations)
            -> Design Inputs & Tolerance (per SC / per product)
```

| # | Page | Route | Doc |
|---|---|---|---|
| 1 | Design Inputs & Tolerance | /engineering/design-inputs | 02 |
| 2 | Process Templates | /engineering/templates | 03 |
| 3 | Operations | /engineering/operations | 04 |
| 4 | Checklists | /engineering/checklists | 05 |
| 5 | Parameters | /engineering/parameters | 06 |
| 6 | Units | /engineering/units | 07 |
| 7 | Machines | /engineering/machines | 08 |
| 8 | Vendors | /engineering/vendors | 09 |
| 9 | Sections | /engineering/sections | 10 |

## AS-IS (from the read-only audit)
- All 9 frontend routes render static Stitch prototypes through `StitchScreenHost` (`frontend/src/routes/AppRoutes.tsx:137-160`, `frontend/src/stitch/registry.ts:59-71`). They make **zero** API calls; buttons only show toasts or mutate local JS arrays.
- Three unrouted React files exist in `frontend/src/features/engineering/`. They are not wired in. Treat as disposable.
- Backend controllers, services, repositories and Flyway tables are REAL for all 9 areas. Only `units` is seeded (V019:13-20: mm, µm, HRC, deg, bar, kg).
- Known defects: `SectionController` uses `USER_LIFECYCLE_MANAGE` for every endpoint including GET (lines 31,42,49,55,63); `V061__grant_template_manage_to_designer.sql` grants `TEMPLATE_MANAGE` to DESIGNER; `navigation.ts:88-115` limits operations/checklists/parameters/units to ADMIN+DESIGNER; `navigation.ts:134` shows sections to ADMIN, PM, DESIGNER.

## TO-BE: Locked decisions
| ID | Decision |
|---|---|
| D1 | [LOCKED] Replace all 9 Stitch screens with real React pages wired to `/api/v1/*`. |
| D2 | [LOCKED] Admin and PM create/edit Process Templates. The Designer only selects a template per product. Revoke `TEMPLATE_MANAGE` from DESIGNER by a new migration (V061 stays untouched). |
| D3 | [LOCKED] All roles can READ master data (`MASTER_DATA_VIEW`). Admin and PM WRITE master data (`MASTER_DATA_MANAGE`): Operations, Checklists, Parameters, Units, Machines, Vendors, Sections, Templates. |
| D4 | [LOCKED] The Design Inputs page is visible to ADMIN, PM, DESIGNER only. |
| D5 | [LOCKED] Tolerance sheet = Excel with columns **Product, Operation, Min, Max, Target**. Product name is unique. An operation name appears at most once per product. No parameter column, no unit column. |
| D6 | [LOCKED] Tolerance sheet uploaded at SC level fills all products named in the sheet. The product-level upload uses the same format, applies only to that product, and replaces its earlier values **after a warning message**. |
| D7 | [LOCKED] **Confirm** is per product only. SC design status is derived from its products. A template is NOT mandatory and tolerances are optional. |
| D8 | [LOCKED] A product can be marked **Stock (brought out)**: it skips piece generation, shows as Completed with its full quantity, and can be undone before dispatch. Marked by ADMIN, PM or DESIGNER. Quantity and dispatch details: [ASK] at S11 alignment. |
| D9 | [LOCKED] No "extension" products. Only sub-products exist. Remove any extension flag/UI. |
| D10 | [LOCKED] The Designer does not choose a checklist. Checklists come with the operations in the template. |
| D11 | [LOCKED] No fixed VENDOR kind on operations and no vendor on operations. Any operation can be in-house or at a vendor; this is chosen later, in the waiting hall, by ADMIN or PM. |
| D12 | [REMOVE] Section "Supervisor". Machine "Running/Idle" (Active/Inactive stays). Template "dependencies" and "gates" (steps are plain sequential). |
| D13 | [LOCKED] Units: keep the 6 seeded; Admin/PM add more. [REMOVE] Category and Decimal Precision. |
| D14 | [LOCKED] Parameter types: numeric, yes/no, single-select, text, signature/image. |
| D15 | [LOCKED] Vendors is a standalone vendor-details list with no operation link. |
| D16 | [LOCKED] Drawings are reference-only (no values extracted). Allowed types: PDF, Excel, Word. Product level: each product up to 20 files. SC level: CAD diagram. |
| D17 | [LOCKED] Templates: keep Clone and Activate/Deactivate. Replace the "Visual Flow" canvas by a simple ordered list. Hide "Locked-Prefix Apply to SC" until Po describes how it should work. |
| D18 | [LOCKED] Section = group of operations (e.g. Turning, Milling). |
| D19 | [LOCKED] Machines are assigned to operations (done from the Operations page). |
| D20 | [LOCKED] Checklist = list of parameters. When the operator runs an operation, the checklist shows and the operator enters the static values. |

## Global open questions (ask once, at S1 alignment)
- **G1 [ASK]** Deactivation: an inactive master item cannot be picked for new use (template step, machine assignment, checklist parameter) but stays on existing records. Confirm? (Recommended: yes.)
- **G2 [ASK]** Codes (OP-…, MCH-…, VND-…, etc.): auto-generated by the system or typed by the user? Editable after creation?
- **G3 [ASK]** Delete: no hard delete anywhere, only Active/Inactive, except removing links (step from template, parameter from checklist, machine from operation). Confirm? (Recommended: yes.)

## Cross-module links (must be wired and tested)
- **Intake & Orders → here:** `SizeCardDetailPage.tsx:207` links to `/engineering/design-inputs?scId=${scId}`; the Size Card page reads `GET /api/v1/size-cards/{scId}/start-readiness` (`SizeCardDetailPage.tsx:73,225`). The Size Card page shows stage info only, not template selection.
- **Here → Shop Floor:** machines, sections, operations (+checklists/parameters) and template step order are used when pieces/operations are generated and executed.
- **Here → Quality:** parameters, checklists, drawings are used by QC inspection and operator checksheets.
- **Here → Overview:** design/readiness status feeds SC lifecycle and dashboards.
- **Waiting hall:** operations stay vendor-neutral so Admin/PM can choose in-house or vendor there (not built in this module).

## Phases
See `11_PHASES_S1_TO_S15.md`.
