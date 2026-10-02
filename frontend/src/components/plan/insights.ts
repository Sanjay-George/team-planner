import type { PlanResult, ScenarioDoc, TaskResult } from '../../api'

export const DAY_MS = 86_400_000

/** Zoom and sideways scroll shared by two timelines; {@code from} is the timeline that changed it last. */
export interface TimelineLink { px: number; left: number; preset: string | null; from: symbol | null }

/** A badge on a task or project, e.g. "+3 d" (finishes 3 working days later than in the other plan). */
export interface TimelineMark { text: string; tone: 'better' | 'worse' | 'changed' | 'new' | 'gone' }

export const utc = (d: string) => {
  const [y, m, day] = d.split('-').map(Number)
  return Date.UTC(y, m - 1, day)
}
export const isoOf = (t: number) => new Date(t).toISOString().slice(0, 10)
const isWeekend = (t: number) => {
  const w = new Date(t).getUTCDay()
  return w === 0 || w === 6
}

/** Mirrors the backend's WorkCalendar: working-day indices (Mon–Fri), day 0 is the first working day on or after the start. */
export function workCalendar(startDate: string) {
  let first = utc(startDate)
  while (isWeekend(first)) first += DAY_MS
  const offset = (new Date(first).getUTCDay() + 6) % 7
  const monday = first - offset * DAY_MS
  const indexOnOrBefore = (date: string) => {
    let t = utc(date)
    while (isWeekend(t)) t -= DAY_MS
    const days = Math.round((t - monday) / DAY_MS)
    return Math.floor(days / 7) * 5 + (((days % 7) + 7) % 7) - offset
  }
  return {
    dateOf(index: number) {
      const total = offset + index
      return isoOf(monday + (Math.floor(total / 5) * 7 + (((total % 5) + 5) % 5)) * DAY_MS)
    },
    indexOnOrBefore,
    indexOnOrAfter(date: string) {
      let t = utc(date)
      while (isWeekend(t)) t += DAY_MS
      return Math.max(0, indexOnOrBefore(isoOf(t)))
    },
  }
}

/** ISO 8601 week number. */
export function isoWeek(date: string) {
  const d = new Date(utc(date))
  d.setUTCDate(d.getUTCDate() + 4 - (d.getUTCDay() || 7))
  const jan1 = Date.UTC(d.getUTCFullYear(), 0, 1)
  return Math.ceil(((d.getTime() - jan1) / DAY_MS + 1) / 7)
}

/** Why a task starts when it does: when it could start, and what it waited for after that. */
export interface Readiness {
  readyDay: number
  ready: string
  /** What sets the ready day: the plan start, the project's "not before" date, or the dependencies done last. */
  because: { kind: 'start' } | { kind: 'notBefore' } | { kind: 'after'; names: string[] }
  /** Working days between being ready and starting. */
  waited: number
  /**
   * Teams that couldn't free the task's crew for its whole part any earlier, with the crew size. The planner starts a
   * task on the first day all its crews fit, so a waiting task always has at least one.
   */
  busyTeams: { name: string; crew: number }[]
  /** Tasks using those teams while it waited, most overlap first. */
  busyWith: string[]
}

export function readiness(result: PlanResult, doc: ScenarioDoc): Map<string, Readiness> {
  const cal = workCalendar(result.startDate)
  const byId = new Map(result.tasks.map(t => [t.taskId, t]))
  const out = new Map<string, Readiness>()
  for (const t of result.tasks) {
    const task = doc.tasks.find(x => x.id === t.taskId)
    if (!task || t.startDay === null) continue
    const project = doc.projects.find(p => p.id === t.projectId)
    const notBefore = project?.earliestStart ? cal.indexOnOrAfter(project.earliestStart) : 0
    const preds = task.dependsOn.map(id => byId.get(id)).filter(p => p?.endDay !== null && p?.endDay !== undefined)
    const afterDay = preds.length ? Math.max(...preds.map(p => p!.endDay! + 1)) : 0
    const readyDay = Math.max(notBefore, afterDay)
    const because: Readiness['because'] = preds.length && afterDay >= notBefore && afterDay > 0
      ? { kind: 'after', names: preds.filter(p => p!.endDay! + 1 === afterDay).map(p => p!.name) }
      : notBefore > 0 ? { kind: 'notBefore' } : { kind: 'start' }
    const waited = Math.max(0, t.startDay - readyDay)
    const blocking = waited > 0 ? blockingTeams(result, t, readyDay) : []
    out.set(t.taskId, {
      readyDay, ready: cal.dateOf(readyDay), because, waited,
      busyTeams: blocking.map(b => ({ name: doc.groups.find(g => g.id === b.groupId)?.name || 'Team', crew: b.crew })),
      busyWith: busyWith(result, blocking.map(b => b.groupId), readyDay, t.startDay - 1, t.taskId),
    })
  }
  return out
}

/**
 * Teams of {@code t} for which no start between {@code readyDay} and the actual start fits its crew for its whole part,
 * given everyone else's work in the plan.
 */
function blockingTeams(result: PlanResult, t: TaskResult, readyDay: number) {
  const out: { groupId: string; crew: number }[] = []
  const start = t.startDay!
  for (const own of t.allocations) {
    const team = result.groups.find(g => g.groupId === own.groupId)
    if (!team) continue
    const crew = own.fte, length = own.toDay - own.fromDay + 1
    const last = start - 1 + length - 1
    // Days on which others leave less than the crew free.
    const short: boolean[] = []
    for (let d = readyDay; d <= last; d++) {
      const busy = team.load.find(s => s.fromDay <= d && d <= s.toDay)?.fte ?? 0
      const mine = own.fromDay <= d && d <= own.toDay ? crew : 0
      short[d - readyDay] = busy - mine + crew > team.capacity + 1e-9
    }
    let blocks = false
    for (let s = readyDay; s < start && !blocks; s++) {
      for (let d = s; d < s + length; d++) if (short[d - readyDay]) { blocks = true; break }
    }
    if (blocks) out.push({ groupId: own.groupId, crew })
  }
  return out
}

/** Tasks using any of {@code groupIds} between two working days, most person-days first. */
export function busyWith(result: PlanResult, groupIds: string[], fromDay: number, toDay: number, exceptTaskId: string): string[] {
  const overlap = new Map<string, number>()
  for (const other of result.tasks) {
    if (other.taskId === exceptTaskId) continue
    for (const a of other.allocations) {
      if (!groupIds.includes(a.groupId)) continue
      const days = Math.min(a.toDay, toDay) - Math.max(a.fromDay, fromDay) + 1
      if (days > 0) overlap.set(other.name, (overlap.get(other.name) ?? 0) + days * a.fte)
    }
  }
  return [...overlap.entries()].sort((a, b) => b[1] - a[1]).map(e => e[0])
}

/** One stretch of a team's time with the same tasks on it, stacked bottom-up. */
export interface Slice { fromDay: number; toDay: number; parts: { taskId: string; projectId: string; fte: number; y0: number }[] }

/** A team's load split by task, in the order the projects and tasks are listed. */
export function teamSlices(result: PlanResult, groupId: string): Slice[] {
  const order = new Map(result.tasks.map((t, i) => [t.taskId, i]))
  const allocs = result.tasks.flatMap(t =>
    t.allocations.filter(a => a.groupId === groupId).map(a => ({ ...a, taskId: t.taskId, projectId: t.projectId })))
  const cuts = [...new Set(allocs.flatMap(a => [a.fromDay, a.toDay + 1]))].sort((a, b) => a - b)
  const out: Slice[] = []
  for (let i = 0; i + 1 < cuts.length; i++) {
    const from = cuts[i], to = cuts[i + 1] - 1
    const active = allocs.filter(a => a.fromDay <= from && a.toDay >= from)
      .sort((a, b) => order.get(a.taskId)! - order.get(b.taskId)!)
    if (!active.length) continue
    let y = 0
    const parts = active.map(a => {
      const p = { taskId: a.taskId, projectId: a.projectId, fte: a.fte, y0: y }
      y += a.fte
      return p
    })
    const last = out[out.length - 1]
    const same = last && last.toDay + 1 === from && last.parts.length === parts.length
      && last.parts.every((p, k) => p.taskId === parts[k].taskId && Math.abs(p.fte - parts[k].fte) < 1e-9)
    if (same) last.toDay = to
    else out.push({ fromDay: from, toDay: to, parts })
  }
  return out
}

/** Share of a team's capacity in use from day 0 until the whole plan is done. */
export function utilisation(result: PlanResult, groupId: string): number | null {
  const g = result.groups.find(x => x.groupId === groupId)
  const lastDay = Math.max(-1, ...result.tasks.map(t => t.endDay ?? -1))
  if (!g || !(g.capacity > 0) || lastDay < 0) return null
  const busy = g.load.reduce((sum, s) => sum + s.fte * (Math.min(s.toDay, lastDay) - s.fromDay + 1), 0)
  return busy / (g.capacity * (lastDay + 1))
}
