import type { Group, Project, ScenarioDoc, Task } from '../api'
import { groupSizes, sameChanges, sizeRange } from './teamSize'

/**
 * A plan seen from its alternative B. Rows are matched by key: B is a copy with new ids and the same keys; teams
 * added in either one have keys of their own.
 */
export interface Baseline {
  groups: Map<string, Group>
  projects: Map<string, Project>
  tasks: Map<string, Task>
  /** Team key of a team id in the plan. */
  groupKey: Map<string, string>
}

export function baseline(doc: ScenarioDoc): Baseline {
  return {
    groups: new Map(doc.groups.map(g => [g.key, g])),
    projects: new Map(doc.projects.map(p => [p.key, p])),
    tasks: new Map(doc.tasks.map(t => [t.key, t])),
    groupKey: new Map(doc.groups.map(g => [g.id, g.key])),
  }
}

/** The plan's demand of a task on a team, both given by key; undefined when there is none. */
export function demandIn(base: Baseline, taskKey: string, groupKey: string) {
  const g = base.groups.get(groupKey)
  return g && base.tasks.get(taskKey)?.demands.find(d => d.groupId === g.id)
}

/** The project fields B may change. */
export const PROJECT_FIELDS = ['priority', 'deadline', 'earliestStart'] as const
/** The task fields B may change, besides the work of its teams. */
export const TASK_FIELDS = ['deadline', 'earliestStart'] as const

/**
 * Why a task is out of B: left out itself, with its project, or because it waits for tasks that are out ({@code ids},
 * the direct ones). A task left out itself says so even when it would be out anyway.
 */
export type Out = { by: 'self' } | { by: 'project' } | { by: 'waits'; ids: string[] }

/**
 * The tasks a plan leaves out, by id, as the backend plans it: waiting for a task that is out puts a task out too.
 * A task that is done is never out.
 */
export function leftOut(doc: ScenarioDoc): Map<string, Out> {
  const outProjects = new Set(doc.projects.filter(p => p.excluded).map(p => p.id))
  const out = new Set(doc.tasks.filter(t => !t.done && (t.excluded || outProjects.has(t.projectId))).map(t => t.id))
  for (let more = out.size > 0; more;) {
    more = false
    for (const t of doc.tasks) {
      if (!t.done && !out.has(t.id) && t.dependsOn.some(id => out.has(id))) {
        out.add(t.id)
        more = true
      }
    }
  }
  const why = new Map<string, Out>()
  for (const t of doc.tasks) {
    if (!out.has(t.id)) continue
    why.set(t.id, t.excluded ? { by: 'self' } : outProjects.has(t.projectId) ? { by: 'project' }
      : { by: 'waits', ids: t.dependsOn.filter(id => out.has(id)) })
  }
  return why
}

/**
 * How many values differ between A and B: teams, task-team cells, project priority and dates, task dates, and
 * the projects and tasks B leaves out (not the ones that go with them).
 */
export function changeCount(plan: ScenarioDoc, alt: ScenarioDoc): number {
  const base = baseline(plan)
  const keys = new Set(alt.groups.map(g => g.key))
  let n = plan.groups.filter(g => !keys.has(g.key)).length
  for (const g of alt.groups) {
    const o = base.groups.get(g.key)
    if (!o || o.name !== g.name || o.capacity !== g.capacity || !sameChanges(o.changes, g.changes)) n++
  }
  for (const p of alt.projects) {
    const o = base.projects.get(p.key)
    if (o) n += PROJECT_FIELDS.filter(f => (o[f] ?? null) !== (p[f] ?? null)).length
    if (p.excluded) n++
  }
  for (const t of alt.tasks) {
    const o = base.tasks.get(t.key)
    if (o) n += TASK_FIELDS.filter(f => (o[f] ?? null) !== (t[f] ?? null)).length
    if (t.excluded) n++
    for (const g of alt.groups) {
      if (!base.groups.has(g.key)) continue // counted with the team
      const d = t.demands.find(x => x.groupId === g.id)
      const od = demandIn(base, t.key, g.key)
      if (!d !== !od || (d && od && (d.effort !== od.effort || d.people !== od.people))) n++
    }
  }
  return n
}

/**
 * What a scenario changes, in short lines: each team resized (smallest–largest size over time), added, renamed or removed, and each project left out by
 * name; changes to tasks, project dates and priorities as counts.
 */
export function changeList(plan: ScenarioDoc, alt: ScenarioDoc): string[] {
  const base = baseline(plan)
  const lines: string[] = []
  const altKeys = new Set(alt.groups.map(g => g.key))
  for (const g of alt.groups) {
    const o = base.groups.get(g.key)
    const was = o && sizeRange(groupSizes(o)), now = sizeRange(groupSizes(g))
    if (!o) lines.push(`${g.name} added (${now})`)
    else if (was !== now) lines.push(`${g.name} ${was} → ${now}`)
    else if (o.capacity !== g.capacity || !sameChanges(o.changes, g.changes)) lines.push(`${g.name} ${now}, other dates`)
    else if (o.name !== g.name) lines.push(`${o.name} renamed ${g.name}`)
  }
  for (const g of plan.groups) if (!altKeys.has(g.key)) lines.push(`${g.name} removed`)
  for (const p of alt.projects) if (p.excluded) lines.push(`${p.name} left out`)

  const outProjects = new Set(alt.projects.filter(p => p.excluded).map(p => p.id))
  const tasksOut = alt.tasks.filter(t => t.excluded && !outProjects.has(t.projectId)).length
  const projectsChanged = alt.projects.filter(p => {
    const o = base.projects.get(p.key)
    return o && PROJECT_FIELDS.some(f => (o[f] ?? null) !== (p[f] ?? null))
  }).length
  const tasksChanged = alt.tasks.filter(t => {
    const o = base.tasks.get(t.key)
    if (!o) return false
    if (TASK_FIELDS.some(f => (o[f] ?? null) !== (t[f] ?? null))) return true
    return alt.groups.some(g => {
      if (!base.groups.has(g.key)) return false // counted with the team
      const d = t.demands.find(x => x.groupId === g.id)
      const od = demandIn(base, t.key, g.key)
      return !d !== !od || (!!d && !!od && (d.effort !== od.effort || d.people !== od.people))
    })
  }).length
  const n = (k: number, word: string) => `${k} ${word}${k === 1 ? '' : 's'}`
  if (tasksOut) lines.push(`${n(tasksOut, 'task')} left out`)
  if (tasksChanged) lines.push(`${n(tasksChanged, 'task')} changed`)
  if (projectsChanged) lines.push(`${n(projectsChanged, 'project')}: priority or dates`)
  return lines
}
