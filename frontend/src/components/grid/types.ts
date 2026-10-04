/** 'check': a box that Space, Enter or a click ticks and unticks. */
export type CellType = 'text' | 'number' | 'select' | 'date' | 'color' | 'check' | 'custom'

export interface GridOption {
  label: string
  value: string | number
}

export interface GridColumn {
  key: string
  header: string
  type: CellType
  /** Label of a header spanning consecutive columns with the same group. */
  group?: string
  width?: number
  /** A select's choices, or a colour column's swatches (label: colour name, value: hex). */
  options?: GridOption[]
  help?: string
  sticky?: boolean
  /** Shown muted in empty cells, such as the default an empty cell stands for. Not copied. */
  empty?: string
}

/** 'section' rows are collapsible headings; a 'new' row is the "Add …" line at the end of a section. */
export interface GridRow {
  id: string
  kind: 'data' | 'section' | 'new'
  section?: string
  label?: string
  color?: string | null
  meta?: string
  /** Switched off, such as a task B leaves out: shown faded. */
  off?: boolean
}

export interface GridApi {
  focus(): void
  focusCell(rowId: string, col: string): void
  /** Folds (or unfolds) every section. */
  setAllCollapsed(on: boolean): void
}

/** Where moved rows go: before `beforeId`, or at the end of `section` when null. */
export interface MoveTarget {
  section?: string
  beforeId: string | null
}
