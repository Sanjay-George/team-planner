import type { ScenarioDoc, Task } from '../api'
import { isWhole } from './people'
import { hasTwoDecimalsAtMost } from './format'

/** Mirrors backend ScenarioValidator, but points at cells so the grid can mark them. */

export type Table = 'scenario' | 'groups' | 'projects' | 'tasks'

export interface Issue {
  table: Table
  rowId: string
  col: string
  where: string
  message: string
}

export const daysCol = (groupId: string) => `days:${groupId}`
export const peopleCol = (groupId: string) => `people:${groupId}`
export const PARALLEL_COL = 'parallel'
export const CHANGES_COL = 'changes'

const isPercent = (v: unknown) => typeof v === 'number' && Number.isInteger(v) && v >= 0 && v <= 100

export function issueKey(rowId: string, col: string) {
  return `${rowId}|${col}`
}

export function validate(doc: ScenarioDoc): Issue[] {
  const out: Issue[] = []
  const add = (table: Table, rowId: string, col: string, where: string, message: string) =>
    out.push({ table, rowId, col, where, message })

  if (!doc.name.trim()) add('scenario', doc.id, 'name', 'Plan', 'Give the plan a name.')
  if (!doc.startDate) add('scenario', doc.id, 'startDate', 'Plan', 'Pick the date the plan starts.')
  if (!isPercent(doc.parallelPct)) add('scenario', doc.id, 'parallelPct', 'Plan', 'The default parallel share must be a whole number from 0 to 100%.')
  doc.holidays.forEach((h, i) => {
    const where = h.name.trim() ? `Holiday "${h.name}"` : 'A holiday'
    const yearOn = h.from && `${Number(h.from.slice(0, 4)) + 1}${h.from.slice(4)}`
    if (!h.from || !h.to) add('scenario', doc.id, `holiday:${i}`, where, 'Pick its first and last day.')
    else if (h.to < h.from) add('scenario', doc.id, `holiday:${i}`, where, 'It ends before it starts.')
    else if (h.to > yearOn) add('scenario', doc.id, `holiday:${i}`, where, 'It can be at most a year long.')
  })

  const groups = new Map(doc.groups.map(g => [g.id, g]))
  for (const g of doc.groups) {
    const where = g.name.trim() ? `Team "${g.name}"` : 'A team'
    if (!g.name.trim()) add('groups', g.id, 'name', where, 'Give the team a name.')
    const c = g.capacity
    if (typeof c !== 'number' || Number.isNaN(c) || c < 0) add('groups', g.id, 'capacity', where, 'Team size must be 0 or more.')
    else if (!isWhole(c)) add('groups', g.id, 'capacity', where, 'Use whole people.')
    const dates = new Set<string>()
    for (const ch of g.changes ?? []) {
      if (!ch.from) add('groups', g.id, CHANGES_COL, where, 'Pick a date for each size change.')
      else if (dates.has(ch.from)) add('groups', g.id, CHANGES_COL, where, 'Two size changes on the same day.')
      else dates.add(ch.from)
      if (typeof ch.size !== 'number' || Number.isNaN(ch.size) || ch.size < 0 || !isWhole(ch.size)) {
        add('groups', g.id, CHANGES_COL, where, 'Each size must be 0 or more whole people.')
      }
    }
  }

  for (const p of doc.projects) {
    const where = p.name.trim() ? `Project "${p.name}"` : 'A project'
    if (!p.name.trim()) add('projects', p.id, 'name', where, 'Give the project a name.')
    if (!(p.priority >= 1 && p.priority <= 5)) add('projects', p.id, 'priority', where, 'Pick a priority from P1 to P5.')
  }

  for (const t of doc.tasks) {
    const where = t.name.trim() ? `Task "${t.name}"` : 'A task'
    if (!t.name.trim()) add('tasks', t.id, 'name', where, 'Give the task a name.')
    if (t.parallelPct !== null && !isPercent(t.parallelPct)) {
      add('tasks', t.id, PARALLEL_COL, where, 'Parallel share must be a whole number from 0 to 100%, or empty for the default.')
    }
    for (const d of t.demands) {
      const g = groups.get(d.groupId)
      if (!g) continue
      const w = `${where}, ${g.name || 'team'}`
      if (typeof d.effort !== 'number' || Number.isNaN(d.effort) || d.effort < 0) {
        add('tasks', t.id, daysCol(g.id), w, 'Person-days must be 0 or more.')
      } else if (!hasTwoDecimalsAtMost(d.effort)) {
        add('tasks', t.id, daysCol(g.id), w, 'Use at most 2 decimals.')
      }
      if (typeof d.people !== 'number' || Number.isNaN(d.people) || d.people < 1) {
        add('tasks', t.id, peopleCol(g.id), w, 'Max people must be 1 or more.')
      } else if (!isWhole(d.people)) {
        add('tasks', t.id, peopleCol(g.id), w, 'Use whole people.')
      }
    }
  }

  const cycle = findCycle(doc.tasks)
  if (cycle.length) {
    const names = cycle.map(id => doc.tasks.find(t => t.id === id)?.name || '?')
    add('tasks', cycle[0], 'deps', `Task "${names[0]}"`, `Waits for itself: ${[...names, names[0]].join(' → ')}.`)
  }
  return out
}

/** Task ids along one "waits for" cycle, or empty. */
export function findCycle(tasks: Task[]): string[] {
  const byId = new Map(tasks.map(t => [t.id, t]))
  const state = new Map<string, 1 | 2>()
  const stack: string[] = []
  const visit = (id: string): string[] | null => {
    const s = state.get(id)
    if (s === 1) return stack.slice(stack.indexOf(id))
    if (s === 2) return null
    state.set(id, 1)
    stack.push(id)
    for (const dep of byId.get(id)?.dependsOn ?? []) {
      if (!byId.has(dep)) continue
      const c = visit(dep)
      if (c) return c
    }
    stack.pop()
    state.set(id, 2)
    return null
  }
  for (const t of tasks) {
    const c = visit(t.id)
    if (c) return c
  }
  return []
}

/** Tasks that (transitively) wait for {@code taskId}; picking one of them as a prerequisite would close a loop. */
export function dependentsOf(tasks: Task[], taskId: string): Set<string> {
  const waitsFor = new Map<string, string[]>()
  for (const t of tasks) {
    for (const dep of t.dependsOn) {
      if (!waitsFor.has(dep)) waitsFor.set(dep, [])
      waitsFor.get(dep)!.push(t.id)
    }
  }
  const out = new Set<string>()
  const queue = [taskId]
  while (queue.length) {
    for (const next of waitsFor.get(queue.pop()!) ?? []) {
      if (!out.has(next)) {
        out.add(next)
        queue.push(next)
      }
    }
  }
  return out
}
