# Delivery Planner

**Delivery Planner** shows when projects that share the same teams will realistically finish, and how to deliver
them sooner.

It answers questions like:

- **When can we realistically finish?** Each project's finish date, based on the estimates and the team as it grows.
- **Where would more people help?** How many people to add, in which team, and which projects finish sooner.
- **What happens if priorities change?** Which deliveries move, and by how much.

Add up to five scenarios per plan with different team sizes, estimates, priorities or deadlines, and compare finish
dates and missed deadlines side by side.

## Prerequisites

| Install | Why | Check |
|---|---|---|
| [Docker Desktop](https://www.docker.com/products/docker-desktop/) (or Docker Engine with Compose) | Runs the database, API and UI | `docker compose version` |
| `make` | Runs the commands below. Already on macOS and Linux. Without it, run `docker compose --profile dev up` instead of `make dev`. | `make --version` |

Nothing else: Java, Maven, Node and Postgres all run inside containers.

## Quick start

```bash
make dev
```

Open http://localhost:55173. The UI is ready when the API logs `Listening on: http://0.0.0.0:8080`.

The first start adds **Sample roadmap** and plans it, so you can look around straight away. It comes with three
scenarios, one per question: **+1 Dev**, **+1 QA** and **Billing first**.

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

The solver picks an **order** of tasks, not dates. A simple simulator turns that order into a schedule. The solver tries other orders and keeps the best one.

```
  task order ──► simulator ──► schedule ──► score
      ▲                                       │
      └────────── try a better order ◄────────┘
```

**1. First order.** Projects are ordered by priority (P1 first), then by their order in Setup. Each task comes after its dependencies. Planning again starts from the last plan’s order instead, so a re-plan with the same inputs is never worse.

**2. Simulator.** On each working day (Mon–Fri), each team assigns its people by walking down the order:

- A ready task—one whose dependencies are done and whose "not before" date has passed—gets one person from each team it needs, if someone is free.
- Each extra person, up to the task’s **max people**, is a separate entry in the order. The solver therefore decides whether a task gets a second person before other tasks get their first.
- When something changes (a task finishes, a task becomes ready, a team grows or shrinks), everyone is assigned again. Nobody sits idle while work is ready.

**3. More people is not twice as fast.** Only part of the work splits between people (80% by default):

```
days = person-days × (p + people × (1 − p)) / people        e.g. 20 person-days, 2 people, 80% → 12 days
```

**4. Score.** Plans are compared using these rules in order; a later rule only breaks ties:

| # | Rule | Effect |
|---|---|---|
| 1 | Fewest late working days, over project and task deadlines | A deadline in a P2 project can push a P1 project later |
| 2 | P1 projects finish earliest, then P2, … P5 | Never trades a P1 finish date for an earlier P2 one |
| 3 | All tasks finish as early as possible | Tiebreak that keeps the plan compact |

**5. Search time.** Each plan searches for up to 30 s and stops after 10 s without finding a better order. To change this, set `SOLVER_TIME_LIMIT` and `SOLVER_UNIMPROVED_LIMIT` in `.env` (copy `.env.example`), then run `make dev` again.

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

## License

[MIT](LICENSE)
