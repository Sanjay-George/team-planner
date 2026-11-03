import type { Group, GroupLoad, SizeChange, SizeStep } from '../api'

/** A team's size over time in a plan, from day 0 on; one step for runs saved before sizes could change. */
export function sizeSteps(load: GroupLoad, startDate: string): SizeStep[] {
  return load.sizes?.length ? load.sizes : [{ from: startDate, fromDay: 0, size: load.capacity }]
}

/** The team size on working day {@code day}. */
export function sizeOnDay(load: GroupLoad, day: number): number {
  let size = load.sizes?.[0]?.size ?? load.capacity
  for (const s of load.sizes ?? []) if (s.fromDay <= day) size = s.size
  return size
}

/** The team size on {@code date} (ISO). */
export function sizeOnDate(load: GroupLoad, date: string): number {
  let size = load.sizes?.[0]?.size ?? load.capacity
  for (const s of load.sizes ?? []) if (s.from <= date) size = s.size
  return size
}

export function peakSize(load: GroupLoad): number {
  return Math.max(load.capacity, ...(load.sizes ?? []).map(s => s.size))
}

/** Person-days the team has from day 0 to {@code lastDay}, both included. */
export function teamDays(load: GroupLoad, lastDay: number): number {
  const steps = load.sizes?.length ? load.sizes : [{ fromDay: 0, size: load.capacity }]
  let sum = 0
  steps.forEach((s, i) => {
    const to = Math.min(lastDay, (steps[i + 1]?.fromDay ?? Infinity) - 1)
    if (to >= s.fromDay) sum += s.size * (to - s.fromDay + 1)
  })
  return sum
}

/** "3", or "2–4" for a team whose size changes: its smallest and largest. */
export function sizeRange(sizes: number[]): string {
  const lo = Math.min(...sizes), hi = Math.max(...sizes)
  return lo === hi ? String(lo) : `${lo}–${hi}`
}

/** Every size a team has in the inputs: at the start and from each change on. */
export const groupSizes = (g: Group) => [g.capacity, ...(g.changes ?? []).map(c => c.size)]

export function sameChanges(a: SizeChange[] | undefined, b: SizeChange[] | undefined): boolean {
  const x = a ?? [], y = b ?? []
  return x.length === y.length && x.every((c, i) => c.from === y[i].from && c.size === y[i].size)
}

/** How many people each of a team's changes adds (or, below 0, takes away), in date order. */
export function sizeDelta(g: Group): number[] {
  let prev = g.capacity
  return (g.changes ?? []).map(c => {
    const d = c.size - prev
    prev = c.size
    return d
  })
}
