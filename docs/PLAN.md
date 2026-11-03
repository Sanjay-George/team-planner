# Team Planner: Timefold capacity planner for projects

> **Summary** — We don't plan a start date per task (the Timefold quickstart approach), because "at most N people of a team on a task" on shared teams can't be expressed that way. Timefold searches over a **priority order of tasks**; a deterministic **simulator** turns any order into a schedule by giving each team's whole people to the ready tasks in that order. Quarkus + Postgres + Vue 3, all in Docker from one `compose.yaml`. No Directus: the editing that matters (task × team grid, dependencies, scenario comparison) is domain-shaped, and a generic CMS makes exactly that part worse.

```mermaid
flowchart LR
    UI[Vue UI<br/>setup, timeline, scenario] --> API[Quarkus REST]
    API --> DB[(Postgres)]
    API --> SOLVER[Timefold<br/>searches task order]
    SOLVER --> SIM[Simulator<br/>order to schedule]
    SIM --> SOLVER
```

---

## Status (2026-10-03)

| Milestone | State | What's left |
|---|---|---|
| **M1: functional, ugly** | Done | — |
| **M2: UI/UX + simple planning** | In progress | Steps 3–4 and the gate (plan a real portfolio) |
| **M2.1: review fixes** | Pending | 4 open items (#3, #4, #5, #7); planned after the M2 gate |
| **M2.2: what-if rework** | Done | Done before M2.1, at the user's request |
| **M2.4: multiple scenarios** | Built, in review | Up to three scenarios per plan as tabs, each against Base, and an Overview from two on (2026-10-04); raised to five (2026-10-05). Mockup: `docs/design/scenarios-mockup.html` |
| **M2.3: UI redesign** | Built, in review | All seven steps built on 2026-10-03, with a shadcn-style theme on PrimeVue in the brand palette (navy primary, orange accent, slate greys; all from `tokens.ts`). The user checks it in the browser. Spec: `docs/UI-REDESIGN.md` |
| **M3: prod + sharing** | Later | Prod image, SSO, parked items |
| **Dated team sizes** | Built, in review | Size changes per team (2026-11-03), done ahead of M3 at the user's request, with a setup cleanup: compact task-team columns, no shading on max people before effort, Teams sized to their columns |

**Next up** — the user reviews M2.3 in the browser. Then the two open questions in `docs/UI-REDESIGN.md` (By team view in Compare, summary storage for home).

**Resume in a new session**
- **Start** — `docker compose --profile dev up`, then open http://localhost:55173 (API on :58080).
- **Tests** — `docker compose run --rm --no-deps -T backend-dev mvn -B -DbuildDir=target-test test` (45 tests).
- **Frontend checks** — `docker compose exec frontend-dev sh -c 'npx vue-tsc --noEmit && npx vite build --outDir /tmp/dist-check'`.
- **Read** this file, then `README.md`. Code entry points:
  - `backend/.../solver/ScheduleSimulator.java` (staffing rule), `PlanScoreCalculator.java` (score)
  - `backend/.../service/SolveService.java` (runs, warm start), `ScenarioService.java` (save, alternative kept in line, plans list with latest result)
  - `frontend/src/tokens.ts` (brand colours: the one place to retheme), `theme.ts` (PrimeVue preset and colour roles), `style.css` (app tokens such as A/B, status and sidebar colours; shared `ui-card`, `ui-tag`, `ui-table`)
  - `frontend/src/views/ScenarioPage.vue` (mode, step, both plans' runs, Plan / Stop), `components/shell/StepBar.vue`
  - `frontend/src/components/grid/DataGrid.vue` (spreadsheet grid), `InputsTab.vue` (inputs: base, B, read-only A)
  - `frontend/src/store.ts` (autosave, undo), `lib/validate.ts` (client-side copy of `ScenarioValidator`)
  - `frontend/src/components/PlanSection.vue` with `plan/SummaryCards.vue`, `plan/PlanTables.vue`, `plan/PlanTimeline.vue` (one timeline, optional B side), `plan/summary.ts`, `plan/insights.ts` (why a task waits)
  - `frontend/src/lib/alternative.ts` (A/B differences), `lib/plans.ts` (runs), `views/HomeView.vue` (plan cards)
- **Git** — the user commits and pushes; no remote yet.

---

## Objectives

- **Earliest reasonable timelines** — per-project finish dates from team sizes, per-task person-days and max people, the parallel share, and dependencies.
- **Project priority** — P1 projects are planned first, everything else around them; only deadlines outrank priority.
- **Scenarios** — try other teams (added, removed, resized) and their work on the same projects and tasks, plan both, and compare the plans.
- **Usable by non-technical people** — POs and managers maintain teams, projects and tasks without help: spreadsheet-like editing, paste from Excel, plain language, autosave.
- **Fast enough feedback** — a plan in 30 s at most by default, configurable in `.env`; acceptable for tens of projects and a few hundred tasks (to be confirmed at the M2 gate).
- **Two-minute quick start** — `docker compose --profile prod up` to a working app on a clean machine (M3).

---

## Current state

```mermaid
flowchart LR
    MODE{{Base · Scenario 1–3 · Overview}} --> IN[1 · Input<br/>settings, teams, projects, tasks]
    IN --> BTN[Plan / Stop]
    BTN --> PLAN[2 · Plan<br/>cards, timeline, tables]
    MODE -. a scenario adds .-> AB[A/B switch, B edits,<br/>paired lanes, A → B values]
    MODE -. Overview .-> OV[every scenario against Base:<br/>table, project finish, team load]
```

- **Shell** — a title row (name, tabs Base · scenarios · + · Overview, save status, undo, redo) and a step bar: `1 Input` with a red problems badge, the Plan / Stop button on the seam, `2 Plan` with one status icon (up to date, out of date, planning, failed). Routes `/scenarios/:id[/1|2|3][/plan]` and `/scenarios/:id/overview`; `/timeline`, `/scenario` and `/compare[/plan]` (now scenario 1) redirect.
- **Input** — a settings line, then Teams beside Projects and Tasks full width, in one spreadsheet grid (`DataGrid.vue`): keyboard navigation, range selection, fill-down, TSV copy/paste, drag to reorder or move tasks between projects, a searchable "waits for" picker that can't create loops, inline validation, autosave 800 ms after the last edit, 100-step undo/redo. Help, search, collapse and shortcuts sit behind icons.
- **Plan** — four summary cards, one custom SVG timeline (by project: a lane only for each team with work, task bands, hatched waits; by team: load stacked by task; team-load footer, Projects only, search behind an icon, zoom presets, click a task to trace its dependency chain; no arrows), and Projects and Deadlines tables.
- **Scenarios** — up to five hidden copies per plan ("alternatives" in code), numbered 1–5: the number picks the colour (orange, teal, berry, violet, olive; `--plan-1..5`, set as `--side-b` by `.slot-N`) and is reused only after a delete. Names default to "Scenario N"; the tab menu renames, duplicates (inputs, plus the latest plan when up to date) and deletes. Only the open scenario is edited (`useAlternative`); switching tabs flushes it and re-reads all scenarios. Each scenario is compared with A (Base) only, as B; there is no plan-all.
- **Compare (a scenario's tab)** — B has its own autosave and undo. B keeps its own teams, their work on each task, project priority, deadline and not-before, and task deadlines; the rest is re-synced from A on every read, save and solve. Input switches between B (changed cells orange, A's value crossed out) and read-only A (hold Alt to peek). Plan shows A and B in the same cards, tables and one timeline: each team lane splits into A above B, or B over A's outline. **Save as new plan** (title row, in a scenario) copies B into a plan of its own, with B's latest plan when that is up to date, so B becomes the base of the next round; the original and its B stay.
- **Overview** — from two scenarios on: a comparison table (everything done with the change vs Base, deadlines met with the missed ones, changes in words), project finish dots per plan, and team load (busy %, a load curve, size changes). Out-of-date or unplanned scenarios are greyed; "Best" (fewest missed deadlines, then earliest finish) needs two up-to-date ones.
- **Home** — a card per plan: status, a mini timeline, finish date and deadlines met. No scenario info.
- **Names** — UI *plan* = code/API `scenario`; UI *B* or *alternative* = code/API `alternative` (`what_if_of` in the database).
- **Real data so far** — "master.ing scaled up" (15 tasks, 2 teams): the plan reads as staffable (1 → 2 people per task, almost no pauses; Backend 93% busy, Frontend 65%). Too small to count as the M2 gate.

---

## Architecture

```mermaid
flowchart LR
    subgraph dev [profile: dev]
        FE[frontend-dev<br/>node:24, Vite HMR<br/>:55173]
        BE[backend-dev<br/>maven:3.9-temurin-21<br/>quarkus:dev :58080]
    end
    subgraph prod [profile: prod, M3]
        APP[app<br/>temurin-21-jre<br/>Quarkus + built Vue :58090]
    end
    DB[(db<br/>postgres:17-alpine<br/>:55432)]
    FE -->|/api proxy| BE --> DB
    APP --> DB
```

- **Solver works on an immutable snapshot** — the scenario is mapped to plain solver objects at solve start and stored on the run, so edits during a solve can't corrupt it.
- **Dev is two containers with bind mounts** — Vite HMR for the UI; Quarkus dev mode recompiles on the next request. No host toolchain needed.
- **Prod is one container (M3)** — Quarkus serves the built Vue bundle and `/api` on one port; no nginx, no CORS.

| Service | Profile | Image | Host port | Notes |
|---|---|---|---|---|
| `db` | always | `postgres:17-alpine` | `127.0.0.1:55432` | Volume `pgdata`; `docker/db-init/01-test-db.sql` creates `teamplanner_test` |
| `backend-dev` | `dev` | `maven:3.9-eclipse-temurin-21` | `58080`, debug `55005` | Bind `./backend`; volume `m2` |
| `frontend-dev` | `dev` | `node:24-alpine` | `55173` | Bind `./frontend`; volume `ui-node-modules` on `/app/node_modules` |
| `app` | `prod` | `Dockerfile` (multi-stage) | `58090` | Drafted, not yet built successfully |

- **Settings in `.env`** — host ports (`DB_PORT`, `API_PORT`, `UI_PORT`, `APP_PORT`, `DEBUG_PORT`), DB credentials, `VITE_USE_POLLING`, and the search time (`SOLVER_TIME_LIMIT`, `SOLVER_UNIMPROVED_LIMIT`). Every value has a default in `compose.yaml`; `.env.example` lists them.
- **Tests use the compose `db`** — no Dev Services or Docker-in-Docker; `-DbuildDir=target-test` keeps them out of the dev server's `target/`.
- **Hash routing** (`/#/scenarios/…`) — Quarkus needs no SPA fallback route.

---

## Solving model

```mermaid
flowchart LR
    ORDER[Task order<br/>list variable] --> SIM{{people to ready tasks<br/>by priority, whole people}}
    SIM --> SCHED[Task start/end<br/>people per team over time]
    SCHED --> SCORE[BendableScore]
    SCORE --> LS[Late Acceptance<br/>list moves] --> ORDER
```

**Timefold domain** (`solver/`)
- **`PlanSolution`** — facts: the index-based `SimModel` and the tasks; score `BendableScore` with 1 hard and 6 soft levels.
- **`TaskSequence`** — the single planning entity, `@PlanningListVariable List<PlanTask>`.
- **`PlanScoreCalculator`** — an `EasyScoreCalculator` that runs the simulator. Enough because the score is one global simulation, not a sum of local matches.
- **Start order built by us** — topological order by (priority, project position, task position); local search only. A warm start (any "Plan again", and the alternative in "Plan both") starts from the previous plan's order, matched by task `key`, so unchanged inputs never get a worse plan.
- **Determinism** — fixed `randomSeed`, `NO_ASSERT` (reproducible in Timefold 2.x), single-threaded per solve.
- **Search time** — `quarkus.timefold.solver.termination.spent-limit` / `unimproved-spent-limit` in `application.properties`, fed by `SOLVER_TIME_LIMIT` (default `30s`) and `SOLVER_UNIMPROVED_LIMIT` (default `10s`). Tests use 10 s / 3 s.
- **Measured speed** — ~113,000 move evaluations/s on the 15-task sample; ~1,000–2,000/s at 300 tasks. At 300 tasks the old 3 s cut-off stopped after ~2,600 steps; with 30 s it used the full limit and still improved (P1 −209 → −191).

**Simulator** (`ScheduleSimulator`, pure Java)
- **Whole people, moving by priority** — on each working day, every team's people go to the ready tasks in order. Max people is an upper bound, not a target: each person beyond a task's first is its own entry in the order (an "extra"), so the solver decides whether a task gets its second person before other tasks get their first (user, 2026-10-12: max 2 must never plan worse than max 1). Nobody sits idle while a ready task could use them. When a task earlier in the order becomes ready, it takes people from later ones (as at the next stand-up).
- **Teams start independently** — each team starts its part as soon as someone is free; the task ends when the last part ends.
- **Parallel share** (Amdahl's law) — with parallel share `p` (scenario default 80%, or the task's own), `c` people do `c / (p + c × (1 − p))` person-days per working day, so `days = ⌈person-days × (p + c × (1 − p)) / c⌉`. At 80%, 20 person-days with 2 people take 12 days and use 24 person-days of team time.
- **Events** — allocation only changes when a task finishes or becomes ready, or a team grows or shrinks, so the loop jumps between events. A team without people waits for its next size change instead of giving up.
- **Dependencies** — a successor starts the next working day at the earliest; successors of unplanned work stay unplanned.
- **Horizon** — 1,300 working days (~5 years); unfinished tasks get a hard penalty.
- **Rejected rules** — fractional sharing (M1: "0.3 → 0.9 → 1.2 people" can't be staffed) and fixed crews (a task waited for its whole crew, leaving people idle while work was ready).

**Score levels** (most significant first)

| Level | Meaning |
|---|---|
| hard[0] | −(Σ project and task deadline lateness in working days + 10,000 × unfinished tasks) |
| soft[0..4] | −Σ finish day of projects in priority tier P1..P5 |
| soft[5] | −Σ task end days (tiebreak: compact schedule) |

---

## Data model

```mermaid
erDiagram
    scenario ||--o{ resource_group : has
    scenario ||--o{ project : has
    project ||--o{ task : has
    task ||--o{ task_demand : needs
    resource_group ||--o{ task_demand : supplies
    task ||--o{ task_dependency : "depends on"
    scenario ||--o{ solve_run : runs
    scenario |o--o{ scenario : "copied from"
    scenario |o--o{ scenario : "alternatives of (up to 5)"

    scenario { uuid id PK; date start_date; smallint parallel_pct; jsonb holidays; uuid parent_id FK; uuid what_if_of FK; smallint slot; int version }
    resource_group { uuid id PK; uuid key; numeric capacity_fte }
    project { uuid id PK; uuid key; smallint priority; date deadline; date earliest_start }
    task { uuid id PK; uuid key; date deadline; date earliest_start; smallint parallel_pct; boolean done; int sort_index }
    task_demand { uuid task_id PK; uuid group_id PK; numeric effort_md; numeric people_fte }
    task_dependency { uuid task_id PK; uuid depends_on_id PK }
    solve_run { uuid id PK; text status; jsonb input_snapshot; jsonb task_order; jsonb result; timestamptz started_at }
```

- **Holidays are a JSON list on `scenario`** (`V7__holidays.sql`) — `[{from, to, name}]`, no FKs, always read whole. Copied into each run's snapshot and returned in its result, so the timeline shades the days that plan used.
- **Column names are historical** — `capacity_fte` is the team size and `people_fte` the max people, both whole people since `V5__whole_people.sql`. Renaming isn't worth a migration.
- **Effort is remaining effort** — `start_date` is "today"; re-plan by updating remaining person-days. No progress tracking.
- **Done tasks stay in the plan** (`V10__task_done_not_before.sql`) — a task marked done isn't planned and tasks that wait for it no longer wait (`ScenarioService.inPlan`), so finished work needn't be deleted. Set on the plan only; scenarios follow it, and a scenario saved as a new plan keeps them done. A task's own `earliest_start` ("not before") works like the project's, the later one wins; scenarios can change it.
- **`key`** — copied on copy and alternative, so plans and inputs are matched across scenarios.
- **Validation on save** (`ScenarioValidator`, mirrored in `lib/validate.ts`) — dependencies form a DAG within the scenario (400 with the cycle); person-days ≥ 0 with at most 2 decimals; team size and max people whole, max people 1 or more (more than the team is fine: a task gets whoever is free); each team's size changes have a date, at most one per day, and a whole size ≥ 0; priority 1..5; parallel share 0..100.
- **Saving rewrites the children** — a whole-document PUT deletes and re-inserts groups, projects and tasks with the client's ids, so ids stay stable. Revisit when a table first references `task` or `project` (it would be wiped by `ON DELETE CASCADE`).
- **Alternatives** — `what_if_of` (name kept from the first version) is `ON DELETE CASCADE`; `slot` (1–3) is unique per plan (`V8__scenarios.sql`); alternatives are hidden from the scenario list.
- **Stale runs** — flagged in the API when `scenario.updated_at > run.started_at`.
- **Startup recovery** — runs left in `SOLVING` after a restart are marked `FAILED`.

---

## REST API (`/api`)

| Method | Path | Purpose |
|---|---|---|
| GET / POST | `/scenarios` | List / create (empty) |
| POST | `/scenarios/sample` | Create the sample (used by tests; no button in the UI) |
| GET / PUT / DELETE | `/scenarios/{id}` | Full document; PUT carries `version` (409 on mismatch) |
| POST | `/scenarios/{id}/clone` | Copy with new ids, same keys, `parent_id` set ("Make a copy" in the sidebar) |
| POST | `/scenarios/{id}/solve` | Body: optional `warmStartRunId` (a run of this scenario or its original) → run id |
| GET | `/scenarios/{id}/runs` | Run history, newest first (up to 50) |
| GET / POST | `/scenarios/{id}/alternatives` | The alternatives by number, each in line with the plan / create one with the lowest free number: a copy of the plan, or of alternative `from` with its up-to-date plan (409 at five) |
| POST | `/scenarios/{id}/alternatives/{altId}/reset` | The alternative with the plan's teams, work and dates again (same id, name and number) |
| POST | `/scenarios/{id}/alternatives/{altId}/copy` | A new plan from the alternative (parent: the plan), with its latest plan copied when it is up to date |
| GET / DELETE | `/runs/{id}` | Status, best plan so far, result / stop solving |

- **Plan results** — per task: start/end and segments `{groupId, from, to, people}`; per team: load segments `{from, to, people}`. Runs saved before this rename store `fte`; the DTOs read it via `@JsonAlias`.
- **Comparison is client-side** — the UI has both results and matches tasks, projects and teams by `key`.

---

## Design decisions

| Question | Options | Decision |
|---|---|---|
| Planning variable | Start date per task · task order + simulator | **Task order + simulator** — the only way to express max people on shared teams |
| Score calculator | Constraint Streams · Easy | **Easy** — the score is one global simulation |
| Priority semantics | Weighted · lexicographic tiers | **Lexicographic tiers P1–P5** — "plan around X" exactly; bendable levels are fixed at compile time, hence the cap of 5 |
| Staffing rule | Fractions · fixed crews · whole people by priority | **Whole people by priority** (user, 2026-10-02) — teams work in sprints, people move between tasks, nobody idles while work is ready |
| Content management | Directus · purpose-built editor | **Purpose-built Vue editor** — the grid, dependencies and scenario comparison are what users struggle with, and Directus makes them worse; revisit only for many-user roles or audit |
| What-if | Run-level overrides · "+1 person per team" batch · free copy · resources-only copy | **Resources-only copy, one per plan** (user, 2026-10-02, replacing the free copy) — the comparison is only about resources: teams can be added, removed or turned off (size 0) and their work per task changed; projects, tasks and deadlines always follow the plan. A plan's later edits to person-days don't reach the scenario (highlighted cells show it; "Reset") |
| Persistence | JSON files · JSONB document · relational | **Relational inputs, JSONB run results** — FK integrity for dependencies; results are always read whole |
| Concurrent editors | Last write wins · optimistic locking | **Optimistic locking** on `scenario.version` |
| Saving | Explicit Save · autosave | **Autosave** with 100-step undo/redo; pauses while validation reports problems |
| Live progress | Poll · SSE | **Poll every 1 s** — works; SSE is an open question (step 4) |
| Search time | Fixed in `solverConfig.xml` · configurable | **Configurable in `.env`**, 30 s / 10 s by default — the 3 s cut-off tuned on 15 tasks stopped searching too early at 300 |
| Timeline | vis-timeline · frappe-gantt · custom SVG | **Custom SVG** (`PlanTimeline.vue`) — vis-timeline couldn't show people per team inside a task or a team view |
| UI kit | PrimeVue · Naive UI · Vuetify | **PrimeVue 4.5.5, pinned** — v5 needs a commercial licence; only basic parts are used, so switching stays cheap |
| Inputs grid | PrimeVue DataTable · custom grid | **Custom `DataGrid`** — DataTable has no arrow navigation, range selection, fill-down or multi-cell paste |
| Infrastructure | Flyway · Hibernate ORM with Panache · one `compose.yaml` with profiles · Quarkus serves the SPA · compose `db` for tests | All chosen for least moving parts |

---

## Roadmap

```mermaid
flowchart TD
    M23[M2.3<br/>UI redesign] --> S3[M2 step 3<br/>run history]
    S3 --> S4[M2 step 4<br/>onboarding, live progress]
    S4 --> G2{{M2 gate<br/>plan a real portfolio}}
    G2 --> M21[M2.1<br/>review fixes]
    M21 --> M3[M3<br/>prod, SSO]
```

**Done** — M1 (Docker env, schema, simulator, Timefold, REST API, plain UI); M2 steps 1–2 (theme, app shell, spreadsheet inputs, autosave), feedback rounds 1–3 (task deadlines, moving tasks, plain wording, custom timeline, 16 px text, team lanes, collapsible sidebar, compact header), step 5 (whole people + parallel share); M2.2 (what-if copy and plan compare). Details are in the git history.

### M2.3: UI redesign — built, in review

Designed and approved on 2026-10-03 and built the same day. Everything is in `docs/UI-REDESIGN.md`: decisions, screens, timeline rules, backend changes, a file-by-file code map, the build order and checks. The prototype is `docs/design/plan-page-mockup.html`; it sets layout and behaviour, while colours and controls follow a shadcn-style PrimeVue preset in the brand palette from `tokens.ts`. `AlternativeTab.vue`, `PlanTab.vue`, `PlanCompare.vue`, `TimelineOverview.vue` and `LoadChart.vue` are gone.

### M2: remaining

**Step 3: rest of the Plan tab**
- **Run history** — sparkline of the overall finish date across runs. Value is unproven; see Open questions.
- **Utilization heatmap** — probably not needed: the "By team" view already shows the bottleneck. Decide at the gate.

**Step 4: onboarding and robustness**
- **Onboarding** — empty and loading states throughout.
- **Stale pooled connection** — the first API request after a Postgres restart fails; add connection validation to the datasource config.
- **Live solving over SSE** — see Open questions; polling every second works today.

**Gate** — plan a real portfolio of realistic size (100+ tasks, every team) with the new UI: plans read as staffable, and the search time gives good plans at that size. Findings join M2.1.

### M2.1: review fixes — pending

From the 2026-10-02 review. #2, #6, #8–#11 are resolved and no longer listed.

| # | Issue | Where | Fix |
|---|---|---|---|
| 3 | **API and dev UI open to the local network** — `docker compose ps` shows `0.0.0.0:58080` and `0.0.0.0:55173`; no auth | `compose.yaml` (`backend-dev`, `frontend-dev` ports) | Bind to `127.0.0.1` like `db`, overridable from `.env` |
| 4 | **Stopping a queued run leaves it `SOLVING`** — Timefold 2.7 cancels a scheduled job without calling the final-solution handler; the `live` entry leaks. Reachable when more runs start than there are solver slots ("Plan both" starts two) | `SolveService.stop()` | If the job was still scheduled, finish the run with its start order |
| 5 | **The run list loads every run's `input_snapshot` and `result`** to read one date | `SolveService.list()`, `lib/plans.ts` | Select summary columns only; add `limit=1` for the latest plan |
| 7 | **A no-op `<constructionHeuristic/>`** runs although we build the start order (logs "step total (0)") | `solverConfig.xml` | Remove it |

**Accepted as is** — recorded so they aren't rediscovered

| # | Issue | Reason |
|---|---|---|
| 12 | A project of only zero-effort tasks done on day 0 shows no finish date | Rare; a milestone-only project at plan start carries no information |
| 13 | A `null` in `dependsOn` gives 500 instead of 400 | Only hand-written API calls can send it |
| 14 | A save between reading the scenario and setting `run.startedAt` produces a run not flagged stale | Millisecond window; a re-plan fixes it |
| 15 | Deleting a scenario mid-solve logs a failure when the run finishes | Log noise only |

### M3: prod and sharing — later

- **Prod image + quick start** — finish the multi-stage `Dockerfile` (`node:24-alpine` build → Maven package with the bundle in `META-INF/resources` → `eclipse-temurin:21-jre-alpine`), `app` service, healthcheck. A cold build takes 10+ minutes on this network, so publishing to GHCR (quick start becomes a pull) is the likely route to two minutes.
- **Shared company server behind SSO** — login proxy in front of the app; no in-app users.
- **Part-time calendars, team leave, PDF export** — see Scope.

---

## Scope

| Item | Status | Reason |
|---|---|---|
| Directus / generic CMS | Out | Worse at the domain-shaped editing; a second app |
| Named people, skills, load per person | Out | Teams are pools by decision; the "By team" timeline shows who is busy on what instead |
| Weighted priorities | Out | Tiers match "plan around X"; revisit only if asked |
| Progress tracking, actuals | Out | Effort is remaining effort; YAGNI |
| Buffers (focus factor, padding) | Out | Estimates already include buffer; a buffer goes in the team size |
| Optimal-proof solving (CP-SAT) | Out | "Reasonable, not absolute best" by requirement |
| Kubernetes, CI/CD | Out | One compose file is the deployment unit |
| Paste with a column-mapping preview | Deferred | Basic paste onto "Add a task" covers the common case; add if the gate shows a need |
| More than one scenario per plan, comparing two arbitrary plans | Deferred | YAGNI until asked; "Reset" covers the common case |
| Holidays | Done (2026-10-03) | Per plan, entered by hand as date ranges (e.g. Christmas week); `WorkCalendar` skips them like weekends, so the simulator and score are unchanged. B uses A's. No country presets: only long breaks matter to the plan (user) |
| Team leave, part-time calendars | M3 | The simulator has team size per day now (dated team sizes); leave can build on it |
| Team size changes over time | Done (2026-11-03) | Per team, "size N from date" (`resource_group.size_changes`, JSON like holidays), absolute rather than +1/−1 so edits never shift later dates. The simulator stops at each change and hands everyone out again; extras go up to the team's largest size. No ramp-up for new people |
| Auth, roles | M3 | SSO via a login proxy |
| PDF / image export | M3 | Screenshots suffice for now |

---

## Open questions

- [ ] **Is the run-history sparkline (step 3) worth building?** — blocks closing step 3. Recommendation: drop unless the gate shows people compare runs over time.
- [ ] **Is SSE worth it over 1 s polling?** — blocks closing step 4. Recommendation: drop; polling works and shows the best plan so far.
- [ ] **Are 30 s / 10 s the right defaults?** — blocks the gate. At 300 tasks the solver still improved at 30 s; settle with a real portfolio.

---

## Learned the hard way

- **Timefold is 2.7, not 1.x** — scores live in `ai.timefold.solver.core.api.score` (`BendableScore` is long-based); `SolverManager<Solution>` has one type parameter and uses `solveBuilder()`; no `REPRODUCIBLE` mode (`NO_ASSERT` with a fixed seed is reproducible). Termination limits are runtime properties (`quarkus.timefold.solver.termination.*`) that override `solverConfig.xml`.
- **Env vars outrank `%test.` properties** — a plain `QUARKUS_DATASOURCE_JDBC_URL` beats `%test.quarkus.datasource.jdbc.url`, so compose sets `_TEST_QUARKUS_DATASOURCE_JDBC_URL`. For the solver limits, `.env` feeds custom `SOLVER_*` variables into a default expression so `%test.` values still win. `clean-at-start` is off so a misrouted URL can't wipe data.
- **`.env` changes need a recreated container** — `docker compose --profile dev up -d` recreates containers whose settings changed; `docker compose restart` keeps the old environment.
- **DB init must be `.sql`** — a bind-mounted `.sh` init script fails with "bad interpreter: Permission denied" on this Mac.
- **Network is slow** (30–400 kB/s) — first starts take 10+ minutes; later starts use the `m2` and `ui-node-modules` volumes. `dependency:go-offline` fails on Quarkus artifacts.
- **PrimeVue 5 and primeicons 8 are no longer MIT** (since July 2026) — pinned PrimeVue 4.5.5, `@primeuix/themes` 1.2.5, `primeicons` 7.0.0 with `--save-exact`. Don't upgrade without a licence decision.
- **PrimeVue overlays close when an ancestor scrolls** — focus inside them with `preventScroll: true`.
- **Vite** — reloads the page the first time it bundles a new dependency (resets UI state; not an app bug). Its dependency cache outlives removed packages (`504 Outdated Optimize Dep`): `docker compose exec frontend-dev rm -rf node_modules/.vite`, then `docker compose restart frontend-dev`.
- **The browser pane** — screenshots can lag behind the DOM and fail while the pane is hidden, and a hidden pane throttles animation frames; check state with `read_page` or JavaScript and use longer waits.
- **`frontend-dev` still mounts an old anonymous `node_modules` volume** until recreated: `docker compose --profile dev up -d --force-recreate frontend-dev`.
- **UI bundle** — first load 736 kB (175 kB gzipped), mostly PrimeVue; Timeline and Scenario are lazy-loaded with echarts. Acceptable for an internal tool.

---

## Verification

**M2 gate**
- [ ] Import or enter a real portfolio (100+ tasks, every team); plan it; check that teams stay busy and the plan reads as staffable.
- [ ] Plan it with the default search time, then with `SOLVER_TIME_LIMIT=2m`; compare finish dates per tier to decide the default.
- [ ] With 10+ teams, the task grid stays usable (horizontal scroll, sticky task names).
- [ ] Real mouse, trackpad and Safari pinch on the timeline, and synced scrolling in the compare view (only synthetic events tested so far).

**M2 step 4**
- [ ] `docker compose restart db`, then the first `GET /api/scenarios` succeeds.

**M2.1**
- [ ] #3: `docker compose ps` shows `127.0.0.1:58080` and `127.0.0.1:55173`.
- [ ] #4: start "Plan both" on more scenarios than solver slots, stop a queued run → `GET /api/runs/{id}` reports `DONE` within 2 s.
- [ ] #5: `GET /api/scenarios/{id}/runs` doesn't read `input_snapshot` or `result` (check the SQL log); the Plan tab still shows the latest plan.
- [ ] #7: the solver log has no "Construction Heuristic phase" line.

**Search time (done 2026-10-02)**
- [x] `docker compose --profile dev --profile prod config` shows `SOLVER_TIME_LIMIT` and `SOLVER_UNIMPROVED_LIMIT` on `backend-dev` and `app`.
- [x] A 300-task plan runs for the full 30 s (`Solving ended: time spent (30001)`); the Plan tab shows "Looking for a better plan · 5 s".
- [x] Backend tests pass with the 10 s / 3 s test limits (25 tests).

**Regression, after any change to the simulator or score**
- [ ] Backend tests pass (command under Status).
- [ ] The sample plans in about 10 s and its timeline shows whole people per team.
- [ ] A scenario with one team size changed: "Plan both" finishes, and the compare view shows the finish deltas.
