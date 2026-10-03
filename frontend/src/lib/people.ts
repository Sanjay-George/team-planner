/**
 * People on a task and the parallel share; mirrors the backend's SimModel.rate. Person-days are what one person alone
 * would need. With more people, only the parallel share of the work is split between them (Amdahl's law), so more
 * people finish sooner but use more of the team's time.
 */

/** Working days {@code people} need for {@code effort} person-days with a steady number of people, rounded up; 0 without work. */
export function taskDays(effort: number, people: number, parallelPct: number): number {
  const e = Math.round(effort * 100), c = Math.round(people)
  if (!(e > 0)) return 0
  if (!(c > 0)) return Infinity
  return Math.ceil((e * (parallelPct + c * (100 - parallelPct))) / (c * 100 * 100))
}

export const isWhole = (v: number) => Number.isInteger(v)

export const DEFAULT_PARALLEL_PCT = 80

export const PARALLEL_HELP = "How much of a task's work can be split between people, unless the task sets its own "
  + '(Parallel % column). At 100%, two people take half the time; at 80%, 20 person-days with 2 people take 12 days.'
