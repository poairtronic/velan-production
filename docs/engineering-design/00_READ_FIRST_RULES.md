# Engineering & Design Module — READ FIRST (Agent Rules)

Owner of requirements and backend logic: **Po** (sole developer). These docs are Po's requirement. Existing code is NOT the requirement; it is only the "AS-IS" starting point.

## Reading order
1. `00_READ_FIRST_RULES.md` (this file)
2. `01_MODULE_OVERVIEW_AND_DECISIONS.md`
3. `11_PHASES_S1_TO_S15.md` (find the current phase)
4. Only the page file(s) the current part names: `02_design-inputs.md` … `10_sections.md`

Do not read or explore anything else. Each part lists the exact source files you may open.

## Legend used in every doc
- **[LOCKED]** Po decided. Build exactly this.
- **[REMOVE]** Delete from UI, API and DB (only where a migration is listed for it).
- **[PROPOSED]** Claude's suggestion, not yet approved by Po. Do not build until Po confirms in the alignment part.
- **[ASK]** Unknown. Stop and ask Po (see rule 2). Never assume.

## Hard rules
1. **Backend logic is defined by Po.** Build only from these docs. Never build from your own assumptions or from what the old code happens to do.
2. **When in doubt, STOP and ask Po.** Present generated options, each with consequence and a recommendation, then wait for Po's decision. Nothing tagged [ASK] or [PROPOSED] is built before Po answers.
3. **Every phase starts with an alignment part** (read-only, no code). Open decisions go to Po; nothing is built until answered.
4. **One concern per part.** Every part ends with a mandatory **DONE / NOT DONE checklist with file:line evidence**.
5. **Every phase changes backend AND frontend AND API calls AND linking.** No backend-only phase. The frontend uses real API data. No Stitch HTML, no hard-coded sample data (SC-0042, PO-2026-0412, TMPL-APG-A, OP-FB, MCH-CNC-01, VND-001, RM-DC-2026-041 etc.).
6. **Stitch screens are deleted only in S15.** Until then a page is switched in `frontend/src/routes/AppRoutes.tsx` from `StitchScreenHost` to the new React page at the end of its own phase.
7. **Follow the existing patterns** of the already-built Intake & Orders React pages (layout, toasts, loading/empty/error states, role gating, API client, hooks). Do not invent a new style.
8. **Flyway:** check the highest existing version first (V063 was the last known; V062 and V063 exist). Never edit an applied migration. New migration = next number.
9. **Tests:** during parts run only compile + fast unit tests that need no database, written for what the part built. Never run the full test suite. Never run tests on Neon during parts. One consolidated verification happens at the end of S15 only, and only when Po asks for it.
10. **No E2E scripts.** Po tests manually. Every phase report ends with a click-by-click manual test checklist per role.
11. **A report is rejected** if the test total does not rise by the new tests, or the files-changed list does not match the claims.
12. **Git:** do your own git handling per repo convention. Do not ask Po about branches or merges.
13. **Report:** end every part with a short report with precise details (files changed, endpoints added/changed, migrations, tests added with names, DONE/NOT DONE checklist, open questions).

## Roles
ADMIN, PM, DESIGNER are the roles that matter in this module. All other roles only read master data (`MASTER_DATA_VIEW`).

## Permission names (existing)
`MASTER_DATA_VIEW`, `MASTER_DATA_MANAGE`, `TEMPLATE_MANAGE`, `USER_LIFECYCLE_MANAGE` (must not be used for any master data).
