# Team Planner

Plans team capacity across prioritized projects and shows realistic timelines, plus a what-if: change a copy of the
inputs and compare its plan with the original side by side. Teams are pools (Dev: 2, PO: 3); each task needs
person-days per team and the most people of that team on it at once ("max people", whole people). A Timefold solver
searches the task order; a scheduler gives each team's people to the ready tasks in that order, so nobody sits idle
while work is ready.

Plan, progress and decisions: [`docs/PLAN.md`](docs/PLAN.md).

## Quick start

Requires Docker only.

```bash
docker compose --profile dev up
```

Open http://localhost:55173 and click **Start with the sample**, then the **Plan** tab → **Plan it**.
Edits save automatically; Ctrl/⌘+Z undoes.
The first start downloads Maven and npm dependencies, so it is slow; later starts reuse the cached volumes.

The `prod` profile (single image with UI and API) is drafted in `Dockerfile` but not finished yet (Milestone 2).

## Development

| What | URL / port |
|---|---|
| UI (Vite, hot reload) | http://localhost:55173 |
| API (Quarkus dev mode, reloads on next request) | http://localhost:58080/api/scenarios |
| Java debugger | localhost:55005 |
| Postgres | localhost:55432 (user/password `planner`) |

Source folders are bind-mounted, so edits in `backend/` and `frontend/` show up without restarting containers.
If the UI does not pick up changes, set `VITE_USE_POLLING=true` in `.env` (copy `.env.example`).

### Tests

```bash
docker compose run --rm --no-deps -T backend-dev mvn -B -DbuildDir=target-test test
```

`-DbuildDir=target-test` keeps test builds out of the `target/` folder used by the running dev server.
API tests use the `teamplanner_test` database on the compose Postgres, so `db` must be up.

## Ports

All host ports are overridable in `.env` (see `.env.example`). Defaults are deliberately non-standard:
55432 (Postgres), 58080 (API dev), 55173 (UI dev), 55005 (debugger); 58090 is reserved for the prod app.

## How planning works

- **Order, not dates** — Timefold searches over the order in which tasks claim team capacity.
- **People** — whole people only. Each working day (Mon–Fri), a team's people go to the ready tasks in order, each
  task taking up to its max people. A task starts with whoever is free and gets more as others finish; a task earlier
  in the order takes people from later ones when it becomes ready. Teams start their part of a task independently.
- **Parallel share** — person-days are what one person alone would need; only the parallel share of the work is
  split between people: `days = person-days × (p + people × (1 − p)) / people`, rounded up. At the default 80%,
  20 person-days with 2 people take 12 working days. Set the default next to the start date, or per task.
- **Score** — deadlines first (late working days, for project and task deadlines), then finish dates per priority tier (P1 before P2 …), then a
  compactness tiebreak. A P1 project is never delayed to help a P2 project.
- **What if** — a separate copy of the inputs (one per scenario) that you can change freely, even removing teams.
  "Plan both" plans the original and the what-if; the what-if starts from the original's task order. The compare view
  shows both plans on one time scale, a properties pane with every difference, and the list of input differences.
  Later edits to the original don't reach the what-if; "Start over" re-copies it.
