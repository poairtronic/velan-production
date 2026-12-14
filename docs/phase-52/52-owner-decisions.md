# Phase 52 — Owner Decisions

All proposed rules (`P1`–`P6`) and open questions (`O1`–`O2`) from [2026-12-12-flexible-routing.md](../updates/2026-12-12-flexible-routing.md) are **PENDING** owner confirmation before Phase `52.2` implementation begins.

| ID | Question / Proposed Rule | Options | Consequence | Recommendation | Status |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `P1` | DC line matching order: (a) pieces marked `"send to vendor"`; (b) else single operation where enough pieces are waiting; (c) else PM picks from attention list. | A) Confirm (a) → (b) → (c)<br>B) Require `"send to vendor"` always | A allows auto-matching when unambiguous; B forces manual marking every time | **A** (confirm `P1`) | PENDING |
| `P2` | Can one vendor trip cover two operations, with QC values for each? | A) Yes, multi-op vendor trip<br>B) One operation per DC | A matches real subcontracting trips; B is simpler | **A** (confirm `P2`) | PENDING |
| `P3` | For vendor work, does QC enter the operation's measurable parameters only? | A) Measurable parameters only<br>B) Full checksheet | A avoids irrelevant in-house checks | **A** (confirm `P3`) | PENDING |
| `P4` | Can QC operations be outsourced to a vendor? | A) No (blocked)<br>B) Yes | A enforces internal QC sign-off | **A** (confirm `P4`) | PENDING |
| `P5` | Are serials tagged at inward automatically when the full quantity returns? | A) Auto-tag on full return<br>B) Always manual tag | A saves QC clicks on full returns | **A** (confirm `P5`) | PENDING |
| `P6` | Can only PM mark `"send to vendor"`, and is marking optional? | A) PM only, optional<br>B) PM + Supervisor, required | A keeps `P1`(b) auto-match working | **A** (confirm `P6`) | PENDING |
| `O1` | Can PM unschedule or reassign a `PENDING` job, and what happens to the turnaround timer? | A) Allow unschedule/reassign; reset `scheduled_at` on reassign<br>B) Allow reassign; keep original `scheduled_at` | A measures time with current assignee; B measures total wait since first schedule | **A** (reset `scheduled_at` on reassign; clear on unschedule) | PENDING |
| `O2` | Is "scheduling" the existing PM daily priority assignment, or a separate action? | A) Unified action (scheduling = assigning to `PENDING` + priority)<br>B) Two separate actions | A avoids duplicate PM work; B adds extra step | **A** (unified scheduling action) | PENDING |
