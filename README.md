# Team Planner

Plans team capacity across prioritized projects and shows realistic timelines, plus "what if we add one person"
analysis. Teams are pools (Dev: 2, PO: 3); each task needs people-days per team, with a max share of that team it can
use at once. A Timefold solver searches the task order; a day-by-day simulator turns an order into a schedule.

## Quick start

Requires Docker only.

```bash
docker compose --profile dev up
```

Open http://localhost:55173 and click **Create sample scenario**, then **Plan** → **Plan it**.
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
- **Simulator** — for each working day (Mon–Fri), tasks whose prerequisites are finished take
  `min(max share, team capacity left, work left)` per team, in order. Allocation stays constant between events, so
  it jumps from event to event.
- **Score** — deadlines first (late working days), then finish dates per priority tier (P1 before P2 …), then a
  compactness tiebreak. A P1 project is never delayed to help a P2 project.
- **What if** — "+1 person per team" plans the current team and each +1 variant from the same starting order, so
  differences come from capacity, not solver luck.
