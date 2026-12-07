# Team Planner

Plans team capacity across prioritized projects and shows realistic timelines, and compares each plan with up to
five scenarios (other teams, team sizes or work per team), each against the plan. Teams are pools (Dev: 2, PO: 3); each task needs
person-days per team and the most people of that team on it at once ("max people", whole people). A Timefold solver
searches the task order; a scheduler gives each team's people to the ready tasks in that order, so nobody sits idle
while work is ready.

Plan, progress and decisions: [`docs/PLAN.md`](docs/PLAN.md).

## Quick start

Requires Docker only.

```bash
docker compose --profile dev up
```

Open http://localhost:55173, click **New plan**, fill in teams, projects and tasks on **Setup**, then **Timeline** → **Plan it**.
Edits save automatically; Ctrl/⌘+Z undoes.
The first start downloads Maven and npm dependencies, so it is slow; later starts reuse the cached volumes.

The `prod` profile (single image with UI and API) is drafted in `Dockerfile` but not finished yet (Milestone 3).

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
- **People** — whole people only. Each working day (Mon–Fri), a team's people go to the ready tasks in order. Max
  people is an upper bound, not a target: each person beyond a task's first is its own entry in the order, so the
  solver decides whether a task gets a second person before other tasks get their first. A task starts with whoever
  is free and gets more as others finish; a task earlier in the order takes people from later ones when it becomes
  ready. Teams start their part of a task independently.
- **Teams that grow or shrink** — "Size changes" next to a team's size sets its size from a date on (Backend: 3
  from 4 Jan). From the first working day on or after that date, everyone is handed out again by priority, so a new
  person picks up the most important ready work, and someone leaving takes a person off the least important. A team
  of 0 waits for its first person. New people work at full speed from their first day.
- **Parallel share** — person-days are what one person alone would need; only the parallel share of the work is
  split between people: `days = person-days × (p + people × (1 − p)) / people`, rounded up. At the default 80%,
  20 person-days with 2 people take 12 working days. Set the default next to the start date, or per task.
- **Score** — deadlines first (late working days, for project and task deadlines), then finish dates per priority
  tier (P1 before P2 …), then a compactness tiebreak. So the solver never trades P1 finish dates for earlier P2 ones,
  but deadlines outrank priority: a deadline in a P2 project can push a P1 project later.
- **Search time** — each plan searches for up to 30 s and stops early after 10 s without a better plan. "Plan again"
  starts from the previous plan's order, so unchanged inputs never get a worse plan. Change the limits with
  `SOLVER_TIME_LIMIT` and `SOLVER_UNIMPROVED_LIMIT` in `.env` (e.g. `2m`), then apply them with
  `docker compose --profile dev up -d backend-dev` (this recreates the container; `docker compose restart` keeps the
  old environment and ignores `.env` changes).
- **Scenarios** — up to five per plan, tabs next to Base (Scenario 1–5 until renamed; the number picks the colour
  and stays when another is deleted). Each is edited in the same grids as Setup. Teams can be added, removed, renamed
  and resized (size 0 turns a team off), and each task's person-days and max people per team can change; projects
  and tasks always follow the plan (the server keeps them in line). In a scenario, A is the plan and B the scenario:
  "Plan A & B" plans those two, B starting from A's task order. There is no "plan all". The tab menu renames,
  duplicates (with its plan when up to date) or deletes; "Reset B" re-copies the plan's teams. From two scenarios
  on, Overview compares each with the plan (never with each other): finish, deadlines, changes, project finish dates
  and team load; the best up-to-date one has the fewest missed deadlines, then the earliest finish.
- **Names** — the UI says *plan* and *scenario*; the code and API say `scenario` and `alternative`.

## License

[MIT](LICENSE)
