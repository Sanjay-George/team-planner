// Mirrors backend Dtos.java

/** {@code capacity}: the team size when the plan starts; {@code changes}: its size from later dates on, by date. */
export interface Group { id: string; key: string; name: string; capacity: number; changes: SizeChange[] }
/** From {@code from} on, the team has {@code size} people: someone joins or leaves. */
export interface SizeChange { from: string; size: number }
/** {@code excluded}: B leaves the project out, with all its tasks. */
export interface Project {
  id: string; key: string; name: string; priority: number
  deadline: string | null; earliestStart: string | null; color: string | null
  excluded?: boolean
}
/** {@code effort}: person-days for one person alone; {@code people}: the most people of the team on it at once, whole. */
export interface Demand { groupId: string; effort: number; people: number }
/**
 * {@code parallelPct}: how much of the work can be split between people, in percent; null = the scenario default.
 * {@code excluded}: B leaves the task out, and with it every task that waits for it.
 * {@code earliestStart}: no work on it starts before this date.
 * {@code done}: finished already: not planned, in the plan and its scenarios, and tasks that wait for it no longer wait.
 */
export interface Task {
  id: string; key: string; projectId: string; name: string
  demands: Demand[]; dependsOn: string[]; deadline: string | null; parallelPct: number | null
  earliestStart: string | null
  excluded?: boolean
  done?: boolean
}
/** Nobody works from {@code from} to {@code to}, both included. */
export interface Holiday { from: string; to: string; name: string }
export interface ScenarioDoc {
  id: string; name: string; startDate: string; parallelPct: number; parentId: string | null
  version: number; updatedAt: string
  groups: Group[]; projects: Project[]; tasks: Task[]
  /** Days nobody works, besides weekends. */
  holidays: Holiday[]
  /** A scenario's number, 1 to 5 (null for a plan); it picks the scenario's colour. Read-only. */
  slot?: number | null
}
export interface LatestProject {
  key: string; name: string; color: string | null; priority: number
  start: string | null; finish: string | null; deadline: string | null; lateDays: number | null
}
/** The headline of a plan's latest finished run; {@code status} is the newest run's. */
export interface LatestRun {
  status: RunSummary['status']; stale: boolean; endDate: string | null
  deadlinesMet: number; deadlinesTotal: number; projects: LatestProject[]
}
export interface ScenarioSummary {
  id: string; name: string; startDate: string; parentId: string | null
  updatedAt: string; projectCount: number; taskCount: number; teamCount: number
  latest: LatestRun | null
}
export interface RunSummary {
  id: string; scenarioId: string; status: 'SOLVING' | 'DONE' | 'FAILED'; score: string | null
  startedAt: string; finishedAt: string | null; stale: boolean; endDate: string | null
}
export interface AllocSegment { groupId: string; from: string; to: string; fromDay: number; toDay: number; people: number }
export interface TaskResult {
  taskId: string; taskKey: string; projectId: string; name: string; finished: boolean
  start: string | null; end: string | null; startDay: number | null; endDay: number | null
  allocations: AllocSegment[]; deadline: string | null; lateDays: number | null
}
export interface ProjectResult {
  projectId: string; projectKey: string; name: string; priority: number
  start: string | null; finish: string | null; finishDay: number | null
  deadline: string | null; lateDays: number | null
}
export interface LoadSegment { from: string; to: string; fromDay: number; toDay: number; people: number }
/** {@code capacity}: the team size on day 0; {@code sizes}: its size over time, missing in runs saved before sizes could change. */
export interface GroupLoad {
  groupId: string; groupKey: string; name: string; capacity: number; load: LoadSegment[]
  sizes?: SizeStep[] | null
}
/** The team has {@code size} people from working day {@code fromDay} on, until the next step. */
export interface SizeStep { from: string; fromDay: number; size: number }
export interface PlanResult {
  score: string; feasible: boolean; startDate: string; endDate: string | null; unfinishedTasks: number
  tasks: TaskResult[]; projects: ProjectResult[]; groups: GroupLoad[]
  /** The holidays the plan was made with; missing in runs saved before holidays existed. */
  holidays?: Holiday[] | null
}
export interface RunDetail { run: RunSummary; result: PlanResult | null; error: string | null }

export class ApiError extends Error {
  constructor(public status: number, message: string, public errors: string[] = []) {
    super(message)
  }
}

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const res = await fetch(`/api${path}`, {
    method,
    headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  if (!res.ok) {
    let message = `${res.status} ${res.statusText}`
    let errors: string[] = []
    try {
      const data = await res.json()
      message = data.message ?? data.details ?? message
      errors = data.errors ?? []
    } catch { /* not JSON */ }
    throw new ApiError(res.status, message, errors)
  }
  if (res.status === 204) return undefined as T
  const text = await res.text()
  return (text ? JSON.parse(text) : undefined) as T
}

export const api = {
  listScenarios: () => call<ScenarioSummary[]>('GET', '/scenarios'),
  createScenario: (name: string, startDate: string) => call<ScenarioDoc>('POST', '/scenarios', { name, startDate }),
  getScenario: (id: string) => call<ScenarioDoc>('GET', `/scenarios/${id}`),
  saveScenario: (doc: ScenarioDoc) => call<ScenarioDoc>('PUT', `/scenarios/${doc.id}`, doc),
  deleteScenario: (id: string) => call<void>('DELETE', `/scenarios/${id}`),
  cloneScenario: (id: string, name: string) => call<ScenarioDoc>('POST', `/scenarios/${id}/clone`, { name }),
  /** {@code warmStartRunId}: start from that run's task order (matched by task key). */
  solve: (id: string, warmStartRunId?: string) =>
    call<{ runId: string }>('POST', `/scenarios/${id}/solve`, { warmStartRunId }),
  listRuns: (id: string) => call<RunSummary[]>('GET', `/scenarios/${id}/runs`),
  /** The plan's alternatives ("scenarios" in the UI) by number. Their projects and tasks are always the plan's. */
  listAlternatives: (id: string) => call<ScenarioDoc[]>('GET', `/scenarios/${id}/alternatives`),
  /** A new alternative with the lowest free number: a copy of the plan, or of the alternative {@code from}. */
  createAlternative: (id: string, from?: string) => call<ScenarioDoc>('POST', `/scenarios/${id}/alternatives`, { from }),
  /** The alternative with the plan's teams, work and dates again. */
  resetAlternative: (id: string, altId: string) => call<ScenarioDoc>('POST', `/scenarios/${id}/alternatives/${altId}/reset`),
  /** A new plan with the alternative's inputs, and its latest plan when that is up to date. */
  copyAlternative: (id: string, altId: string) => call<ScenarioDoc>('POST', `/scenarios/${id}/alternatives/${altId}/copy`, {}),
  getRun: (runId: string) => call<RunDetail>('GET', `/runs/${runId}`),
  stopRun: (runId: string) => call<void>('DELETE', `/runs/${runId}`),
}

/** Works in insecure contexts too (crypto.randomUUID needs https or localhost). */
export function uuid(): string {
  const b = crypto.getRandomValues(new Uint8Array(16))
  b[6] = (b[6] & 0x0f) | 0x40
  b[8] = (b[8] & 0x3f) | 0x80
  const h = [...b].map(x => x.toString(16).padStart(2, '0')).join('')
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`
}

export function sleep(ms: number) {
  return new Promise(r => setTimeout(r, ms))
}

/** Working days from a to b (positive when b is later), Mon–Fri. */
/** Working days from {@code a} to {@code b}: Mon–Fri, without {@code holidays}; negative when {@code b} is earlier. */
export function workingDaysBetween(a: string, b: string, holidays?: Holiday[] | null): number {
  const off = (iso: string) => (holidays ?? []).some(h => h.from <= iso && iso <= h.to)
  const sign = b >= a ? 1 : -1
  let [from, to] = sign > 0 ? [a, b] : [b, a]
  const d = new Date(from + 'T00:00:00Z')
  const end = new Date(to + 'T00:00:00Z')
  let n = 0
  while (d < end) {
    d.setUTCDate(d.getUTCDate() + 1)
    const w = d.getUTCDay()
    if (w !== 0 && w !== 6 && !off(d.toISOString().slice(0, 10))) n++
  }
  return sign * n
}
