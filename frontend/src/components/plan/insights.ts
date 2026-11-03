import type { Holiday, PlanResult, ScenarioDoc } from '../../api'
import { teamDays } from '../../lib/teamSize'

export const DAY_MS = 86_400_000

export const utc = (d: string) => {
  const [y, m, day] = d.split('-').map(Number)
  return Date.UTC(y, m - 1, day)
}
export const isoOf = (t: number) => new Date(t).toISOString().slice(0, 10)
const isWeekend = (t: number) => {
  const w = new Date(t).getUTCDay()
  return w === 0 || w === 6
}

/** Each date in the holidays, with its holiday's name. */
export function holidayDates(holidays: Holiday[] | null | undefined): Map<string, string> {
  const out = new Map<string, string>()
  for (const h of holidays ?? []) {
    for (let t = utc(h.from); t <= utc(h.to); t += DAY_MS) out.set(isoOf(t), h.name)
  }
  return out
}

/**
 * Mirrors the backend's WorkCalendar: working-day indices (Mon–Fri, without holidays), day 0 is the first working day
 * on or after the start.
 */
export function workCalendar(startDate: string, holidays?: Holiday[] | null) {
  const off = holidayDates(holidays)
  const working = (t: number) => !isWeekend(t) && !off.has(isoOf(t))
  let first = utc(startDate)
  while (isWeekend(first)) first += DAY_MS
  const offset = (new Date(first).getUTCDay() + 6) % 7
  const monday = first - offset * DAY_MS
  /** Mon–Fri index of a weekday, counted from day 0 as if there were no holidays. */
  const weekdayIndex = (t: number) => {
    const days = Math.round((t - monday) / DAY_MS)
    return Math.floor(days / 7) * 5 + (((days % 7) + 7) % 7) - offset
  }
  const offDays = [...off.keys()].map(utc).filter(t => !isWeekend(t)).map(weekdayIndex).filter(i => i >= 0)
    .sort((a, b) => a - b)
  const indexOnOrBefore = (date: string) => {
    let t = utc(date)
    while (!working(t)) t -= DAY_MS
    const weekday = weekdayIndex(t)
    return weekday - offDays.filter(h => h < weekday).length
  }
  return {
    dateOf(index: number) {
      let weekday = index
      for (const h of offDays) {
        if (h > weekday) break
        weekday++
      }
      const total = offset + weekday
      return isoOf(monday + (Math.floor(total / 5) * 7 + (((total % 5) + 5) % 5)) * DAY_MS)
    },
    indexOnOrBefore,
    indexOnOrAfter(date: string) {
      let t = utc(date)
      while (!working(t)) t += DAY_MS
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
  /** What sets the ready day: the plan start, the task's or project's "not before" date, or the dependencies done last. */
  because: { kind: 'start' } | { kind: 'notBefore'; of: 'task' | 'project' } | { kind: 'after'; names: string[] }
  /** Working days between being ready and starting. */
  waited: number
  /** Teams the task needs, all fully booked while it waited (the simulator starts a task as soon as one has room). */
  busyTeams: string[]
  /** Tasks using those teams while it waited, most overlap first. */
  busyWith: string[]
}

export function readiness(result: PlanResult, doc: ScenarioDoc): Map<string, Readiness> {
  const cal = workCalendar(result.startDate, result.holidays)
  const byId = new Map(result.tasks.map(t => [t.taskId, t]))
  const out = new Map<string, Readiness>()
  for (const t of result.tasks) {
    const task = doc.tasks.find(x => x.id === t.taskId)
    if (!task || t.startDay === null) continue
    const project = doc.projects.find(p => p.id === t.projectId)
    const projectNotBefore = project?.earliestStart ? cal.indexOnOrAfter(project.earliestStart) : 0
    const taskNotBefore = task.earliestStart ? cal.indexOnOrAfter(task.earliestStart) : 0
    const notBefore = Math.max(projectNotBefore, taskNotBefore)
    const preds = task.dependsOn.map(id => byId.get(id)).filter(p => p?.endDay !== null && p?.endDay !== undefined)
    const afterDay = preds.length ? Math.max(...preds.map(p => p!.endDay! + 1)) : 0
    const readyDay = Math.max(notBefore, afterDay)
    const because: Readiness['because'] = preds.length && afterDay >= notBefore && afterDay > 0
      ? { kind: 'after', names: preds.filter(p => p!.endDay! + 1 === afterDay).map(p => p!.name) }
      : notBefore > 0 ? { kind: 'notBefore', of: taskNotBefore >= projectNotBefore ? 'task' : 'project' } : { kind: 'start' }
    const waited = Math.max(0, t.startDay - readyDay)
    const needed = waited > 0 ? task.demands.filter(d => d.effort > 0 && d.people > 0).map(d => d.groupId) : []
    out.set(t.taskId, {
      readyDay, ready: cal.dateOf(readyDay), because, waited,
      busyTeams: needed.map(id => doc.groups.find(g => g.id === id)?.name || 'Team'),
      busyWith: busyWith(result, needed, readyDay, t.startDay - 1, t.taskId),
    })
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
      if (days > 0) overlap.set(other.name, (overlap.get(other.name) ?? 0) + days * a.people)
    }
  }
  return [...overlap.entries()].sort((a, b) => b[1] - a[1]).map(e => e[0])
}

/** One stretch of a team's time with the same tasks on it, stacked bottom-up. */
export interface Slice { fromDay: number; toDay: number; parts: { taskId: string; projectId: string; people: number; y0: number }[] }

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
      const p = { taskId: a.taskId, projectId: a.projectId, people: a.people, y0: y }
      y += a.people
      return p
    })
    const last = out[out.length - 1]
    const same = last && last.toDay + 1 === from && last.parts.length === parts.length
      && last.parts.every((p, k) => p.taskId === parts[k].taskId && Math.abs(p.people - parts[k].people) < 1e-9)
    if (same) last.toDay = to
    else out.push({ fromDay: from, toDay: to, parts })
  }
  return out
}

/** Share of a team's people busy from day 0 until the whole plan is done, at its size on each day. */
export function utilisation(result: PlanResult, groupId: string): number | null {
  const g = result.groups.find(x => x.groupId === groupId)
  const lastDay = Math.max(-1, ...result.tasks.map(t => t.endDay ?? -1))
  const available = g && lastDay >= 0 ? teamDays(g, lastDay) : 0
  if (!g || !(available > 0)) return null
  const busy = g.load.reduce((sum, s) => sum + s.people * Math.max(0, Math.min(s.toDay, lastDay) - s.fromDay + 1), 0)
  return busy / available
}
