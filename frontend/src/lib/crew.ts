/**
 * Fixed crews and the parallel share; mirrors the backend's ProblemBuilder.duration exactly (integer arithmetic).
 * Person-days are what one person alone would need. With more people, only the parallel share of the work is split
 * between them (Amdahl's law), so bigger crews finish sooner but use more of the team's time.
 */

/** Individuals in a crew: ½ is one person at 50%, 1½ is two people. */
export const heads = (people: number) => Math.ceil(Math.round(people * 100) / 100)

/** Working days a crew needs for its part, rounded up; 0 when there is no work. */
export function crewDays(effort: number, people: number, parallelPct: number): number {
  const e = Math.round(effort * 100), c = Math.round(people * 100)
  if (!(e > 0)) return 0
  if (!(c > 0)) return Infinity
  const h = Math.ceil(c / 100)
  const num = e * (parallelPct + h * (100 - parallelPct))
  const den = c * 100
  return Math.ceil(num / den)
}

/** Whole or half people: 0.5, 1, 1.5, … */
export const isHalfStep = (v: number) => Math.abs(v * 2 - Math.round(v * 2)) < 1e-9

export const DEFAULT_PARALLEL_PCT = 80

export const PARALLEL_HELP = "How much of a task's work can be split between people, unless the task sets its own "
  + '(Parallel % column). At 100%, two people take half the time; at 80%, 20 person-days with 2 people take 12 days.'
