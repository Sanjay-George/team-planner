/** Base, a scenario by its number (1 to 3), or the Overview of all of them. */
export type View = 'base' | 'overview' | number
export type Section = 'input' | 'plan'

/** The page for one plan: Base or a scenario on its Setup or Schedule step, or the Overview (which has no steps). */
export function planPath(id: string, view: View, section: Section = 'input') {
  if (view === 'overview') return `/scenarios/${id}/overview`
  return `/scenarios/${id}${view === 'base' ? '' : `/${view}`}${section === 'plan' ? '/plan' : ''}`
}
