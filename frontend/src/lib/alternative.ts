import type { Group, Project, ScenarioDoc, Task } from '../api'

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

/**
 * Why a task is out of B: left out itself, with its project, or because it waits for tasks that are out ({@code ids},
 * the direct ones). A task left out itself says so even when it would be out anyway.
 */
export type Out = { by: 'self' } | { by: 'project' } | { by: 'waits'; ids: string[] }

/** The tasks a plan leaves out, by id, as the backend plans it: waiting for a task that is out puts a task out too. */
export function leftOut(doc: ScenarioDoc): Map<string, Out> {
  const outProjects = new Set(doc.projects.filter(p => p.excluded).map(p => p.id))
  const out = new Set(doc.tasks.filter(t => t.excluded || outProjects.has(t.projectId)).map(t => t.id))
  for (let more = out.size > 0; more;) {
    more = false
    for (const t of doc.tasks) {
      if (!out.has(t.id) && t.dependsOn.some(id => out.has(id))) {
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
 * How many values differ between A and B: teams, task-team cells, project priority and dates, task deadlines, and
 * the projects and tasks B leaves out (not the ones that go with them).
 */
export function changeCount(plan: ScenarioDoc, alt: ScenarioDoc): number {
  const base = baseline(plan)
  const keys = new Set(alt.groups.map(g => g.key))
  let n = plan.groups.filter(g => !keys.has(g.key)).length
  for (const g of alt.groups) {
    const o = base.groups.get(g.key)
    if (!o || o.name !== g.name || o.capacity !== g.capacity) n++
  }
  for (const p of alt.projects) {
    const o = base.projects.get(p.key)
    if (o) n += PROJECT_FIELDS.filter(f => (o[f] ?? null) !== (p[f] ?? null)).length
    if (p.excluded) n++
  }
  for (const t of alt.tasks) {
    const o = base.tasks.get(t.key)
    if (o && (o.deadline ?? null) !== (t.deadline ?? null)) n++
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
