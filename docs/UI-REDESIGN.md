# UI redesign: Base and Compare

> **Summary** — The plan page has three tabs today (Setup, Timeline, Scenario), and the Scenario tab has its own Setup / Compare toggle, so it is really four views with two layouts. We replace them with **two modes** (Base, Compare) × **two sections** (Input, Plan), using one layout everywhere: **Compare is Base plus A/B**. The compare timeline stops being two stacked panes and becomes **one timeline in which each team lane shows A directly above B**. B may now also change project priority, deadlines and not-before. The home page lists every plan with its latest result.

```mermaid
flowchart LR
    MODE{{Base or Compare}} --> IN[1 · Input<br/>settings, teams, projects, tasks]
    IN --> BTN[Plan / Stop]
    BTN --> PLAN[2 · Plan<br/>cards, timeline, tables]
    MODE -. Compare adds .-> AB[A/B switch, B edits,<br/>paired lanes, A → B values]
```

- **Target look** — `docs/design/plan-page-mockup.html` is a working prototype: open it in a browser and click Base / Compare, Input / Plan, A / B, Projects only, and hover the timelines. The published copy is https://claude.ai/artifact/6qGuct1AS1aeQ8coFusmNB.
- **The prototype is a sketch, not code to port** — it is plain HTML with a toy scheduler. Build with the existing PrimeVue components, `DataGrid.vue` and `PlanTimeline.vue`. The look has shadcn's proportions (8 px radius, 14 px text, 3 px focus ring) in the brand palette: navy primary, orange accent, slate greys. See **Theme** below.
- **Theme** — every colour comes from `frontend/src/tokens.ts`. `BRAND` holds a few anchor shades (navy `#455B8A`, `#30497D`, `#253C6D`; orange `#F2842F`; the neutral palette's name) and `ramp()` blends the rest of each 50–950 scale. `theme.ts` registers them as PrimeVue palettes (`--p-primary-*`, `--p-accent-*`, `--p-surface-*`) and only picks roles: which shade buttons, focus, selection and text use in light and dark. `style.css` builds the app tokens from those variables: `--side-a/b` (A is navy, B is orange), `--good`, `--bad`, `--warn` (out of date, yellow), `--today`, and `--accent`. Orange is B's colour and otherwise only a small mark, never a button or background fill: the logo, the summary cards' links (`--accent-ink`), the current step's underline, the planning spinner, empty-state icons, a hovered plan card and selected text. The sidebar stays neutral. Components use only these tokens, never raw palette colours, so a retheme is an edit to `BRAND`.
- **Out of scope** — the left sidebar (the user will rework it later).

---

## Objectives

- **KISS** — two modes, two sections, nothing else. No tabs.
- **One layout** — every element of Base appears in the same place in Compare. Compare only adds what is needed to read two plans at once.
- **Readable comparison** — the same task, team and day line up vertically for A and B, in one scroll.
- **Less text** — no summaries that repeat what is visible below. Help and shortcuts sit behind icons. No emoji: PrimeIcons only.
- **Home shows results** — each plan's finish date, deadlines and freshness at a glance.

---

## Current state

```mermaid
flowchart LR
    subgraph page [ScenarioPage.vue · route /scenarios/:id/:tab?]
        SET[Setup tab<br/>InputsTab.vue] --- TL[Timeline tab<br/>PlanTab.vue]
        TL --- SC[Scenario tab<br/>AlternativeTab.vue]
    end
    SC --> SC1[Setup toggle<br/>InputsTab locked]
    SC --> SC2[Compare toggle<br/>PlanCompare.vue:<br/>two PlanTimelines, drawer]
    HOME[HomeView.vue<br/>3-step intro] -.-> page
```

- **Two layouts for one job** — Base inputs are a tab, but B's inputs sit inside another tab behind a second toggle.
- **The compare view is hard to read** — two timelines, each with its own scroll, team load and overview strip. A task appears half a screen away from itself. Lanes for teams with no work on a task are drawn empty. Bars carry text ("1 person", "waits 35 d"), and red and green outlines mark changes.
- **Repeated text** — help paragraphs, the shortcut line, "Planned x ago", the stale banner and pane headers repeat what is visible elsewhere.
- **B is resources only** — `ScenarioService.inLine` copies A's projects (priority, deadline, not-before) and tasks over B on every read, save and plan.

---

## Target state

```mermaid
flowchart TD
    subgraph shell [ScenarioPage.vue]
        HEAD[Title row<br/>name · Base / Compare · Saved · undo / redo]
        STEP[StepBar.vue<br/>Setup › Plan or Stop button › Schedule + status]
    end
    HEAD --> STEP
    STEP --> IN[InputsTab.vue<br/>mode: base / b / a-view]
    STEP --> PS[PlanSection.vue<br/>mode: base / compare]
    PS --> CARDS[SummaryCards.vue]
    PS --> TLN[PlanTimeline.vue<br/>optional B result → paired lanes]
    PS --> TAB[PlanTables.vue<br/>Projects · Deadlines]
```

**Routes** (hash routing as today)

| Route | Screen |
|---|---|
| `/scenarios/:id` | Base · Input |
| `/scenarios/:id/plan` | Base · Plan |
| `/scenarios/:id/compare` | Compare · Input |
| `/scenarios/:id/compare/plan` | Compare · Plan |
| `/scenarios/:id/timeline`, `/scenarios/:id/scenario` | Redirect to `/plan` and `/compare`, for old bookmarks |

- **A / B in Compare · Input is local state**, not part of the route. It defaults to B.
- **Names in the UI** — plan · Base · Compare · A · B. The word "Scenario" leaves the UI. Code and API keep `scenario` / `alternative` (see the naming note in `PLAN.md`).

---

## Design decisions

| Question | Options | Decision |
|---|---|---|
| Switch between Input and Plan | Step bar · in-page icon rail · one long page | **Step bar** — reads as a flow, puts the Plan button on the seam between the two steps, and avoids a second sidebar |
| Step names (user, 2026-10-04) | Input / Plan · Setup / Schedule | **Setup › Plan › Schedule** — the button keeps the verb Plan, so the steps need their own names. Routes stay `/input` and `/plan`; the code keeps the section names `input` and `plan` |
| Input layout | Lists on top + tasks full width · side column · chips | **Teams beside Projects on top, Tasks full width** — keeps spreadsheet editing everywhere and gives tasks the width they need for team columns |
| Compare timeline | Paired lanes · overlay · two stacked panes (today) | **Paired lanes, with Overlay as a switch** — keeps all the information in one scroll |
| Home | Cards with a mini timeline · table | **Cards** — suits a handful to a few dozen plans |
| What B may change | Resources only (today) · plus project fields · everything | **Teams, person-days, max people, project priority, project deadline, not-before, task deadline, and leaving projects and tasks out** — projects and tasks themselves stay fixed (no add, remove, rename, reorder, or "waits for" changes) |
| Leaving work out of B (user, 2026-10-03) | Remove in B · switch off in B | **Switch off ("In B" box)** — shows what fits without it, for example in a quarter with a small team. A task out takes every task that waits for it along, all the way down; a project out takes its tasks. B saved as a new plan doesn't have what B leaves out |
| Plan start date, default parallel share, task parallel share in B | Editable · locked to A | **Locked to A** — B is about who does the work and what goes first, not about the work itself |
| "Make B the base" | Yes · no | **No** — user decision |
| Jump to Plan when planning starts | On start · on finish · no | **On start** — the user watches the plan improve; the Plan step shows "Planning…" until the first result arrives. Invalid inputs keep the user on Input |
| Details drawer in Compare | Keep · drop | **Drop** — the hover tooltip and the project finish chart replace it |
| Projects and Deadlines tables under the timeline | Keep · drop | **Keep**, in both modes |
| Empty team lanes | Keep · drop | **Drop**, in both modes, with the row rules below |
| Overview strip | Keep · collapsible · drop | **Drop** — replaced by "Projects only" and per-project collapse |

---

## Screens

### Shared shell

- **Title row** — editable plan name · `SelectButton` Base / Compare (Compare shows small A and B chips) · spacer · `SaveStatus` · undo · redo. Undo and redo act on B's store in Compare and on A's store in Base.
- **Step bar** (`components/shell/StepBar.vue`, new) — one compact flow on the left, `Setup › [Plan] › Schedule`, each step as wide as its content (not stretched across the page). No step numbers; the chevrons give the order:
  - **Left: `Setup`.** It shows a red count badge only when there are validation problems. Clicking the badge opens a popover listing them, and each entry jumps to its cell (today's `showIssue`). This replaces the big "Changes aren't saved until…" box.
  - **Middle, between chevrons: the Plan button**, small and outlined. Grey while the plan is up to date; navy outline, text and faint tint when there is something to plan (no plan yet, inputs changed, or planning failed). It reads `Plan` in Base and `Plan A & B` in Compare. While solving it turns into **`Stop 12 s`** (same outline, red stop icon). Stopping keeps the best schedule so far, as today.
  - **Right: `Schedule` plus one status icon.** The icon shows up to date (green check), out of date (yellow warning: "Setup changed after this schedule was made"), planning (spinner), failed (red), or nothing when there is no plan yet. This replaces "Planned x ago" and the stale `Message`.
- **No summary text under either step** — the user explicitly rejected lines like "3 teams · 4 projects · 15 tasks" and "B differs from A in 3 places".

### Input (Base)

- **Settings line** — `Plan starts [date]` · `Parallel by default [80%]` with an info icon whose tooltip holds the explanation that is in `PARALLEL_HELP` today. This moves out of the page header's `meta-row`.
- **Teams beside Projects** — the same grid as today (`minmax(300px, 2fr) / 5fr`). The Projects help text moves into an info icon in the card header.
- **Tasks, full width**
  - **Card header** — "Tasks", an info icon (the person-days / max people / parallel explanation that is a paragraph today), then on the right a search icon, collapse all, and a keyboard icon (the shortcut list that is a footer line today).
  - **Grid** — sticky header. Columns unchanged (the Deadline column already exists).

### Input (Compare)

- **A/B bar** — a segmented control with `[A] Base` and a lock icon (tooltip: "Read-only. Hold Alt to peek while editing B.") and `[B] Alternative` with an orange count badge (`changeCount`). On the right: `Reset B` (reset icon, with the existing confirm dialog). The title row in Compare (both steps) has `Save B as new plan`: B becomes a new plan, already planned when B's plan is up to date, which opens in Base with its name selected.
- **Hold Alt** while on B to show A; releasing it shows B again. Window blur also returns to B.
- **Coloured spine** — a 3 px left border on the input content: navy (`--side-a`) for A, orange (`--side-b`) for B.
- **Viewing A** — the same three cards, all read-only, showing the base plan's values. No banner.
- **Editing B** — the same three cards:
  - **Settings line** — read-only with lock icons.
  - **Teams** — editable.
  - **Projects** — name read-only. Priority, deadline and not-before are editable.
  - **Tasks** — name, "waits for" and parallel are read-only, shown by a lock icon in the card header with a tooltip. Person-days, max people and deadline are editable.
  - **"Only changed rows"** — a checkbox in the Tasks header.
  - **Changed cells** — an orange fill and outline, with A's value small and crossed out before B's value. Today `DataGrid`'s `changed` callback sets the fill and puts its text in a tooltip; show A's value inline as well.

### Plan (both modes)

Top to bottom:

1. **Summary cards** (`SummaryCards.vue`, new) — left half: Everything done and Deadlines met in the first row, Busiest team across the second (with the other teams' busy shares as small bars). Right half: Project finish at full height. Each number card links down to its section (Projects, Deadlines, Team load):
   - **Everything done** — `result.endDate`.
   - **Deadlines met** — `n of m`, counting project and task deadlines as `PlanTab.vue` does today.
   - **Busiest team** — the team with the highest `utilisation()` and its percentage.
   - **Project finish** — a dot chart, one row per project, x = finish day on a shared scale.
   - **In Compare** — each card shows `A → B` in muted and bold text plus a change tag: green "−18 working days earlier", red "+n later", or grey "no change". The Busiest team card names A's busiest team and shows its A % → B %. The project chart shows a navy A dot and an orange B dot joined by a line, with the change at the right.
2. **Timeline card** — `PlanTimeline.vue`, see the next section.
3. **Tables** (`PlanTables.vue`, new) — stacked full width:
   - **Projects** — Project · Priority · Starts · Done. Compare adds `Done B` and a change column. Priority shows `P2 → P1` when B changed it.
   - **Deadlines** — What · Due (on time / n days late). Compare adds `Due B`. Rows are project and task deadlines, as today.
- **Removed from Plan** — the separate Team load card (`LoadChart.vue`), because team load lives in the timeline footer. Also the plan bar and its KPI pills, now the cards and the step bar.

---

## Timeline

`PlanTimeline.vue` stays the one timeline component. It gains an optional B side.

### Toolbar and legend (both modes)

- **Toolbar** — By project / By team · **search icon** (opens the field. `/` focuses it and `Esc` closes and clears it) · **Projects only** (a labelled toggle button, today's `toggleAll`, moved from the corner into the toolbar) · spacer · `Month / Quarter / Half year / All` · full screen.
- **Compare adds** — `Paired / Overlay` (segmented) and the `Only moved tasks` checkbox (dims rows whose start and end are unchanged).
- **Legend row** under the toolbar — people on it (number when 2 or more) · waiting or paused (hatch) · deadline (diamond). Compare appends, after a divider, `[A] upper line · [B] lower line`.
- **Removed** — `TimelineOverview.vue` (delete the component) and the search field shown by default.

### Rows (both modes)

- **Project row** — collapse chevron · colour dot · name (ellipsis) · change badge (Compare) · priority (`P1`, or `P2 → P1` in orange when B changed it). Track: summary bar, `done 5 Jan` label after it, and a deadline diamond.
- **Task row** — name plus change badge (Compare) on the first line. Team names right-aligned in the label column, one per lane.
- **Only teams with work on the task get a lane** — the union of A's and B's demands, matched by team key. The user asked to drop empty lanes but found mixed lane counts hard to read, so these rules are required:
  1. **Fixed team order** — the order of `doc.groups`, so a one-lane row simply leaves the other teams out.
  2. **A label on every lane** — the team name next to its lane, so nobody has to count lanes.
  3. **Task bands** — every other task row in a project gets a light background (`--p-content-hover-background` at about 70%), so tall and short rows each read as one block.
  4. **Team separators** — a dotted line between team blocks inside a task.
  5. **Minimum row height** — about 32 px, so one-lane tasks don't look squashed.
- **Bars** — project colour. Show a number only when 2 or more people are on it. Waits and pauses are a hatch in the project colour. No inline "waits 35 d" or "1 person" text: that goes in the tooltip. No task outline boxes and no red or green outlines.
- **Deadlines** — a diamond on the project row and a dashed vertical line through its task rows. Task deadlines get a small diamond, as today.
- **Team load footer** — kept (`footer`), collapsible. Each team row shows its name, team size and busy %.
- **Keep** — hover to fade unrelated tasks, click to trace a chain (no dependency arrows: the user found them confusing), double-click to zoom, drag to pan, crosshair date pill, By team view, linked zoom.

### Paired lanes (Compare, default)

```mermaid
flowchart LR
    subgraph row [Task row · Frontend build]
        L1[Dev · A lane<br/>faded bars]
        L2[Dev · B lane<br/>solid bars on orange tint]
        L3[PO · A lane]
        L4[PO · B lane]
    end
    L1 --- L2 -.dotted separator.- L3 --- L4
```

- **Input** — new optional props `compare?: { result: PlanResult; doc: ScenarioDoc }`. Rows are matched by project and task `key` (A and B have different ids and the same keys).
- **Each team lane splits into two 11 px sublanes, 2 px apart** — A above (bars at about 45% opacity) and B below (solid bars on an orange tint of about 9%). In the label column, a 3 px navy tick and an orange tick sit beside the two sublanes.
- **A team only in A or only in B** (B can add or remove teams) — the missing side's sublane stays empty, and the tooltip says "not in A" or "not in B".
- **Project row** — two thin summary bars (A faded above B) and the B done date. If B moved a deadline, A's diamond and dashed line are faded at about 30%.
- **Change badge** — `−4 d` (green) or `+3 d` (red) next to the task or project name: the difference in finish working days, B minus A. Today's `marks` already compute this; move it from outlines to the name.
- **Tooltip** — an A/B table: Dates · each team's people and days waited · then the change tag. Project rows show Priority, Deadline and Done for A and B.
- **Team load footer** — A's load as a dashed navy step line, B's as an orange filled area, plus both team-size lines. The label reads `2 → 3 people` and `85% → 76% busy`.
- **By team view in Compare** — each team's stacked load chart for A, then for B, under one team heading. This is not in the prototype; keep it simple.

### Overlay (Compare, alternative)

- **One bar per task** — B solid in the project colour, A as a dashed navy outline behind it. Change badge next to the name. It respects collapse and Projects only, and the tooltip is the same as in paired view.

---

## Home

- **Grid of cards**, three per row, plus a dashed "New plan" card. The header has "Plans", a search icon, and New plan.
- **Card** — name · "Updated yesterday" · status pill (Up to date / Out of date / Not planned) · mini timeline (one 7 px bar per project in priority order, deadline diamonds) · `Everything done` and `Deadlines` · a footer with `4 projects · 15 tasks · 3 teams` and a B chip showing B's change in finish date (or "not planned").
- **Data** — needs the backend change below. Until then, a card without a run shows "Not planned" and no mini timeline.

---

## Backend changes

**1. B keeps its own project fields and task deadlines** — `ScenarioService.inLine`

| Field | Today | After |
|---|---|---|
| Teams, task demands (person-days, max people) | B's own | B's own |
| Project priority, deadline, not-before (`earliestStart`) | A's | **B's own**, matched by project key |
| Task deadline | A's | **B's own**, matched by task key |
| Projects and tasks (existence, name, order, colour, `dependsOn`, task `parallelPct`) | A's | A's |
| Project and task `excluded` (left out of B) | — | **B's own**, matched by key (`V6__left_out.sql`) |
| Plan `startDate`, `parallelPct` | A's | A's |

- **A project or task new in A** — it enters B with A's values (as new tasks bring their demands today).
- **The `keepTeams = false` fallback** (B invalid after merging) — keeps taking everything from A. Rename the flag to `keepOwn` and update the javadoc.
- **`changeCount` in `lib/alternative.ts`** — also counts project priority, deadline and not-before, and task deadline.
- **Tests** in `ScenarioApiTest` — B's priority and deadline survive a save of A; B's task deadline survives; a project added to A appears in B with A's values; a project removed from A disappears from B; resetting B copies A's project fields again.

**2. Plans list returns each plan's latest result** — `GET /api/scenarios`

- **Extend `ScenarioSummary`** with `teamCount` and a nullable `latest`: `{ status, stale, endDate, deadlinesMet, deadlinesTotal, projects: [{ key, name, color, priority, start, finish, deadline }] }`.
- **Add `alternativeEndDate`** — B's latest finished run's end date, or null.
- **Read only what's needed** — this overlaps with M2.1 #5 (the run list loads every run's full JSON). Select the latest `DONE` run per scenario in one query and read only its `result`. If the result JSON gets large, store the summary on the run when it finishes.

---

## Code map

| File | Change |
|---|---|
| `frontend/src/router.ts` | Four routes plus two redirects (see Routes) |
| `frontend/src/App.vue` | Undo toast picks the store by mode (Compare → `useAlternative`), not `route.params.tab === 'scenario'` |
| `views/ScenarioPage.vue` | Title row with the mode switch. Owns `usePlan` for A (and B in Compare) and the Plan / Stop action. Renders `StepBar` and then `InputsTab` or `PlanSection`. Loads or creates the alternative when entering Compare (moved from `AlternativeTab.load`). `meta-row` removed. |
| `components/shell/StepBar.vue` | New. Steps, seam button, status icon, problems badge and popover |
| `components/InputsTab.vue` | `mode: 'base' \| 'b' \| 'a-view'` replaces the `plan` prop. Settings line and card headers with icons. B: editable project priority, deadline and not-before (today `projectsGrid` is fully read-only when `locked`) and task deadline (today `taskReadonly` locks it); old values in changed cells. Problems box removed. |
| `components/grid/DataGrid.vue` | Show the base value inline in changed cells (a new `base` callback returning A's display text), not only in the tooltip |
| `components/PlanSection.vue` | New, replaces `PlanTab.vue`. Cards, timeline card, tables, error `Message`s |
| `components/plan/SummaryCards.vue` | New |
| `components/plan/PlanTables.vue` | New. Projects and Deadlines tables from `PlanTab.vue`, with the A/B columns |
| `components/plan/PlanTimeline.vue` | Optional `compare` side, paired and overlay rendering, lanes only for teams with work, task bands, team separators, legend row, search icon, Projects only in the toolbar, A/B footer, A/B tooltip, change badges by the name. Overview removed. |
| `components/plan/insights.ts` | Helpers for lanes from the union of team keys, and readiness and gaps per side |
| `lib/alternative.ts` | `changeCount` and per-cell "changed" helpers cover the new B fields |
| `views/HomeView.vue` | Card grid from the extended `ScenarioSummary` |
| `api.ts` | `ScenarioSummary` fields. No new endpoints. |
| Delete | `components/AlternativeTab.vue`, `components/alternative/PlanCompare.vue`, `components/plan/TimelineOverview.vue`, `components/LoadChart.vue` (once unused), `components/PlanTab.vue` |
| `backend/.../service/ScenarioService.java` | `inLine` as above. `list()` adds `latest`, `teamCount`, `alternativeEndDate` |
| `backend/.../api/Dtos.java` | `ScenarioSummary` and a new `LatestRun` record |
| `backend/src/test/.../ScenarioApiTest.java` | Tests for both backend changes |
| `docs/PLAN.md` | Status row, Current state, code entry points (after the build) |

---

## Roadmap

```mermaid
flowchart TD
    S1[1 · Shell<br/>routes, title row, StepBar] --> S2[2 · Input cleanup<br/>Base]
    S2 --> S3[3 · Plan section<br/>cards, tables, Base]
    S3 --> S4[4 · Timeline rules<br/>lanes, bands, Projects only, search icon]
    S4 --> S5[5 · Compare Input<br/>backend B fields + A/B bar]
    S5 --> S6[6 · Paired timeline<br/>+ overlay, compare cards and tables]
    S6 --> S7[7 · Home cards<br/>backend summary]
    S7 --> V{{full check<br/>both modes}}
```

Each step leaves the app working. The user checks it in the browser before the next step starts.

**As built (2026-10-03)** — a Step 0 came first: the shadcn-style theme and Inter. Steps 4 and 6's timeline were built together, because the B side changes the same row model; Compare · Plan moved to `PlanSection` then, before Step 5. All seven steps are built.

**Step 1 — Shell**
- **Routes** — new routes and redirects. `ScenarioPage` gets the title row with Base / Compare, and `StepBar` with Plan / Stop and the status icon.
- **Temporary wiring** — Base · Plan renders today's `PlanTab` without its plan bar. Compare · Input and Plan temporarily render today's `AlternativeTab` modes.
- **Planning** — the Plan button solves (A, or A and B in Compare, skipping a side that is already up to date), shows `Stop · n s`, and switches to Plan as soon as planning starts.

**Step 2 — Input cleanup (Base)**
- **Layout** — settings line, header icons and popovers, and the problems badge and popover on the Input step.

**Step 3 — Plan section (Base)**
- **Components** — `PlanSection`, `SummaryCards` (single values) and `PlanTables`. Remove the KPI pills and the `LoadChart` card.

**Step 4 — Timeline rules (both modes)**
- **Lanes and rows** — lanes only for teams with work, fixed order, labels on every lane, task bands, separators, minimum height.
- **Toolbar** — legend row, Projects only in the toolbar, search behind an icon (`/`, `Esc`). Remove the overview.
- **Bars** — no bar text except people counts of 2 or more. Wait and pause details move into the tooltip.

**Step 5 — Compare Input**
- **Backend** — `inLine` change and its tests.
- **Front end** — `InputsTab` modes, A/B bar, Alt peek, spine colour, old values in changed cells, "Only changed rows", `changeCount` update.

**Step 6 — Compare Plan**
- **Timeline** — the `compare` prop on `PlanTimeline`: paired lanes, A/B footer, A/B tooltip and change badges. Overlay switch and Only moved tasks.
- **Cards and tables** — `SummaryCards` and `PlanTables` in A/B form.
- **Cleanup** — delete `AlternativeTab.vue`, `PlanCompare.vue` and `TimelineOverview.vue`.

**Step 7 — Home**
- **Backend** — summary fields and their tests.
- **Front end** — the `HomeView` card grid.

---

## Scope

| Item | Status | Reason |
|---|---|---|
| Left sidebar | Out | The user will rework it separately |
| "Make B the base" | Out | User decision |
| More than one alternative (B, C, …) | Out | A/B only. YAGNI. |
| Adding, removing or renaming projects or tasks in B | Out | Tasks and projects are the fixed reference between A and B; B can leave them out instead |
| Suggesting what to leave out | Out | User decision: people try it themselves |
| Plan start date and parallel shares in B | Out | Locked to A by decision |
| Compare details drawer | Out | Replaced by the tooltip and project chart |
| Overview strip | Out | Replaced by Projects only and per-project collapse |
| Home table view | Later | Cards first. A list/grid switch if plans grow to dozens. |

---

## Open questions

- [ ] **By team view in Compare** — the default is A's chart over B's for each team. It wasn't prototyped, so confirm it in step 6. Blocks nothing before step 6.
- [ ] **Summary storage for home** — derive it from the latest run's `result` on each list call, or store it on the run when it finishes. Built as "derive": one query reads only the latest finished run of each plan and alternative. `GET /api/scenarios` takes about 10 ms with 2 plans (15 and 20 tasks); still to measure with 20+ plans of 300 tasks.

---

## Verification

**Every step**
- [ ] `docker compose exec frontend-dev sh -c 'npx vue-tsc --noEmit && npx vite build --outDir /tmp/dist-check'` passes.
- [ ] `docker compose run --rm --no-deps -T backend-dev mvn -B -DbuildDir=target-test test` passes (from step 5 on).
- [ ] Open http://localhost:55173 in the browser pane: no console errors, and each changed screen works in light and dark.

**Shell and routes**
- [ ] `#/scenarios/<id>/timeline` redirects to `/plan`, and `/scenario` redirects to `/compare`.
- [ ] Plan starts a run, moves to the Plan step at once and shows the plan improving; the button shows `Stop · n s`, and Stop keeps the best plan.
- [ ] Editing an input after planning turns the Plan status icon yellow, and its tooltip says why.
- [ ] Undo and redo act on B in Compare and on A in Base.

**Input**
- [ ] No help paragraph or shortcut line is visible: both are behind icons.
- [ ] An invalid cell shows a count on the Input step, and the popover jumps to the cell.
- [ ] Compare: A is read-only and Alt shows A while on B. Editing a priority or deadline in B marks the cell orange with A's value and raises the count.

**Plan**
- [ ] Base and Compare show the same four cards, the same toolbar and the same two tables. Compare adds only the A/B parts listed above.
- [ ] A task with one team and a task with three teams are both easy to tell apart (bands, labels, separators).
- [ ] Projects only folds every project, and a chevron opens one.
- [ ] In Compare, hovering a task shows the A/B table, and the date line crosses the whole timeline.
- [ ] A team added in B shows an empty A sublane labelled "not in A".

**Backend**
- [ ] `ScenarioApiTest`: B's project priority, deadline, not-before and task deadline survive saves of A. New and removed A projects flow into B.
- [ ] `GET /api/scenarios` returns `latest` and `alternativeEndDate`, and stays fast with 20 plans (time it with `curl -w '%{time_total}'`).

**Home**
- [ ] Each card matches its plan's Plan step (finish date, deadlines met, status), and a plan without a run shows Not planned.
