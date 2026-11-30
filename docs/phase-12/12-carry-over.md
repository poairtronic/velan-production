# Phase 12 — Carry-Over Register

## Phase 13 (RM Read Connector)
- Decide RM vendor mapping (by `vendors.code` or `vendors.name`) and whether an external RM vendor reference column is needed.

## Phase 15 (Process Templates)
- Handle an operation or parameter deactivated while used in an active process template (block SC start or warn) — owner decision needed in Phase 15.
- Template-side rules for `process_templates` and `process_template_steps` (step ordering, `DESIGN`/`RM`/`OPERATION`/`QC` nodes, `usageCount` integration).

## Later Phases
- Designer dynamic-value Excel import and tolerance extraction (Phase 21).
- Operator-to-operation assignment and worklists (Phase 24).
- Section-based operator screens showing only operations of the operator's assigned sections (Phase 25 / 43).
- Frontend UI screens for Master Data (`units`, `parameters`, `checklists`, `machines`, `vendors`, `operations`) (Phases 43–44).

## Completed in 12.6
- ~~12.6: an operation cannot link an empty checklist (`parameterCount = 0`).~~ (**DONE**)
- ~~12.6: an operation requires its linked machines to belong to the operation's own section.~~ (**DONE**)
