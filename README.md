# Delivery Planner

**Delivery Planner** shows when projects that share the same teams will realistically finish, and how to deliver them efficiently.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/hero-dark.png">
  <img src="docs/screenshots/hero.png" alt="The +1 Dev scenario compared with Base: everything is done 9 working days earlier, each project's finish moves forward, and the timeline overlays both plans task by task with team load underneath.">
</picture>

<sub>Sample Illustration: One more developer finishes everything 9 working days earlier.</sub>

It answers questions like:

- **When can we realistically finish?** Each project's finish date, based on the estimates and the team as it grows.
- **Where would more people help?** How many people to add, in which team, and which projects finish sooner.
- **What happens if priorities change?** Which deliveries move, and by how much.

Add up to five scenarios per plan with different team sizes, estimates, priorities or deadlines, and compare finish dates and missed deadlines side by side.

See more [sample use cases](#sample-use-cases).

## Prerequisites

| Install | Why | Check |
|---|---|---|
| [Docker Desktop](https://www.docker.com/products/docker-desktop/) (or Docker Engine with Compose) | Runs the database, API and UI | `docker compose version` |
| `make` | Runs the commands below. Already on macOS and Linux. Without it, run `docker compose --profile dev up` instead of `make dev`. | `make --version` |

## Quick start

```bash
make dev
```

Open http://localhost:55173. The UI is ready when the API logs `Listening on: http://0.0.0.0:8080`.

The first start adds **Sample roadmap** and plans it, so you can look around straight away.

To plan your own work:

1. Click **New plan**.
2. On **Setup**, fill in teams, projects and tasks.
3. Click **Plan** (between **Setup** and **Schedule**). The timeline appears under **Schedule**.

Edits save automatically, and Ctrl/⌘+Z undoes them. The first start downloads Maven and npm dependencies; later starts reuse them.

| Command | What it does |
|---|---|
| `make dev` | Starts everything, with hot reload |
| `make stop` | Stops everything (your data stays) |
| `make sample` | Adds another copy of the sample plan (the app must be running) |
| `make test` | Runs the backend tests (needs `make dev` running, for the database) |

## How the planner decides

Planning runs on the open-source [Timefold Solver](https://github.com/TimefoldAI/timefold-solver). This project adds the planning model, simulator and scoring rules.

The solver picks the order in which tasks get people, not dates. The simulator turns that order into a schedule. The solver then tries other orders until it stops finding better ones.

```
  task order ──► simulator ──► schedule ──► score
      ▲                                       │
      └────────── try a better order ◄────────┘
```

**Where it starts.** The first order puts P1 projects first, then P2 and so on, keeping the Setup order within each priority. A task always comes after the tasks it waits for. When you plan again, the solver starts from the previous plan, so planning again with the same inputs never gives a worse result.

**How a schedule is built.** The simulator steps through working days (Monday to Friday). Each team goes down the order and assigns a free person to every task that is ready: the tasks it waits for are done, and its "not before" date has passed. Each additional person on a task, up to its **max people**, has a separate place in the order. The solver therefore also decides whether a task gets a second person before another task gets its first. People are assigned again whenever a task finishes, a task becomes ready, or a team changes size, so nobody sits idle while there is work to do.

**More people isn't twice as fast.** Only part of a task can be split between people: 80% by default. With 2 people, 20 person-days take 12 days, not 10.

```
days = person-days × (p + people × (1 − p)) / people        p = the share that can be split (0.8)
```

**What makes one plan better than another.** Plans are compared using these rules, in order. A later rule only breaks ties.

1. Fewest late working days across all project and task deadlines. This means a deadline in a P2 project can push a P1 project later.
2. Higher priorities finish first: P1 projects as early as possible, then P2, and so on down to P5. A P1 finish date is never traded for an earlier P2 one.
3. Everything finishes as early as possible. This keeps the plan compact.

**How long it searches.** The solver searches for up to 30 seconds per plan. It stops early after 10 seconds without finding a better order. To change this, set `SOLVER_TIME_LIMIT` and `SOLVER_UNIMPROVED_LIMIT` in `.env` (copy `.env.example`), then run `make dev` again.


## Sample Use Cases

Three questions from the **Sample roadmap** that `make dev` adds on first start, and how the planner answers them.

### When will we finish, and what's holding us back?

![Base schedule: everything done Mar 19, 2027 with 2 of 2 deadlines met, and the By team view showing Dev busy almost every day while PO and QA have spare capacity.](docs/screenshots/team-load.png)

**Mar 19, 2027, with both deadlines met. Dev is the bottleneck:** 82% busy until everything is done, while PO (17%) and QA (29%) have room to spare.

### Where would one more person help?

![Overview of Base, +1 Dev, +1 QA and Billing first: finish dates, deadlines met, each project's finish per scenario, and each team's load.](docs/screenshots/overview.png)

**Add a developer, not a tester.** +1 Dev finishes everything 9 working days earlier. +1 QA leaves the finish date unchanged, because QA was never the constraint.

### What if Billing goes first?

![Billing first compared with Base: Billing finishes 26 working days earlier while the Customer portal relaunch finishes 21 working days later.](docs/screenshots/priorities.png)

**Billing finishes 26 working days sooner, and the Customer portal relaunch slips 21 days.** The portal still meets its May deadline, so the swap is safe.

## Development

| What | Where |
|---|---|
| UI (Vite, hot reload) | http://localhost:55173 |
| API (Quarkus dev mode) | http://localhost:58080/api/scenarios |
| Java debugger | localhost:55005 |
| Postgres | localhost:55432 (user and password `planner`) |

- Edits in `backend/` and `frontend/` show up without restarting.
- If the UI misses file changes, set `VITE_USE_POLLING=true` in `.env`.
- All ports can be changed in `.env` (see `.env.example`).
- The UI says *plan* and *scenario*; the code and API say `scenario` and `alternative`.
- A production image (UI and API in one) is drafted in `Dockerfile` but not finished.
- CI ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)) runs the backend tests and the frontend build, scans the repo and the production image with [Trivy](https://trivy.dev) (fails on fixable HIGH/CRITICAL findings), and smoke-tests that image against Postgres, including a plan run.


## License

[MIT](LICENSE)
