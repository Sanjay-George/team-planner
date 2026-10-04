import { workingDaysBetween, type Holiday, type PlanResult } from '../../api'
import { utilisation } from './insights'

/** A project or task deadline and how the plan meets it. Matched between A and B by key. */
export interface DeadlineRow {
  key: string
  kind: 'Project' | 'Task'
  name: string
  /** The task's project, for tasks. */
  project?: string
  projectKey: string
  deadline: string
  finish: string | null
  /** Working days late; 0 when on time. A task that can't be planned counts as late. */
  late: number
}

export function deadlineRows(r: PlanResult): DeadlineRow[] {
  const projectOf = (id: string) => r.projects.find(p => p.projectId === id)
  return [
    ...r.projects.filter(p => p.deadline).map(p => ({
      key: p.projectKey, kind: 'Project' as const, name: p.name, projectKey: p.projectKey,
      deadline: p.deadline!, finish: p.finish, late: p.lateDays ?? 0,
    })),
    ...r.tasks.filter(t => t.deadline).map(t => ({
      key: t.taskKey, kind: 'Task' as const, name: t.name, project: projectOf(t.projectId)?.name,
      projectKey: projectOf(t.projectId)?.projectKey ?? '', deadline: t.deadline!, finish: t.end,
      late: t.lateDays ?? (t.finished ? 0 : 1),
    })),
  ]
}

export function deadlinesMet(r: PlanResult) {
  const rows = deadlineRows(r)
  return { met: rows.filter(d => !d.late).length, total: rows.length }
}

/** The team with the highest share of its people busy until everything is done. */
export function busiestTeam(r: PlanResult): { key: string; name: string; share: number } | null {
  let best: { key: string; name: string; share: number } | null = null
  for (const g of r.groups) {
    const share = utilisation(r, g.groupId)
    if (share !== null && (!best || share > best.share)) best = { key: g.groupKey, name: g.name, share }
  }
  return best
}

export function teamShare(r: PlanResult, groupKey: string): number | null {
  const g = r.groups.find(x => x.groupKey === groupKey)
  return g ? utilisation(r, g.groupId) : null
}

/** Working days from A's date to B's, without the plan's holidays: negative when B is earlier. Null when either is missing. */
export function dayChange(a: string | null | undefined, b: string | null | undefined, holidays?: Holiday[] | null): number | null {
  return a && b ? workingDaysBetween(a, b, holidays) : null
}

export const percent = (share: number | null) => (share === null ? '—' : `${Math.round(share * 100)}%`)
