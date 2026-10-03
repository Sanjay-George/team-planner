import type { Group, ScenarioDoc, Task } from '../api'

/**
 * A plan seen from its scenario (an alternative with its own teams and their work). Rows are matched by key: the
 * scenario is a copy with new ids and the same keys; teams added in either one have keys of their own.
 */
export interface Baseline {
  groups: Map<string, Group>
  tasks: Map<string, Task>
  /** Team key of a team id in the plan. */
  groupKey: Map<string, string>
}

export function baseline(doc: ScenarioDoc): Baseline {
  return {
    groups: new Map(doc.groups.map(g => [g.key, g])),
    tasks: new Map(doc.tasks.map(t => [t.key, t])),
    groupKey: new Map(doc.groups.map(g => [g.id, g.key])),
  }
}

/** The plan's demand of a task on a team, both given by key; undefined when there is none. */
export function demandIn(base: Baseline, taskKey: string, groupKey: string) {
  const g = base.groups.get(groupKey)
  return g && base.tasks.get(taskKey)?.demands.find(d => d.groupId === g.id)
}

/** How many teams and task-team cells differ between the plan and its scenario. */
export function changeCount(plan: ScenarioDoc, scenario: ScenarioDoc): number {
  const base = baseline(plan)
  const keys = new Set(scenario.groups.map(g => g.key))
  let n = plan.groups.filter(g => !keys.has(g.key)).length
  for (const g of scenario.groups) {
    const o = base.groups.get(g.key)
    if (!o || o.name !== g.name || o.capacity !== g.capacity) n++
  }
  for (const t of scenario.tasks) {
    for (const g of scenario.groups) {
      if (!base.groups.has(g.key)) continue // counted with the team
      const d = t.demands.find(x => x.groupId === g.id)
      const o = demandIn(base, t.key, g.key)
      if (!d !== !o || (d && o && (d.effort !== o.effort || d.people !== o.people))) n++
    }
  }
  return n
}
