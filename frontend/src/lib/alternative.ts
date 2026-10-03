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

/** How many values differ between A and B: teams, task-team cells, project priority and dates, task deadlines. */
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
  }
  for (const t of alt.tasks) {
    const o = base.tasks.get(t.key)
    if (o && (o.deadline ?? null) !== (t.deadline ?? null)) n++
    for (const g of alt.groups) {
      if (!base.groups.has(g.key)) continue // counted with the team
      const d = t.demands.find(x => x.groupId === g.id)
      const od = demandIn(base, t.key, g.key)
      if (!d !== !od || (d && od && (d.effort !== od.effort || d.people !== od.people))) n++
    }
  }
  return n
}
