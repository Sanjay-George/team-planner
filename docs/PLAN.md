# Team Planner: Timefold capacity planner for projects

> **Summary** — We do not model "start date per task" (the Timefold quickstart approach), because max-allocation sharing cannot be expressed that way. Timefold searches over a **priority order of tasks**; a deterministic day-by-day **simulator** turns any order into a schedule and score. Quarkus + Postgres backend and a Vue 3 frontend in `~/Work/team-planner`, all in Docker from one `compose.yaml` with a `dev` profile (bind mounts, live reload); a `prod` profile follows in M3. **No Directus**: the editing that matters to non-technical users is domain-shaped (task × group matrix, dependencies, scenario clones), and a generic CMS makes exactly that part worse. That effort goes into the Vue editor instead.

```mermaid
flowchart LR
    UI[Vue UI<br/>edit scenario] --> API[Quarkus REST]
    API --> DB[(Postgres)]
    API --> SOLVER[Timefold<br/>searches task order]
    SOLVER --> SIM[Simulator<br/>order to schedule]
    SIM --> SOLVER
    SOLVER --> API
```

---

## Status (updated 2026-10-02)

| Milestone | State | Notes |
|---|---|---|
| **M1: functional, ugly** | **Done** | Verified end to end in the dev profile; 16 backend tests pass |
| **M2: UI/UX + simple planning** | **In progress** | Steps 1–2 done; feedback rounds 1–3 done (task deadlines, moving tasks, wording, timeline, larger text, team lanes, collapsible sidebar, compact header); step 5 done as **whole people by priority + parallel share** (fixed crews tried first, replaced the same day); steps 3–4 next. Local only |
| M2.1: review fixes | After M2 | From the 2026-10-02 review: 6 to fix, 2 handled in M2, 3 moved to M2.2, 5 accepted as is |
| **M2.2: what-if rework** | **Done** (ahead of M2.1, at the user's request) | A what-if is a separate copy of the inputs, planned on its own and compared side by side; the "+1 person per team" batch is gone; 20 backend tests pass |
| M3: prod + sharing | Later | Prod image, quick start, shared server behind SSO, dated capacity changes |

**Committed** on `main`: the M1 series (Docker env → backend skeleton → scheduling core → REST API → Vue UI → README/draft Dockerfile), then task deadlines → UI rebuild (PrimeVue, spreadsheet inputs, plan timeline) → what-if → this plan. No remote yet; the user pushes.

**Resume in a new session**
- Start: `docker compose --profile dev up`, then open http://localhost:55173 (API on :58080).
- Tests: `docker compose run --rm --no-deps -T backend-dev mvn -B -DbuildDir=target-test test`.
- Read this file, then `README.md`. Code entry points:
  - `backend/.../solver/ScheduleSimulator.java` (allocation logic)
  - `backend/.../solver/PlanScoreCalculator.java` (score)
  - `backend/.../service/SolveService.java` (runs, what-if)
  - `frontend/src/components/grid/DataGrid.vue` (spreadsheet grid), `frontend/src/components/InputsTab.vue` (inputs)
  - `frontend/src/store.ts` (autosave, undo), `frontend/src/lib/validate.ts` (client-side validation)
  - `frontend/src/components/plan/PlanTimeline.vue` (timeline), `plan/insights.ts` (why a task waits, team stacks)
  - `frontend/src/components/WhatIfTab.vue`, `whatif/PlanCompare.vue` (what-if), `lib/diff.ts` (input differences), `lib/plans.ts` (latest plan + polling)

**Learned during M1** (worth knowing before changing things)
- **Timefold is 2.7, not 1.x** — scores live in `ai.timefold.solver.core.api.score` (`BendableScore` is long-based); `SolverManager<Solution>` has one type parameter and uses `solveBuilder()`; there is no `REPRODUCIBLE` mode (`NO_ASSERT` with a fixed `randomSeed` is reproducible).
- **Simulator is event-based already** — allocation is constant between events, so it jumps instead of stepping per day. Sample: ~97,000 move evaluations/s (target was 2,000/s).
- **Test DB routing** — the plain `QUARKUS_DATASOURCE_JDBC_URL` env var outranks `%test.` properties; compose sets `_TEST_QUARKUS_DATASOURCE_JDBC_URL` for tests. `clean-at-start` is deliberately off so a misrouted URL cannot wipe data.
- **DB init must be `.sql`** — a bind-mounted `.sh` init script fails with "bad interpreter: Permission denied" on this Mac.
- **Network is slow** (30–400 kB/s for Maven, npm and image pulls) — first starts take 10+ minutes; later starts use the `m2` and `ui-node-modules` volumes.
- **`dependency:go-offline` fails** on Quarkus artifacts — removed from the draft `Dockerfile`.

**Learned during M2**
- **PrimeVue 5 is no longer MIT** — since 5.0 (July 2026) it needs a licence key; the free Community licence only covers organisations under 10 employees and $1M revenue. We pin **PrimeVue 4.5.5** (MIT, April 2026), `@primeuix/themes` 1.2.5 and `primeicons` 7.0.0 with `--save-exact`; `primeicons` 8 has the same licence change. Don't upgrade without a licence decision.
- **Popovers close on scroll** — PrimeVue overlays hide when an ancestor scrolls, so focus inside them with `preventScroll: true`.
- **Browser-pane screenshots can lag** behind the DOM under viewport emulation, and fail while the pane is hidden; check state with `read_page` or JavaScript.
- **Vite reloads the page the first time it bundles a newly imported dependency** (here the PrimeVue menus), which resets UI state such as the active cell. Not an app bug.
- **Vite's dependency cache outlives uninstalled packages** — after vis-timeline was removed, new imports failed with `504 (Outdated Optimize Dep)` because the cache still listed it. Fix: `docker compose exec frontend-dev rm -rf node_modules/.vite`, then `docker compose restart frontend-dev`.
- **A hidden browser pane throttles animation frames and scroll events** — timeline animations are time-based so they still land correctly, but intermediate reads look stuck; test with longer waits.

**Known issues to pick up in M2**
- [ ] First API request after a Postgres restart fails (stale pooled connection); add connection validation in the datasource config.
- [ ] The UI bundle — the Plan and What-if tabs are lazy-loaded since M2 step 1, so echarts (Plan chunk 594 kB, 201 kB gzipped) loads only there. The first page load is 736 kB (175 kB gzipped), mostly PrimeVue and its theme; acceptable for an internal tool.
- [ ] The dev `frontend-dev` container still uses the old anonymous `node_modules` volume until it is recreated (`docker compose --profile dev up -d --force-recreate frontend-dev`).
- [ ] The load chart legend overlaps the x-axis labels.

---

## Objectives

- **Earliest reasonable timelines** — per project finish dates from group capacities, per-task effort and max allocation, and dependencies.
- **Project priority** — P1 projects are planned first, everything else is planned around them.
- **What-if modeling** — clone a scenario and change anything; one-click "+1 FTE per group" analysis showing which hire moves which project.
- **Usable by non-technical people** — POs and managers maintain projects and tasks without help; spreadsheet-like editing, paste from Excel, no jargon (M2).
- **Fast feedback** — a solve finishes in ~10 s for tens of projects and a few hundred tasks.
- **Two-minute quick start** — `docker compose --profile prod up` to a working app on a clean machine (M3).

---

## Current state

```mermaid
flowchart LR
    BACKLOG[Project list<br/>and estimates] -.manual.-> SHEET[Spreadsheet<br/>or gut feel] -.manual.-> DATES[Promised dates]
```

- **Before M1: nothing existed** — greenfield, sibling of `psb2`. No code reused from `psb2`.
- **Environment** — Docker present (and Java 21, Maven 3.9, Node 24 on the host, though none are needed beyond Docker). `platform-postgres` already holds `127.0.0.1:5432`, and `open-webui` holds `3000`.

---

## Target architecture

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
    SRC[./frontend<br/>./backend] -.bind mount.-> FE
    SRC -.bind mount.-> BE
    FE -->|/api proxy| BE --> DB
    APP --> DB
```

- **Solver works on an immutable snapshot** — the scenario is mapped from JPA entities to plain solver POJOs at solve start. Edits during a solve cannot corrupt it; the snapshot is stored on the run for reproducibility.
- **Prod is one container** — Quarkus serves the built Vue bundle from `META-INF/resources` plus `/api` on a single port. No nginx, no CORS.
- **Dev is two containers with bind mounts** — Vite HMR for the UI; Quarkus dev mode recompiles on the next request after a source change. Neither needs a host toolchain.

---

## Docker setup

**One `compose.yaml`, profiles select the mode**

| Service | Profile | Image / build | Host port | Notes |
|---|---|---|---|---|
| `db` | always | `postgres:17-alpine` | `127.0.0.1:55432` | Named volume `pgdata`; `docker/db-init/01-test-db.sql` creates `teamplanner_test` (Postgres creates `teamplanner`) |
| `backend-dev` | `dev` | `maven:3.9-eclipse-temurin-21` | `58080`, debug `55005` | Bind `./backend:/app`; named volume `m2` for `~/.m2`; `mvn quarkus:dev -Dquarkus.http.host=0.0.0.0` |
| `frontend-dev` | `dev` | `node:24-alpine` | `55173` | Bind `./frontend:/app`; named volume `ui-node-modules` on `/app/node_modules` (no macOS/Linux binary clash, survives recreation); `npm install && npm run dev -- --host` |
| `app` | `prod` | `Dockerfile` (multi-stage) | `58090` | M3. Drafted, not yet built successfully; `restart: unless-stopped`; healthcheck on `/q/health/ready` |

- **Ports are non-default and overridable** — every host port is read from `.env` (`DB_PORT=55432`, `API_PORT=58080`, `UI_PORT=55173`, `APP_PORT=58090`), with `.env.example` committed. Inside the network, services use default ports (`db:5432`).
- **Usage**
  - Prod (M3): `docker compose --profile prod up -d --build`, then open `http://localhost:58090`.
  - Dev: `docker compose --profile dev up`, then open `http://localhost:55173`.
- **Startup order** — `db` has a `pg_isready` healthcheck; app services use `depends_on: condition: service_healthy`.
- **Multi-stage `Dockerfile`**
  1. `node:24-alpine`: `npm ci && npm run build`.
  2. `maven:3.9-eclipse-temurin-21`: copy `frontend/dist` into `src/main/resources/META-INF/resources`, then `mvn package -DskipTests`.
  3. `eclipse-temurin:21-jre-alpine`: run `quarkus-app/quarkus-run.jar`.
- **Build caching** — `package-lock.json` is copied first; BuildKit `--mount=type=cache` for `~/.m2` and `~/.npm`. Only the first build downloads dependencies.
- **Two-minute target (M3)** — measured on this network, base-image pulls and Maven downloads run at 30–400 kB/s, so a cold build takes 10+ minutes. Publishing the image to GHCR (quick start becomes a pull) is the likely route.
- **File watching on macOS** — Docker Desktop's virtiofs propagates change events, so HMR normally works. `VITE_USE_POLLING=true` in `.env` is the fallback, wired to `server.watch.usePolling`. Quarkus checks timestamps on request, so it is unaffected.
- **Dev Services disabled** — no Docker-in-Docker. Tests use the `teamplanner_test` database on `db`: `docker compose run --rm --no-deps -T backend-dev mvn -B -DbuildDir=target-test test` (separate build dir so it doesn't clash with the running dev server).
- **SPA routing** — Vue Router in hash mode (`/#/scenarios/…`), so Quarkus needs no fallback route (KISS; acceptable URLs for an internal tool).

---

## Content management: Directus or not

| Criterion | Directus over the same Postgres | Purpose-built Vue editor |
|---|---|---|
| Effort | Low for basic CRUD | Medium; already planned in M2 |
| Task × group demand matrix | Separate junction collection; one row per (task, group), edited via drawers | One row per task, one column pair per group, like a spreadsheet |
| Cross-project dependency picker | Generic M2M relation picker | Searchable, grouped by project, cycle check before save |
| Scenario clone / what-if | Needs a Flow or extension for deep copy | Native |
| Validation (DAG, ranges) | Hooks in a second codebase | One place: backend |
| Users | Two apps (enter in Directus, plan in Vue) | One app |
| Schema ownership | Directus adds `directus_*` tables and wants to own metadata; coexisting with Flyway takes care | Flyway only |
| Auth / roles | Included | Not needed now (see open questions) |
| License | BSL 1.1; free under $5M revenue/funding, needs checking for master-ing | n/a |
| Footprint | +1 container, ~300–500 MB RAM | none |

**Decision:** no Directus. Its strength is generic CRUD and auth; what non-technical users struggle with here is the matrix, the dependencies and the what-if flow, which Directus makes worse. Revisit if we later need many-user roles or audit, which is where Directus earns its place.

What non-technical users get instead (M2):
- **Spreadsheet-like editing** — task grid with inline editing, tab/enter navigation and fill-down.
- **Paste from Excel** — paste rows into the task grid; columns are mapped by header, with a preview before applying.
- **Friendly language** — "person-days", "max people" and "parallel %" with helper text, not FTE and allocation jargon.
- **Safe editing** — validation messages next to the cell, autosave with a visible "saved" state, undo of the last change, and optimistic locking so two people don't silently overwrite each other.

---

## Solving model

```mermaid
flowchart LR
    ORDER[Task order<br/>list variable] --> SIM{{people to ready tasks<br/>by priority, whole people}}
    SIM --> SCHED[Task start/end<br/>people per team over time]
    SCHED --> SCORE[BendableLongScore]
    SCORE --> LS[Late Acceptance<br/>list moves] --> ORDER
```

**Timefold domain** (`solver/` package)
- **`PlanSolution`** — `@PlanningSolution`; facts: groups, projects, tasks, calendar; `@ValueRangeProvider` over tasks; `@PlanningScore(bendableHardLevelsSize = 1, bendableSoftLevelsSize = 6)`.
- **`TaskSequence`** — single `@PlanningEntity` with `@PlanningListVariable List<PlanTask> order`.
- **`PlanScoreCalculator`** — an `EasyScoreCalculator` that runs the simulator.
  - **Why Easy is enough** — one simulation of 200 tasks × 500 days × 5 groups is ~0.5M integer ops (~1 ms).
  - **How we check** — Timefold logs its score-calculation speed; the target is ≥ 2,000/s on the sample.
  - **Measured** — ~97,000 move evaluations/s on the sample with the M1 simulator; ~178,000/s with fixed crews (warm dev server, 2026-10-02); 113,000/s on the sample with whole people by priority (first run after a reload, other plans solving at the same time; those logged 164,000–276,000/s).
- **Initial solution built by us, not the construction heuristic** — topological order sorted by (priority, project, task index). Local search only, from a sensible start.
- **Determinism** — `solverConfig.xml` with fixed `randomSeed`, `NO_ASSERT` mode (Timefold 2.x has no `REPRODUCIBLE`; `NO_ASSERT` is reproducible), single-threaded per solve; termination `spentLimit 10s` + `unimprovedSpentLimit 3s`.

**Simulator** (`ScheduleSimulator`, pure Java, no Timefold dependency) — whole people by priority since M2 step 5
- **Whole people, moving by priority** — on each working day, every team's people go to the ready tasks in order, each task taking up to its **max people**. Nobody sits idle while a ready task could use them. When a task finishes, its people pick up the next one; when a task earlier in the order becomes ready, it takes people from later ones (as at the next stand-up or sprint planning). No fractions: teams and max people are whole.
- **Teams start independently** — each team starts its part of a task as soon as someone is free; the task ends when the last part ends.
- **Parallel share** (Amdahl's law) — `p` is the task's parallel share (the scenario default, 80%, unless the task sets its own). `c` people get `c / (p + c × (1 − p))` person-days of the task done per working day, so at a steady crew `days = ⌈person-days × (p + c × (1 − p)) / c⌉`. Person-days are what one person alone would need; at `p = 100%` two people take half the time, at 80% 20 person-days with 2 people take 12 days and use 24 person-days of team time.
- **Events** — allocation only changes when a task finishes or becomes ready, so the loop jumps from event to event. Remaining work is a `double` in person-days; under 1e-7 counts as done.
- **Dependencies** — a successor starts the next working day at the earliest; successors of unplanned work are unplanned.
- **Horizon cap** — 1,300 working days (~5 years); unfinished tasks get a hard penalty.
- **Output** — per task: start/end day and segments per team `[fromDay, toDay, people]` (back-to-back segments with the same people are joined); per team: daily load; per project: start/finish.
- **Replaced**
  - the M1 rule (each day, tasks take `min(max people, capacity left, work left)` in fractions), which produced plans no team can staff ("0.3 → 0.9 → 1.2 people");
  - fixed crews (M2 step 5, first try): a task waited for its whole crew, teams started together, and later tasks could only backfill. That left people idle while work was ready (user feedback: "we should plan that the teams are busy");
  - the planned "lockstep" pacing, which would still have shared capacity in fractions.

**Score levels** (most significant first)

| Level | Meaning |
|---|---|
| hard[0] | −(Σ project and task deadline lateness in working days + 10,000 × unfinished tasks) |
| soft[0..4] | −Σ finish day of projects in priority tier P1..P5 |
| soft[5] | −Σ task end days (tiebreak: compact schedule, frees capacity early) |

---

## Design decisions

| Question | Options | Decision |
|---|---|---|
| Planning variable | Start date per task · task order + simulator | **Task order + simulator** — the only way to express max allocation on shared capacity |
| Score calculator | Constraint Streams · Easy | **Easy** — the score is a global simulation, not a sum of local matches; fast enough at this size |
| Priority semantics | Weighted · lexicographic tiers | **Lexicographic tiers, P1–P5** — "plan around X" exactly; bendable levels are fixed at compile time, hence the cap of 5 |
| Content management | Directus · purpose-built editor | **Purpose-built Vue editor** — see the comparison above |
| Persistence | JSON files · JSONB document · relational | **Relational for inputs, JSONB for run results** — FK integrity for dependencies and SQL for cross-run queries; results are always read whole |
| Concurrent editors | Last write wins · optimistic locking | **Optimistic locking** — `scenario.version`, PUT sends it, 409 on mismatch; non-technical users must not lose edits silently |
| Migrations | Hibernate auto-DDL · Flyway | **Flyway** — explicit, reviewable schema |
| ORM | Panache · jOOQ · JDBC | **Hibernate ORM with Panache** — least code in Quarkus |
| Compose layout | Base + override files · one file with profiles | **One `compose.yaml` with `dev` / `prod` profiles** — as requested; `db` shared by both |
| Prod serving | nginx + API container · Quarkus serves the SPA | **Quarkus serves the SPA** — one container, one port, no CORS |
| Test database | Testcontainers Dev Services · `teamplanner_test` on compose `db` | **Compose `db`** — no Docker socket inside containers |
| Editing granularity | Per-row endpoints · whole-document PUT | **Whole-document PUT with client-generated UUIDs** — the server deletes and re-inserts the children with the client's ids, so ids stay stable. Kept for autosave (review #8): one debounced PUT 800 ms after the last change, and no table references `task` or `project` yet |
| Clone lineage | Match by name · lineage key | **`key` column copied on clone** — compare and warm start match entities across scenarios |
| What-if (M2.2) | Run-level overrides · overlay (original + changes) · separate copy | **Separate copy, one per scenario** (user, 2026-10-02) — anything can change, including removing teams, and nothing happens behind the user's back. The cost is drift when the original is edited later; it is made visible instead: changed cells are highlighted in the what-if grid, the compare view lists every input difference, and "Start over" re-copies. Run-level overrides (M1) could only change capacity |
| Live progress | Poll · SSE | **Poll 1 s in M1**, SSE in M2 |
| Gantt | vis-timeline · frappe-gantt · custom SVG | **Custom timeline since M2** (`PlanTimeline.vue`) — vis-timeline could not show people per team inside a task, a team view, or arrows on demand; it also cost 0.5 MB |
| Text size (M2) | 14 px · 16 px root | **16 px since feedback round 2** — 14 px read as too small; grid row heights and column widths grew with it |
| UI kit (M2) | PrimeVue · Naive UI · Vuetify | **PrimeVue 4.5.5, pinned** — v5 needs a commercial licence (see Learned during M2). We use only basic parts (buttons, date picker, listbox, popover, toast, dialog, menu), which keeps a later switch cheap |
| Inputs grid (M2) | PrimeVue DataTable cell edit · custom grid | **Custom `DataGrid`** — DataTable cell edit has Tab but no arrow navigation, range selection, fill-down or multi-cell paste, which is what makes it feel like a spreadsheet |
| Saving (M2) | Explicit Save · autosave | **Autosave** with undo/redo (100 steps) — non-technical users must not lose edits. It waits while client-side validation (a copy of `ScenarioValidator`'s rules) reports problems, and removal notices offer Undo instead of confirm dialogs |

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
    scenario |o--o{ scenario : "cloned from"
    scenario |o--o| scenario : "what-if of"

    scenario { uuid id PK; text name; date start_date; smallint parallel_pct; uuid parent_id FK; uuid what_if_of FK; int version; timestamptz updated_at }
    resource_group { uuid id PK; uuid key; text name; numeric capacity_fte }
    project { uuid id PK; uuid key; text name; smallint priority; date deadline; date earliest_start; text color }
    task { uuid id PK; uuid key; text name; date deadline; smallint parallel_pct; int sort_index }
    task_demand { uuid task_id PK; uuid group_id PK; numeric effort_md; numeric people_fte }
    task_dependency { uuid task_id PK; uuid depends_on_id PK }
    solve_run { uuid id PK; text status; jsonb input_snapshot; jsonb task_order; text score; jsonb result; timestamptz started_at }
```

- **Effort means remaining effort** — the scenario `start_date` is "today"; re-plan by updating remaining man-days. No progress tracking (YAGNI for M1).
- **Validation on save**
  - Dependencies form a DAG (Kahn's algorithm; 400 with the cycle path) and stay within one scenario.
  - Every demand has `max_alloc_fte > 0` and `≤ group capacity`, and `effort_md ≥ 0`.
  - Priority is in 1..5.
- **Stale runs** — a run is flagged stale in the API when `scenario.updated_at > run.started_at`.
- **What-ifs** — `what_if_of` is unique (one what-if per scenario) and `ON DELETE CASCADE`; what-ifs are left out of the scenario list. `V3__what_if.sql` also deleted the old "+1" batch runs and dropped `solve_run.overrides`, `batch_id` and `label`.
- **Startup recovery** — runs left in `SOLVING` after a restart are marked `FAILED`.

---

## REST API (`/api`)

| Method | Path | Purpose |
|---|---|---|
| GET / POST | `/scenarios` | List / create (empty) |
| POST | `/scenarios/sample` | Create the sample scenario |
| GET / PUT / DELETE | `/scenarios/{id}` | Full document: groups, projects, tasks, demands, dependencies; PUT carries `version` |
| POST | `/scenarios/{id}/clone` | Deep copy, keeps `key`, sets `parent_id` |
| POST | `/scenarios/{id}/solve` | Body: optional `warmStartRunId` (a run of this scenario or of its original) → run id |
| GET | `/scenarios/{id}/runs` | Run history, newest first |
| GET / POST | `/scenarios/{id}/what-if` | The scenario's what-if (404 when none) / create it as a fresh copy, replacing the old one ("Start over"). It is saved, planned and deleted through the normal scenario endpoints |
| GET / DELETE | `/runs/{id}` | Status, best score so far, result / stop solving |

- **Warm start** — the `task_order` is mapped by `key`; tasks missing from it are inserted by the priority-topological rule. "Plan both" warm-starts the what-if from the original's latest plan.
- **Comparison is client-side** — the UI has both results; tasks, projects and teams are matched by `key`.

---

## Repository layout

```
~/Work/team-planner/
├── compose.yaml                db, backend-dev, frontend-dev (dev), app (prod)
├── Dockerfile                  multi-stage prod image
├── .env.example                ports, DB credentials, VITE_USE_POLLING
├── docker/db-init/             01-test-db.sql creates teamplanner_test
├── docs/PLAN.md                this plan
├── README.md                   quick start, dev loop, tests
├── backend/                    Quarkus, Maven, package ing.master.teamplanner
│   ├── pom.xml                 Quarkus 3.39.4 + Timefold 2.7.0
│   └── src/main/java/ing/master/teamplanner/
│       ├── domain/             JPA entities
│       ├── api/                REST resources + DTO records
│       ├── service/            ScenarioService, ScenarioValidator, SolveService, ProblemBuilder, ResultBuilder, SampleData
│       └── solver/             PlanSolution, TaskSequence, PlanTask, SimModel, WorkCalendar, ScheduleSimulator, PlanScoreCalculator
│   └── src/main/resources/     application.properties, solverConfig.xml, db/migration/V1–V3
└── frontend/                   Vite + Vue 3 + TS + Pinia + Vue Router (hash mode)
    └── src/{api.ts, store.ts, router.ts, views/, components/}
```

- **Key extensions** — `quarkus-rest-jackson`, `quarkus-hibernate-orm-panache`, `quarkus-jdbc-postgresql`, `quarkus-flyway`, `quarkus-smallrye-health`, `flyway-database-postgresql`, `timefold-solver-quarkus`, `quarkus-junit` (renamed from `quarkus-junit5`), `rest-assured`.
- **Config via env** — `QUARKUS_DATASOURCE_JDBC_URL`, user and password come from compose. `application.properties` holds no host-specific values.
- **Git** — repo on `main`; the user commits and pushes (no co-author lines).

---

## Roadmap

```mermaid
flowchart TD
    S0[Step 0<br/>Docker scaffold] --> S1[Step 1<br/>schema + scenario API]
    S1 --> S2[Step 2<br/>simulator + tests]
    S2 --> S3[Step 3<br/>Timefold + runs API]
    S3 --> S4[Step 4<br/>what-if: clone, overrides, marginal]
    S4 --> S5[Step 5<br/>Vue UI, plain]
    S5 --> G1{{M1 gate<br/>sample end to end<br/>in dev profile}}
    G1 --> M2[Milestone 2<br/>UI/UX + simple planning]
    M2 --> G2{{M2 gate<br/>plan real data<br/>without what-if}}
    G2 --> M21[Milestone 2.1<br/>review fixes]
    M21 --> M22[Milestone 2.2<br/>what-if rework]
    SPEC[What-if spec<br/>from the user] -.-> M22
    M22 --> M3[Milestone 3<br/>prod, SSO, hiring dates]
```

### Milestone 1: functional, ugly — Done

**Step 0: Docker scaffold — Done**
- Project files were written by hand (no generators); the npm lockfile was produced on the host. Running needs only Docker.
- Write `compose.yaml`, `.env.example` and the db init script; set up the Vite proxy to `http://backend-dev:8080`.
- Add a `.claude/launch.json` entry attaching to `http://localhost:55173`.
- Check: `docker compose --profile dev up` shows the Vite page and Quarkus answers `/q/health`.

**Step 1: schema + scenario API — Done**
- `V1__init.sql` and entities.
- `ScenarioService`: upsert-by-id document save with optimistic `version`, validation (DAG, ranges), and clone with lineage `key`.
- `SampleData`: 3 groups (dev 2, PO 3, QA 1), 4 projects across P1–P3, ~15 tasks with cross-project dependencies and one deadline.

**Step 2: simulator — Done**
- `WorkCalendar` (working-day index ↔ date, Mon–Fri), `ScheduleSimulator`, and unit tests (see Verification). This is the correctness core, so it gets the most tests.

**Step 3: Timefold + runs — Done**
- Solver domain, `PlanScoreCalculator`, `solverConfig.xml` and the initial-order builder.
- `SolveService` on `SolverManager`: the best-solution consumer keeps the in-memory status, and the final solution is persisted to `solve_run.result`.
- Runs endpoints and startup recovery.

**Step 4: what-if — Done**
- Capacity overrides applied to the snapshot, warm start by `key`, and the `/marginal` fan-out (`quarkus.timefold.solver-manager.parallel-solver-count=AUTO`).

**Step 5: Vue UI (plain HTML, no styling effort) — Done**
- **Scenario list** — create, create sample, clone, delete.
- **Editor tab**
  - Groups table.
  - Projects table (priority, deadline, earliest start).
  - Tasks table per project: one effort/max-alloc column pair per group and a dependency multi-select.
  - Explicit Save with a dirty flag; server validation errors and 409 conflicts shown.
- **Plan tab**
  - Solve / Stop with a live score.
  - Gantt (vis-timeline, rows = projects).
  - Per-group utilization (vue-echarts line chart).
  - Project finish table with deadline status.
- **What-if tab**
  - "+1 FTE per group" table ranked by overall finish gain, with per-project deltas.
  - Compare against another scenario's latest run: per-project finish A vs B, delta in working days.

**Step 6: moved to Milestone 3** (prod image + quick start), by decision on 2026-10-02.

### Milestone 2: UI/UX + simple planning (local only) — In progress

> Make planning usable by a PO without help, then try it on real data before touching anything else. The What-if tab was left alone here and rebuilt in M2.2.

```mermaid
flowchart TD
    S1[Step 1<br/>theme + app shell] --> S2[Step 2<br/>spreadsheet inputs<br/>+ autosave]
    S2 --> F1[Feedback round 1<br/>deadlines, moving,<br/>wording, timeline]
    F1 --> F2[Feedback round 2<br/>larger text,<br/>timeline UX]
    F2 --> S3[Step 3<br/>rest of the Plan tab]
    S3 --> S4[Step 4<br/>live solving + onboarding]
    S4 --> S5[Step 5<br/>whole people +<br/>parallel share]
    S5 --> G2{{M2 gate<br/>plan real data}}
```

**Step 1: theme + app shell — Done**
- **Theme** — Aura preset with an indigo primary (`frontend/src/theme.ts`); light, dark or match system, remembered per browser.
- **Shell** — scenario sidebar (new, copy for what-if, delete with confirmation, sample), a start page that explains the three steps and offers the sample, and a scenario header with an editable name, start date, save status and undo/redo.
- **Plan and What-if tabs** — lazy-loaded and given readable default styles; their markup is unchanged until step 3.

**Step 2: spreadsheet inputs + autosave — Done**
- **One grid component for teams, projects and tasks** (`DataGrid.vue`):
  - **Keys** — arrows, Tab, Enter/F2, typing to replace, Delete to clear, Shift+arrows or drag to select, Ctrl/⌘+D fill down, Ctrl/⌘+Delete remove rows.
  - **Clipboard** — copy and paste as Excel-compatible TSV; accepts `0,5` and `31.12.2026`.
  - **Rows** — tasks grouped in collapsible project sections, and an "Add …" row at the end of each table.
- **Paste from Excel, basic** — pasting rows onto an "Add a task" row creates one task per line and fills the columns to the right; values that don't fit are skipped with a notice.
- **"Waits for" picker** — searchable and grouped by project; tasks that already wait for this one are disabled, so loops can't be created.
- **Inline validation** — the same rules as `ScenarioValidator`, marked on the cell, plus a problems list that jumps to the cell.
- **Autosave** — 800 ms after the last change, paused while there are problems. Undo/redo covers 100 steps, and removal notices offer Undo.
- **Plain language** — "people", "person-days", "max people", "waits for", with help tooltips on the headers.
- **Review item #2 does not recur** — editing commits on Enter, not per keystroke, and a cleared max people value is remembered for the session.
- **Not done yet** — paste with a column-mapping preview; the basic paste covers the common case, so add it only if the gate shows a need.

**Feedback round 1 (user, 2026-10-02) — Done**
- **Task deadlines** — optional `task.deadline` (`V2__task_deadline.sql`). Lateness counts in `hard[0]` like project deadlines, so the solver meets them before priority; shown in the task grid, as markers on the timeline, and in a Deadlines list on the Plan tab.
- **Moving tasks** — drag a row by its grip (onto a row, or onto a project heading); ⋯ row menu or right-click with "Move to project", Move up/down and Remove; Alt+↑/↓. Teams and projects can be reordered the same way. A move to another project shows an Undo notice.
- **"Max share" became "max people"** — headers "Person-days" and "Max people", help text with examples, and each max-people cell's tooltip states the shortest duration it implies ("20 person-days with at most 2 people: at least 10 working days").
- **New timeline** (`PlanTimeline.vue`, replaces vis-timeline):
  - **By project** — one row per task, with one lane per team showing how many people work on it at a time ("1 person", "¼ person", "2 people"), merged across simulator events and weekends.
  - **By team** — each team's load in people against its size (solid = fully busy, the bottleneck), then the tasks using that team. Hovering a date lists who works on what and how many are free.
  - **Navigation** — drag to scroll, Ctrl/⌘+wheel or pinch to zoom around the pointer, zoom buttons and Fit (refits on resize until you zoom), sticky labels and time axis, weekend shading, plan-start line.
  - **Tooltips** — plain sentences: dates and working days, people per team over time, person-days, waits for, deadline status.
  - **Dependencies** — hover or click a task to draw arrows to and from it and dim the rest.
- **Plan tab** — restyled: summary (done by, deadlines met), projects table, deadlines list, team load chart with theme colours and its legend no longer overlapping (Known issues).

**Feedback round 2 (user, 2026-10-02) — Done** — "make everything more visible" and "make the timeline UX better".
- **Larger text** — root font 14 → 16 px (PrimeVue scales with it); grid rows 32 → 38 px and columns about 15% wider; the Teams/Projects panels stack below 1240 px instead of widening the page.
- **Why a task starts when it does** (`plan/insights.ts`, mirrors the simulator):
  - **Waiting bar** — hatched, from when the task could start (plan start, the project's "not before" date, or its last dependency done) to when it starts.
  - **Pauses** — hatched gaps inside a team's lane when the team is taken by other work mid-task.
  - **Tooltips name the cause** — the fully booked team and the tasks it was busy with. This is exact: the simulator starts a task the first day any of its teams has room, so a waiting task's teams were all full.
- **Team load always in view** — a strip per team pinned to the bottom of the project view. A crosshair follows the pointer: the date and ISO week show in the axis, and each team shows "3 of 4 busy".
- **By team, richer** — load stacked by task in project colours, a grid line per person, "% busy until all is done"; hovering a task highlights its blocks.
- **Navigation:**
  - **Overview strip** — the whole plan with a window; drag the window to move, drag its edges to zoom, click to jump.
  - **Zoom** — presets Month / Quarter / Half year / All, animated; scrolling over the dates zooms without a modifier; Ctrl/⌘+wheel, trackpad pinch (Safari gesture events too).
  - **Panning** — drag with momentum.
  - **Keys** — ← → move, + − zoom, 0 all, F full screen, / search, Esc clears.
- **Finding things** — search filters the rows, Enter selects and scrolls to the first match; clicking a task highlights its whole chain before and after (not just direct dependencies); double-click zooms to a task or project.
- **Smaller touches:**
  - full screen;
  - resizable label column, remembered, that gives way on narrow screens;
  - collapse/expand all;
  - project deadlines drawn as a line through the project's rows, with the overrun hatched red;
  - Today line;
  - a legend.
- **Plan tab** — the timeline moved above the tables.
- **Cost at 150 tasks** (dev build, measured in the browser) — crosshair update ~6 ms, tooltip ~5 ms, zoom frame ~9 ms of rendering; no virtualization needed yet.

**Feedback round 3 (user, 2026-10-02) — Done** — "the team is not really clear", "make the sidenav collapsible", "a lot of vertical space wasted".
- **Team lanes** — see Step 5 (UI): a lane per team in every task row; the label column uses a smaller font (task names 14 px).
- **Collapsible sidebar** — collapses to a 64 px rail (logo, expand, new scenario, scenario initials with the name as tooltip, sample, colour mode); remembered per browser (`team-planner.sidebar-collapsed`).
- **Less chrome** — title and tabs share one row; "Plan starts" and "Parallel by default" only on the Inputs tab; "Plan again", "Everything done by" and "Deadlines" in one row instead of a button row plus stat cards; tighter page padding. The first task row on the Plan tab moved up from about 455 px to 315 px.

**Step 3: rest of the Plan tab — Next**
- **Run history** — sparkline of the overall finish date across runs.
- **Utilization heatmap** — probably not needed: the "By team" view already shows the bottleneck. Decide at the gate.

**Step 4: live solving + onboarding**
- **Live solving** — SSE stream of improving solutions; the timeline updates in place.
- **Onboarding** — empty and loading states throughout.
- **Known issues** — stale pooled connection after a Postgres restart (see Status).

**Step 5: whole people and a parallel share — Done** (user feedback, 2026-10-02: "how can we realistically go from 0.3 to 0.9 to 1.2 people?")
- **First try: fixed crews** (`1cb3432`) — a set crew per team for the whole task, in steps of ½; the task waited for its whole crew and later tasks could only backfill. Rejected the same day: people sat idle while work was ready.
- **Decisions (user)** — teams work in sprints, so people move between tasks (option A: re-assigned by priority, a higher-priority task may take people from a running one); whole people only, no ½; a parallel share per task with a scenario default.
- **Model** — see Solving model. `V4__crews.sql` renamed `max_alloc_fte` to `people_fte` and added `scenario.parallel_pct` (default 80) and `task.parallel_pct` (empty = default). `V5__whole_people.sql` rounds team sizes and max people up to whole people.
- **Existing data**
  - V4 rounded to the nearest ½: on the dev database 11 crews of 1.2 became 1 ("What if", "master.ing current", "master.ing scaled up") and the samples' 0.25 became ½.
  - V5 rounds up: 7 crews of 1½ became 2 (3 in "What if", 2 in "master.ing current", 2 in "master.ing scaled up"), and the samples' ½ became 1. No team size had a ½.
- **UI**
  - Tasks columns: Task, then per team **Person-days** and **Max people** (whole, validated), then **Parallel %** (empty cells show the default, greyed), **Deadline**, **Waits for**.
  - "Parallel by default" next to the start date (and in the what-if).
  - Max-people tooltip: "30 person-days with 2 people at 90% parallel: Dev's part takes at least 17 working days and uses 34 person-days of the team's time. Longer when fewer people are free."
  - Timeline as before step 5: people per team over time, hatched waits and pauses ("the team was fully booked"), plus the team time used at the parallel share.
  - Timeline "By project" (user feedback: "the team is not really clear"): every task row has a lane for every team, in the same order, with the team names lined up beside the lanes (dimmed when the team has no part) and a faint band across the row per team. Waits and pauses sit in the team's own lane ("waits 14 d", "paused 9 d"), each with its own tooltip. A team's first bar names the team when it fits ("Backend · 1 person").
- **Replaces lockstep pacing**, which still shared capacity in fractions.
- **Rolling back** — `git revert` both commits, then undo V4 by hand (V5 only changes values), because Flyway won't run once it is applied:
  `ALTER TABLE task_demand RENAME COLUMN people_fte TO max_alloc_fte; ALTER TABLE scenario DROP COLUMN parallel_pct; ALTER TABLE task DROP COLUMN parallel_pct; DELETE FROM flyway_schema_history WHERE version IN ('4', '5');` (the rounded values stay rounded).

**Review findings handled here** (from the 2026-10-02 review; numbering shared with M2.1 and M2.2)

| # | Issue | Where | Handling |
|---|---|---|---|
| 8 | **Save rewrites every row.** Ids stay stable, so nothing breaks today. But with autosave, every edit rewrites the whole scenario, and any future table referencing `task` or `project` would be wiped by `ON DELETE CASCADE`. | `ScenarioService.java:119-120` | **Decided in step 2: keep the rewrite.** Autosave sends one debounced PUT; revisit when a table first references `task` or `project` |
| 9 | **A page refresh loses unsaved edits.** Only in-app route changes ask first; there is no `beforeunload` guard. | `ScenarioPage.vue:14` | **Done in step 2** — autosave, plus a `beforeunload` guard while a save is pending |

- **Gate** — plan a real portfolio with the new UI (no what-if). Anything found there joins M2.1.

### Milestone 2.1: review fixes — After M2

> Findings from the code review of 2026-10-02 (two passes), deliberately left until after M2 so the UI work starts first. The M1 core is sound: the simulator's event jumps are correct and the 16 tests pass. Not every item gets fixed: each has a decision, and accepted items are recorded so they aren't rediscovered. Items 8–9 are handled in M2; items 1, 10 and 11 move to M2.2.

**Fix in M2.1**

| # | Issue | Where | Fix |
|---|---|---|---|
| 2 | **Clearing an effort cell resets the max share.** An empty value deletes the whole demand; typing again recreates it with `min(1, capacity)`. Retyping "20" as "25" silently turns a 0.3 PO share into 1.0. | `EditorTab.vue:53-62` | Keep the demand (and its max) while the cell is being edited; drop it only on blur when the cell is empty. M2's grid replaces `EditorTab.vue`, so this likely becomes a check on the new grid |
| 3 | **API and dev UI open to the local network.** `docker compose ps` shows `0.0.0.0:58080` and `0.0.0.0:55173`; there's no auth, so anyone on the same Wi-Fi can read or delete scenarios. | `compose.yaml:45`, `compose.yaml:65` | Bind to `127.0.0.1` like `db` and the debugger, overridable from `.env` |
| 4 | **Stopping a queued run leaves it stuck as `SOLVING`.** Confirmed in Timefold 2.7.0 bytecode: `terminateEarly` on a `SOLVING_SCHEDULED` job cancels the future without calling the final-solution handler. The run stays `SOLVING` until a restart, and its `live` entry leaks. Since M2.2 only reachable when more runs are started than there are solver slots ("Plan both" starts two at once). | `SolveService.java` `stop()` | In `stop()`, if the job was still scheduled, finish the run with its initial order |
| 5 | **`list()` loads every run's `input_snapshot` and `result` to read one date.** The "latest plan hidden after 50 runs" half is gone with the "+1" batches (M2.2): every run is now a plan of its own scenario, and the latest is the first. | `SolveService.java` `list()`, `lib/plans.ts` | Select summary columns only; add `limit=1` for the latest plan |
| 6 | **README overclaims and is stale.** "differences come from capacity, not solver luck" is false (see 1). "A P1 project is never delayed" contradicts deadlines outranking priority (test `deadlineOutranksPriority`). Prod is labelled Milestone 2; it is M3. | `README.md:20`, `README.md:55`, `README.md:57` | Reword now; the what-if wording follows M2.2 |
| 7 | **This plan drifts from the code.** Overrides are `{"capacityDelta": {"<groupId>": 1}}`, not `{"capacity": {"<groupKey>": "+1"}}`. Save deletes and re-inserts all children with the client's ids; it doesn't update rows by id. A `<constructionHeuristic/>` is configured although we build the start order ourselves (a no-op on a complete order). | REST API table, Design decisions, `solverConfig.xml:18` | Update the text here; remove the no-op heuristic |

**Accepted as is** — no fix planned

| # | Issue | Where | Reason |
|---|---|---|---|
| 12 | **A project of only zero-effort tasks done on day 0 shows no finish date.** Its end is recorded as `-1`, which the score and result treat as "no tasks". | `ScheduleSimulator.java:58`, `ResultBuilder.java:72` | Rare and harmless; a milestone-only project at plan start carries no information |
| 13 | **A `null` in `dependsOn` gives 500 instead of 400.** | `ScenarioValidator.java:98` | The UI can't send it; only hand-written API calls can |
| 14 | **Small stale-flag race.** A save between reading the scenario and setting `run.startedAt` produces a run not flagged stale. | `SolveService.java:67-85` | The window is milliseconds; a re-plan fixes it |
| 15 | **Solve on a deleted scenario logs an error.** Deleting a scenario mid-solve cascades its runs; the solver runs out its time and `finish()` logs a failure on the missing row. | `SolveService.java:170-200` | Log noise only; no user-visible effect |

### Milestone 2.2: what-if rework — Done

> A what-if is a separate copy of the scenario's inputs that can be changed freely, planned on its own, and compared with the original's plan side by side, like comparing two query plans in Azure Data Studio. Nothing more: the "+1 person per team" batch and "compare with another scenario" are gone.

```mermaid
flowchart LR
    O[Original inputs<br/>Inputs tab] -- "Create / Start over<br/>(copy, same keys)" --> W[What-if inputs<br/>changed cells marked]
    O --> PA[Original plan]
    W --> PB[What-if plan<br/>warm-started from PA]
    PA --> C{{Compare<br/>matched by key}}
    PB --> C
```

**Spec (user, 2026-10-02)** — the same input view, where every parameter can change (projects, tasks, teams, including removing teams); a new plan for it; a side-by-side comparison of the two plans and nothing more; the user goes back and forth between the original's and the what-if's inputs and keeps comparing.

**What was built**
- **Model** — `scenario.what_if_of` (`V3__what_if.sql`): one what-if per scenario, hidden from the list, deleted with its original. `POST /scenarios/{id}/what-if` copies the original with new ids and the same keys; saving, planning and deleting use the normal scenario endpoints.
- **What-if tab, "What-if inputs"** — the same `InputsTab` on a second Pinia store (`useWhatIf`, provided via `scenarioStoreKey`), with its own autosave, undo/redo and start date. Cells that differ from the original are highlighted and show "Original: …" on hover (`DataGrid` `changed`).
- **What-if tab, "Compare plans"** (`whatif/PlanCompare.vue`):
  - **Two timelines** — top and bottom, or side by side, on one time scale (`range`), zoomed and scrolled together (`link`).
  - **Shared selection** — selecting a task or project in one plan selects it in the other and scrolls there.
  - **Highlight differences** — tasks and projects that finish earlier or later are outlined in both plans; the what-if shows "−5 d" / "+2 d", "new" or "can't be planned", and the original shows "not in what-if".
  - **Properties pane** — the whole plan by default (done by, deadlines missed, unplanned tasks, each project's finish, each team's size and busy share). For a selected task or project it shows that item: starts, done, takes, waits, person-days and people per team. Rows that differ get ≠ and their change in working days; "Only differences" filters.
  - **Input differences** — every change between the two inputs is listed (`lib/diff.ts`), so drift from later edits to the original is never hidden.
- **Plan both** — saves both, then solves both at once; the what-if starts from the original's latest task order.

**Review findings, resolved**

| # | Issue | Resolution |
|---|---|---|
| 1 | **"+1 person" deltas include solver noise**, and more capacity can give a later greedy schedule | **The "+1" batch is gone.** The what-if is warm-started from the original's latest order, so it is never worse than that order replayed on the what-if inputs. Noise between two runs remains (10 s time limit each). A later result is shown, in red, not hidden: the user decides |
| 10 | **Two polling loops overwrite each other** | **Fixed** — `lib/plans.ts` follows only the newest run per plan |
| 11 | **Compare doesn't warn about stale plans** | **Fixed** — each pane says "Inputs changed since — plan again" |

**Open questions from the old M2.2, answered**
- **Which question does it answer?** Any change, compared side by side (the spec).
- **How is the comparison fair?** One shared starting order: the what-if warm-starts from the original's plan.
- **What when an option finishes later?** Shown with a red delta.
- **Dated capacity changes** stay in M3; they would be one more input in the what-if, not a new design.

**Not done (YAGNI until asked)**
- **Copying one change back to the original**, or from the original into the what-if — "Start over" covers the common case.
- **More than one what-if per scenario**.
- **Comparing two arbitrary scenarios**.

### Milestone 3: prod and sharing — Later

- **Prod image + quick start** — finish the multi-stage `Dockerfile` (drafted; `dependency:go-offline` removed because it fails on Quarkus artifacts), `app` service, healthcheck; likely publish to GHCR.
- **Shared company server behind SSO** — login proxy in front of the app, no in-app users.
- **Team size changes over time** — dated changes per team (hire from X, leave from Y to Z); "+1 from date X" what-ifs.
- **Holidays, PDF export** — see Scope.

---

## Scope

| Item | Status | Reason |
|---|---|---|
| Directus / generic CMS | Out | Worse at the domain-shaped editing; second app and codebase; see comparison |
| Named people, skills | Out | Groups are pools by decision |
| Load per person | Out | Follows from pools: there is no person to assign. The "By team" timeline shows how many people of each team are busy, and on which tasks, instead |
| Paste from Excel | M2 | Moved up from Later: non-technical users are primary |
| Holidays, part-time calendars | Later (M3) | Mon–Fri is enough to validate the model |
| Capacity changes over time (hire from date X) | M3 | Decided 2026-10-02; constant capacity until then |
| Weighted priorities | Out | Tiers match "plan around X"; revisit only if asked |
| Progress tracking, actuals | Out | Effort is remaining effort; YAGNI |
| PDF / image export | Later (M3) | Screenshots suffice initially |
| Auth, roles | M3 | SSO via a login proxy on a shared server; no in-app users |
| Kubernetes, CI/CD | Out | One compose file is the deployment unit |
| Optimal-proof solving (CP-SAT) | Out | "Reasonable, not absolute best" by requirement |
| Buffers (focus factor, padding, date margins) | Out | Effort estimates already include buffer |

---

## Decisions on open questions (2026-10-02)

| Question | Decision | Lands in |
|---|---|---|
| Team pacing within a task | **Whole people by priority** (2026-10-02; superseded "lockstep" and then fixed crews, which left people idle) — people go to ready tasks in order, up to max people, and move when something changes | M2 step 5 (done) |
| Team size changing over time (hires, leave) | **Later** — constant team sizes; "+1" means from plan start | M3 |
| Prod hosting and access | **Shared company server behind SSO** (login proxy, no in-app users) | M3, together with the prod image |
| Git | **User commits**; first commits made on request, no co-author lines | n/a |
| Planning buffer | **None in the tool** — effort estimates already include buffer; a slightly pessimistic plan (the parallel share, whole people, whole days) is acceptable; a buffer goes in the team size | n/a |

- **Milestone scope after these decisions** — M2 = UI/UX + logic refinement, still local-only (dev profile). M3 = prod image, quick start, shared server with SSO, dated capacity changes.

---

## Verification

**Docker**
- [x] `docker compose --profile dev up` with no host Java/Node use: UI on `:55173`, API health on `:58080/q/health/ready`, db on `127.0.0.1:55432`.
- [x] No default ports used by this project: containers publish only 55432, 58080, 55005, 55173 (checked via `docker compose ps`).
- [x] Live reload, backend: edit a resource's response in `./backend`, re-request, and the change appears without a container restart.
- [x] Live reload, frontend: edit a `.vue` file and the browser updates via HMR.
- [ ] (M3) Cold `docker compose --profile prod up -d --build` finishes in ≤ 2 min, and `http://localhost:58090` serves the UI. Do not use `docker builder prune -af` for this: it wipes the build cache of every project on the machine.
- [x] Restart `db`; scenario data survives (named volume). The first request after the restart fails; see Known issues.

**Simulator unit tests** (`ScheduleSimulatorTest`, 8 tests)
- [x] Single task dev 20 md @1.0 + PO 5 md @0.5 → ends on working day 20 (index 19).
- [x] Two parallel tasks, each PO max 1.0, PO capacity 1.5 → the first in order gets 1.0, the second 0.5; the second speeds up once the first finishes.
- [x] Dependency A→B: B starts the working day after A's last day; a Friday finish means a Monday start.
- [x] Fractional exactness: 0.33 FTE over 3 md finishes on the expected day with no residue.
- [x] Unreachable horizon → unfinished-task hard penalty.

**Solver tests** (`PlanSolverTest`, 4 tests)
- [x] Hand-built case where the initial order is suboptimal → the solver strictly improves the overall finish.
- [x] Priority: a P1 project's finish equals its finish when solved alone (others planned around it).
- [x] Determinism: same input twice → identical `task_order` and score.
- [x] Deadline: a feasible deadline is met (hard score 0).

**API** (`ScenarioApiTest`, `@QuarkusTest` + RestAssured against `teamplanner_test`, 4 tests)
- [x] PUT with a dependency cycle → 400 naming the cycle.
- [x] PUT with a stale `version` → 409.
- [x] Clone preserves `key` across groups, projects and tasks; ids differ.
- [x] `POST /solve` → poll `/runs/{id}` until `DONE`, with a `result` containing every task.

**End to end** (M1 gate)
- [x] Create the sample scenario, Solve, and see the Gantt plus utilization within ~10 s.
- [x] "+1 FTE per group" lists a gain for the bottleneck group and ~0 for a non-bottleneck one.
- [x] Clone, raise dev capacity, solve, compare → negative deltas on dev-bound projects.
- [x] Timefold log shows a score-calculation speed ≥ 2,000/s on the sample (measured ~97,000/s).
- [x] Tests leave the dev database untouched (dev scenario count unchanged; rows land in `teamplanner_test`).

**M2 step 1–2: shell and inputs** (checked in the browser pane on 2026-10-02 against a throwaway sample scenario)
- [x] `npx vue-tsc --noEmit` and `npx vite build` pass in `frontend-dev`; Plan and What-if build as separate chunks.
- [x] Typing replaces a cell, Enter commits and moves down, and the change autosaves (`PUT /api/scenarios/{id}` → 200, status "Saved").
- [x] Ctrl/⌘+Z restores the previous value and saves it; fill-down over 4 rows and its undo both work.
- [x] Clearing a PO days cell with max share 0.25 and typing a new value keeps 0.25 (review #2).
- [x] Pasting two TSV rows onto "Add a task" creates two tasks with their values; `1,5` becomes 1.5 and a non-number is skipped with a notice.
- [x] A blank task name blocks autosave, marks the cell and lists the problem; fixing it saves.
- [x] The "Waits for" picker filters, commits on close and disables the 4 tasks that wait for "Requirements", directly or indirectly.
- [x] The priority picker opens on double-click; typing "2" sets P2.
- [x] Removing a project shows "Together with 2 tasks" with Undo, and Undo restores it.
- [x] Dark mode applies the dark tokens; section labels stay visible when the task grid scrolls sideways.
- [x] New scenario focuses its name; delete asks for confirmation and returns to the start page.
- [x] Plan it on the Plan tab saves first, then solves (`DONE`).
- [ ] With 10+ teams, the task grid stays usable (horizontal scroll, sticky task names): not tested beyond 4 teams.

**M2 feedback round 1** (checked on 2026-10-02 against a throwaway sample scenario)
- [x] Backend: 18 tests pass, including `lateTaskDeadlineIsAHardPenalty`, `taskDeadlineOutranksPriority`, and task deadlines surviving save and clone in `cloneKeepsKeysWithNewIds`.
- [x] The task grid shows "Person-days", "Max people" and "Deadline"; the max-people tooltip reads "3 person-days with at most 0.5 people at a time: Dev's part takes at least 6 working days."
- [x] ⋯ → Move to project → Billing integration moves "Backend endpoints", saves and shows an Undo notice.
- [x] Alt+↑/↓ moves a row within its project; dropping onto a project heading puts the task first, onto the lower half of a row puts it after that row.
- [x] By project: lanes show people per team; the tooltip lists "Dev: 1 person 28 Oct – 24 Nov, then 2 people 25 Nov – 1 Dec · 30 person-days".
- [x] By team: Dev shows one solid block (fully busy) from mid-October to early January; hovering lists the tasks and people on that day.
- [x] Ctrl+wheel zooms (canvas 644 → 1236 px); selecting "QA & acceptance" draws 3 arrows and dims 11 rows.
- [x] Dark mode: timeline and load chart readable.
- [ ] Drag to scroll with a real mouse and trackpad pinch: logic is in place, but only synthetic events were tested.

**M2 feedback round 2** (checked on 2026-10-02 against the sample and a throwaway 150-task scenario, since deleted)
- [x] Root font is 16 px; at a 1024 px window the Inputs tab has no page-level horizontal scroll (`scrollWidth` 1009 ≤ 1024).
- [x] "Payment provider integration" shows a hatched Dev pause; its tooltip reads "Dev was fully booked", busy with "Frontend build, Backend endpoints".
- [x] Team-load strip: hovering 16 Nov shows "Mon 16 Nov · W47" in the axis and "2 of 2 busy" for Dev.
- [x] Quarter preset from All keeps the plan start in view; the overview window drags (scroll 1912 → 2343 px), its edge zooms (px 26 → 16), a click on the strip jumps.
- [x] Wheel over the dates zooms around the pointer (the date under it stays 1 Nov); plain wheel over the rows still scrolls.
- [x] Drag 240 px moves the view 240 px, then momentum carries it to 526 px.
- [x] Search "dash" filters to 3 tasks, Enter selects the first; By team highlights the hovered task's blocks.
- [x] Label column resize persists (`team-planner.timeline.label-width`); dark mode readable.
- [ ] Real mouse, trackpad and Safari pinch: still only synthetic events.

**M2 step 5: whole people and parallel share** (checked on 2026-10-02 against a throwaway sample scenario, since deleted)
- [x] Backend: 25 tests pass. New ones: a task starts with whoever is free and grows (b: 1 dev on days 0–4, then 2 on days 5–7), a task earlier in the order takes people from a running one (later: 1 dev, a pause, then 2), teams starting their part independently, the duration formula (20 person-days at 80%: 1 → 20 d, 2 → 12 d, 3 → 10 d, 0% parallel → 20 d), rounding up, successors of unplanned work, and the API refusing 1.5 people.
- [x] Dev database migrated to V5 (dumped first); 113,000 move evaluations/s on the sample's first run.
- [x] Sample plan ends 1 Feb 2027 (fixed crews: 18 Feb; M1 fractions: 22 Jan). Dev has 2 of 2 busy until January; "Frontend build" runs with 1 person 28 Oct – 24 Nov, then 2 people to 2 Dec, using 32 person-days at 90% parallel. A paused team shows "Dev was fully booked" with the tasks it was busy with.
- [x] Typing 1.5 max people blocks the save with "Use whole people"; undo restores it.
- [x] Tasks table columns read Task, team columns, Parallel %, Deadline, Waits for; empty Parallel % cells show 80 greyed.
- [x] "master.ing scaled up", By project: every task row shows Frontend and Backend lanes, names centred on their lanes; "PSB - Platform Integration" shows "Frontend not started yet" (14 working days), "Backend not started yet" (11) and "Backend paused" (9), each naming what the team was busy with.
- [ ] Real data: re-plan "master.ing scaled up" and check that teams stay busy and the plan reads as staffable.

**M2.1 review fixes**
- [ ] #2: clear a PO effort cell whose max is 0.3, type a new value, save → max is still 0.3.
- [ ] #3: `docker compose ps` shows `127.0.0.1:58080` and `127.0.0.1:55173`.
- [ ] #4: start a "+1" batch with more runs than solver slots, stop a queued one → `GET /api/runs/{id}` reports `DONE` within 2 s.
- [ ] #5: after 60+ runs on one scenario, the Plan tab still shows the latest plan and compare still finds it.
- [ ] #6–7: README and this plan describe overrides, save semantics and priority-vs-deadline as the code does.

**M2.2 what-if rework** (checked on 2026-10-02 against a throwaway sample scenario, since deleted)
- [x] Backend: 20 tests pass, including `whatIfIsAHiddenCopyThatGoesWithItsScenario` (same keys, new ids, hidden from the list, a team can be removed, start over replaces it, deleted with the original) and `whatIfWarmStartsFromTheOriginalPlan`.
- [x] Create a what-if; set Dev 2 → 3 and remove QA. The original keeps 3 teams and 27 demands, and the what-if has 2 teams and 24 demands (`GET` both). "2 changes from the original"; the Dev cell is highlighted with "Original: 2".
- [x] Plan both → both `DONE`; Compare shows "Done by 29 Jan 2027" against "29 Dec 2026" and the properties pane shows −23 d with ≠.
- [x] Selecting "UX & API design" in the original selects it in the what-if and scrolls there; side by side and top-and-bottom both work.
- [x] Editing the original (Frontend build Dev 30 → 20) doesn't reach the what-if. The difference list gains "Dev person-days 20 → 30", and the original pane says "Inputs changed since — plan again".
- [x] Ctrl/⌘+Z on the What-if tab undoes the what-if (5 → 2) and leaves the original alone.
- [x] "Start over from the original" asks first, then shows "Same as the original" with no highlighted cells.
- [x] Dark mode readable; production build passes.
- [ ] Real mouse checks of the synced scrolling between the two panes: tested with programmatic scrolling only.
