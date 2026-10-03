export type Mode = 'base' | 'compare'
export type Section = 'input' | 'plan'

/** The page for one plan: Base or Compare, on its Input or Plan step. */
export function planPath(id: string, mode: Mode, section: Section) {
  return `/scenarios/${id}${mode === 'compare' ? '/compare' : ''}${section === 'plan' ? '/plan' : ''}`
}
