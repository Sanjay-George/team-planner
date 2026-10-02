import type { Group, Project, ScenarioDoc, Task } from '../api'
import { formatDate, formatNumber } from './format'

/**
 * Differences between a scenario and its what-if. Rows are matched by key: the what-if is a copy with new ids
 * and the same keys, and rows added in either one have keys of their own.
 */
export interface Baseline {
  doc: ScenarioDoc
  groups: Map<string, Group>
  projects: Map<string, Project>
  tasks: Map<string, Task>
  /** Key of any group, project or task id in this doc. */
  keyOf: Map<string, string>
}

export function baseline(doc: ScenarioDoc): Baseline {
  const keyOf = new Map<string, string>()
  for (const x of [...doc.groups, ...doc.projects, ...doc.tasks]) keyOf.set(x.id, x.key)
  return {
    doc,
    groups: new Map(doc.groups.map(g => [g.key, g])),
    projects: new Map(doc.projects.map(p => [p.key, p])),
    tasks: new Map(doc.tasks.map(t => [t.key, t])),
    keyOf,
  }
}

export interface Change {
  kind: 'scenario' | 'team' | 'project' | 'task'
  /** Name in the what-if, or in the original when removed. */
  name: string
  what: 'added' | 'removed' | 'changed'
  text: string
}

const num = (v: number | null | undefined) => (v === null || v === undefined ? 'none' : formatNumber(v))
const date = (v: string | null | undefined) => (v ? formatDate(v) : 'none')
const pct = (v: number | null) => (v === null ? 'default' : `${v}%`)
const people = (v: number) => `${formatNumber(v)} ${v === 1 ? 'person' : 'people'}`

/** Everything that differs from {@code base} in {@code other}, in reading order. Row order and colours are ignored. */
export function inputChanges(base: ScenarioDoc, other: ScenarioDoc): Change[] {
  const a = baseline(base), b = baseline(other)
  const out: Change[] = []
  const groupName = (bl: Baseline, id: string) => bl.doc.groups.find(g => g.id === id)?.name || 'Team'

  if (base.startDate !== other.startDate) {
    out.push({ kind: 'scenario', name: 'Plan start', what: 'changed', text: `${date(base.startDate)} → ${date(other.startDate)}` })
  }
  if (base.parallelPct !== other.parallelPct) {
    out.push({ kind: 'scenario', name: 'Default parallel share', what: 'changed', text: `${base.parallelPct}% → ${other.parallelPct}%` })
  }

  for (const g of other.groups) {
    const o = a.groups.get(g.key)
    if (!o) { out.push({ kind: 'team', name: g.name, what: 'added', text: `added, ${people(g.capacity)}` }); continue }
    const parts: string[] = []
    if (o.name !== g.name) parts.push(`renamed from "${o.name}"`)
    if (o.capacity !== g.capacity) parts.push(`${people(o.capacity)} → ${people(g.capacity)}`)
    if (parts.length) out.push({ kind: 'team', name: g.name, what: 'changed', text: parts.join(', ') })
  }
  for (const o of base.groups) {
    if (!b.groups.has(o.key)) out.push({ kind: 'team', name: o.name, what: 'removed', text: 'removed, with its work on every task' })
  }

  for (const p of other.projects) {
    const o = a.projects.get(p.key)
    if (!o) { out.push({ kind: 'project', name: p.name, what: 'added', text: `added, P${p.priority}` }); continue }
    const parts: string[] = []
    if (o.name !== p.name) parts.push(`renamed from "${o.name}"`)
    if (o.priority !== p.priority) parts.push(`priority P${o.priority} → P${p.priority}`)
    if (o.deadline !== p.deadline) parts.push(`deadline ${date(o.deadline)} → ${date(p.deadline)}`)
    if (o.earliestStart !== p.earliestStart) parts.push(`not before ${date(o.earliestStart)} → ${date(p.earliestStart)}`)
    if (parts.length) out.push({ kind: 'project', name: p.name, what: 'changed', text: parts.join(', ') })
  }
  for (const o of base.projects) {
    if (!b.projects.has(o.key)) out.push({ kind: 'project', name: o.name, what: 'removed', text: 'removed, with its tasks' })
  }

  const removedProjects = new Set(base.projects.filter(p => !b.projects.has(p.key)).map(p => p.id))
  for (const t of other.tasks) {
    const o = a.tasks.get(t.key)
    if (!o) { out.push({ kind: 'task', name: t.name, what: 'added', text: 'added' }); continue }
    const parts: string[] = []
    if (o.name !== t.name) parts.push(`renamed from "${o.name}"`)
    if (a.keyOf.get(o.projectId) !== b.keyOf.get(t.projectId)) {
      const from = base.projects.find(p => p.id === o.projectId)?.name
      const to = other.projects.find(p => p.id === t.projectId)?.name
      parts.push(`moved from ${from} to ${to}`)
    }
    // Demands, by team key.
    const teams = new Set([...o.demands.map(d => a.keyOf.get(d.groupId)!), ...t.demands.map(d => b.keyOf.get(d.groupId)!)])
    for (const key of teams) {
      const od = o.demands.find(d => a.keyOf.get(d.groupId) === key)
      const nd = t.demands.find(d => b.keyOf.get(d.groupId) === key)
      if (!b.groups.has(key) && od) continue // the whole team is gone; reported once above
      const team = nd ? groupName(b, nd.groupId) : groupName(a, od!.groupId)
      if (!od) parts.push(`${team} added: ${num(nd!.effort)} person-days, ${num(nd!.people)} people`)
      else if (!nd) parts.push(`${team} no longer involved`)
      else {
        if (od.effort !== nd.effort) parts.push(`${team} person-days ${num(od.effort)} → ${num(nd.effort)}`)
        if (od.people !== nd.people) parts.push(`${team} people ${num(od.people)} → ${num(nd.people)}`)
      }
    }
    const oDeps = new Set(o.dependsOn.map(id => a.keyOf.get(id)!))
    const nDeps = new Set(t.dependsOn.map(id => b.keyOf.get(id)!))
    const added = [...nDeps].filter(k => !oDeps.has(k)).map(k => b.tasks.get(k)?.name ?? '?')
    const dropped = [...oDeps].filter(k => !nDeps.has(k) && b.tasks.has(k)).map(k => a.tasks.get(k)?.name ?? '?')
    if (added.length) parts.push(`now waits for ${added.join(', ')}`)
    if (dropped.length) parts.push(`no longer waits for ${dropped.join(', ')}`)
    if (o.deadline !== t.deadline) parts.push(`deadline ${date(o.deadline)} → ${date(t.deadline)}`)
    if (o.parallelPct !== t.parallelPct) parts.push(`parallel ${pct(o.parallelPct)} → ${pct(t.parallelPct)}`)
    if (parts.length) out.push({ kind: 'task', name: t.name, what: 'changed', text: parts.join(', ') })
  }
  for (const o of base.tasks) {
    if (!b.tasks.has(o.key) && !removedProjects.has(o.projectId)) out.push({ kind: 'task', name: o.name, what: 'removed', text: 'removed' })
  }
  return out
}
