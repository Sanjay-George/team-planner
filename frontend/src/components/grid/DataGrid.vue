<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import ContextMenu from 'primevue/contextmenu'
import Listbox from 'primevue/listbox'
import type { MenuItem } from 'primevue/menuitem'
import Popover from 'primevue/popover'
import TieredMenu from 'primevue/tieredmenu'
import { useToast } from 'primevue/usetoast'
import { formatDate, formatNumber, parseDate, parseNumber, parseTsv, toTsv } from '../../lib/format'
import type { GridApi, GridColumn, GridRow, MoveTarget } from './types'

/**
 * Spreadsheet-like grid. Keys: arrows (Shift extends, Ctrl/Cmd jumps), Tab, Enter or F2 to edit, typing replaces,
 * Delete clears, Ctrl/Cmd+D fills down, Ctrl/Cmd+C/X/V copy/cut/paste (Excel-compatible), Ctrl/Cmd+Delete removes rows,
 * Alt+Up/Down moves rows. Rows can also be dragged by their grip, and have a menu (button or right-click).
 */
const props = defineProps<{
  label: string
  columns: GridColumn[]
  rows: GridRow[]
  get: (row: GridRow, col: GridColumn) => unknown
  set: (row: GridRow, col: GridColumn, value: unknown) => void
  readonly?: (row: GridRow, col: GridColumn) => boolean
  /** Read-only cells that wait for another one, such as max people before there are person-days: no shading. */
  idle?: (row: GridRow, col: GridColumn) => boolean
  error?: (row: GridRow, col: GridColumn) => string | undefined
  /** Tooltip for a cell without an error. */
  hint?: (row: GridRow, col: GridColumn) => string | undefined
  /** Marks a cell that differs from a baseline (a scenario from its plan); the text is shown on hover. */
  changed?: (row: GridRow, col: GridColumn) => string | undefined
  /** In a changed cell, the value it had before, shown crossed out in front of the new one. */
  base?: (row: GridRow, col: GridColumn) => string | undefined
  /** Puts a changed cell back to its baseline value; columns with changed cells then get a reset button. */
  reset?: (row: GridRow, col: GridColumn) => void
  /** Clipboard text for 'custom' columns. */
  copyText?: (row: GridRow, col: GridColumn) => string
  /** Creates a row from a 'new' row with the typed name; returns the new row id. */
  create?: (row: GridRow, name: string) => string | undefined
  remove?: (rows: GridRow[]) => void
  move?: (rows: GridRow[], target: MoveTarget) => void
  /** Extra row-menu entries, such as "Move to project". */
  rowActions?: (rows: GridRow[]) => MenuItem[]
  newPlaceholder?: string
  maxHeight?: string
}>()

const emit = defineEmits<{ editCustom: [row: GridRow, col: GridColumn, el: HTMLElement] }>()

const toast = useToast()
const root = ref<HTMLElement>()
const editorEl = ref<HTMLInputElement>()
// The editor sits inside v-for, so a plain template ref would collect an array.
function setEditor(el: unknown) {
  editorEl.value = (el as HTMLInputElement | null) ?? undefined
}
const collapsed = ref(new Set<string>())

const visibleRows = computed(() =>
  props.rows.filter(r => r.kind === 'section' || !r.section || !collapsed.value.has(r.section)))
const navRows = computed(() => visibleRows.value.filter(r => r.kind !== 'section'))

const activeRow = ref('')
const activeCol = ref('')
const anchorRow = ref('')
const anchorCol = ref('')

interface Editing { rowId: string; colKey: string; value: string; typed: boolean; invalid: boolean }
const editing = ref<Editing | null>(null)

function rowIndex(id: string) {
  const i = navRows.value.findIndex(r => r.id === id)
  return i < 0 ? 0 : i
}
function colIndex(key: string) {
  const i = props.columns.findIndex(c => c.key === key)
  return i < 0 ? 0 : i
}

const rect = computed(() => {
  const a = rowIndex(anchorRow.value), b = rowIndex(activeRow.value)
  const c = colIndex(anchorCol.value), d = colIndex(activeCol.value)
  return { r1: Math.min(a, b), r2: Math.max(a, b), c1: Math.min(c, d), c2: Math.max(c, d) }
})

// Keep the active cell on something that exists after rows or columns change.
const rowIndexBefore = ref(0)
watch([navRows, () => props.columns], () => {
  if (!navRows.value.some(r => r.id === activeRow.value)) {
    const r = navRows.value[Math.min(rowIndexBefore.value, navRows.value.length - 1)]
    activeRow.value = anchorRow.value = r?.id ?? ''
  }
  if (!props.columns.some(c => c.key === activeCol.value)) {
    activeCol.value = anchorCol.value = props.columns[0]?.key ?? ''
  }
}, { immediate: true })
watch(activeRow, id => {
  const i = navRows.value.findIndex(r => r.id === id)
  if (i >= 0) rowIndexBefore.value = i
})

const groupHeaders = computed(() => {
  const out: { label: string; span: number; col?: GridColumn }[] = []
  for (const c of props.columns) {
    const last = out[out.length - 1]
    if (c.group && last && !last.col && last.label === c.group) last.span++
    else out.push(c.group ? { label: c.group, span: 1 } : { label: c.header, span: 1, col: c })
  }
  return out
})
const hasGroups = computed(() => props.columns.some(c => c.group))

/** Sticky columns stick side by side: each one's left edge is the width of the sticky columns before it. */
const stickyLeft = computed(() => {
  const out = new Map<string, number>()
  let left = 0
  for (const c of props.columns) {
    if (!c.sticky) continue
    out.set(c.key, left)
    left += c.width ?? 0
  }
  return out
})
const stickyStyle = (col?: GridColumn) => (col?.sticky ? { left: `${stickyLeft.value.get(col.key)}px` } : undefined)

function isReadonly(row: GridRow, col: GridColumn, ci: number) {
  if (row.kind === 'new') return ci !== 0
  return props.readonly?.(row, col) ?? false
}

function cellClass(row: GridRow, ci: number) {
  const col = props.columns[ci]
  const ri = navRows.value.indexOf(row)
  const { r1, r2, c1, c2 } = rect.value
  return {
    'dg-active': row.id === activeRow.value && col.key === activeCol.value,
    'dg-selected': ri >= r1 && ri <= r2 && ci >= c1 && ci <= c2 && (r1 !== r2 || c1 !== c2),
    'dg-readonly': isReadonly(row, col, ci),
    'dg-idle': row.kind === 'data' && !!props.idle?.(row, col),
    'dg-error': row.kind !== 'new' && !!props.error?.(row, col),
    'dg-changed': row.kind === 'data' && !!props.changed?.(row, col),
    'dg-num': col.type === 'number',
    'dg-center': col.type === 'check',
    'dg-sticky': col.sticky,
    'dg-has-grip': ci === 0 && !!props.move,
  }
}

const wasOf = (row: GridRow, col: GridColumn) => (row.kind === 'data' ? props.base?.(row, col) : undefined)

/** The rows shown (collapsed ones too) whose cell in a column is changed. */
const changedRows = (col: GridColumn) =>
  props.changed ? props.rows.filter(r => r.kind === 'data' && props.changed!(r, col)) : []
const resettable = computed(() =>
  new Set(props.reset ? props.columns.filter(c => changedRows(c).length).map(c => c.key) : []))

function resetColumn(col: GridColumn) {
  if (editing.value) commitEdit('none', true)
  changedRows(col).forEach(r => props.reset!(r, col))
  focusRoot()
}

function tipOf(row: GridRow, col: GridColumn) {
  const parts = [props.changed?.(row, col), props.hint?.(row, col)].filter(Boolean)
  return parts.length ? parts.join('\n') : undefined
}

function display(row: GridRow, col: GridColumn): string {
  const v = props.get(row, col)
  switch (col.type) {
    case 'number': return formatNumber(v as number | null)
    case 'date': return formatDate(v as string | null)
    case 'select': return col.options?.find(o => o.value === v)?.label ?? ''
    case 'check': return v ? 'TRUE' : 'FALSE'
    default: return v == null ? '' : String(v)
  }
}

function toggle(row: GridRow, col: GridColumn) {
  props.set(row, col, !props.get(row, col))
}

function clipboardText(row: GridRow, col: GridColumn): string {
  if (row.kind === 'new') return ''
  if (col.type === 'custom') return props.copyText?.(row, col) ?? ''
  if (col.type === 'date') return (props.get(row, col) as string | null) ?? ''
  return display(row, col)
}

function cellEl(rowId: string, colKey: string) {
  return root.value?.querySelector<HTMLElement>(`td[data-row="${CSS.escape(rowId)}"][data-col="${CSS.escape(colKey)}"]`)
}

function scrollToActive() {
  nextTick(() => cellEl(activeRow.value, activeCol.value)?.scrollIntoView({ block: 'nearest', inline: 'nearest' }))
}

function focusRoot() {
  root.value?.focus({ preventScroll: true })
}

function setActive(ri: number, ci: number, extend: boolean) {
  const row = navRows.value[Math.max(0, Math.min(ri, navRows.value.length - 1))]
  const col = props.columns[Math.max(0, Math.min(ci, props.columns.length - 1))]
  if (!row || !col) return
  activeRow.value = row.id
  activeCol.value = col.key
  if (!extend) {
    anchorRow.value = row.id
    anchorCol.value = col.key
  }
  scrollToActive()
}

function move(dr: number, dc: number, extend = false, jump = false, wrap = false) {
  let ri = rowIndex(activeRow.value), ci = colIndex(activeCol.value)
  const lastR = navRows.value.length - 1, lastC = props.columns.length - 1
  if (jump) {
    if (dr) ri = dr < 0 ? 0 : lastR
    if (dc) ci = dc < 0 ? 0 : lastC
  } else {
    ri += dr
    ci += dc
    if (wrap && ci > lastC && ri < lastR) { ci = 0; ri++ }
    if (wrap && ci < 0 && ri > 0) { ci = lastC; ri-- }
  }
  setActive(ri, ci, extend)
}

// ---- Editing ----

const selectPop = ref<InstanceType<typeof Popover>>()
const selectFor = ref<{ row: GridRow; col: GridColumn } | null>(null)

function editText(col: GridColumn, v: unknown) {
  if (col.type === 'number') return formatNumber(v as number | null)
  return v == null ? '' : String(v)
}

function startEdit(typed?: string) {
  const row = navRows.value[rowIndex(activeRow.value)]
  const ci = colIndex(activeCol.value)
  const col = props.columns[ci]
  if (!row || !col || isReadonly(row, col, ci)) return
  const el = cellEl(row.id, col.key)
  if (col.type === 'custom') {
    if (el) emit('editCustom', row, col, el)
    return
  }
  if (col.type === 'check') {
    toggle(row, col)
    return
  }
  if (col.type === 'select') {
    selectFor.value = { row, col }
    if (el) selectPop.value?.show({ currentTarget: el } as unknown as Event, el)
    return
  }
  if (col.type === 'color') {
    colorFor.value = { row, col }
    if (el) colorPop.value?.show({ currentTarget: el } as unknown as Event, el)
    return
  }
  const value = typed !== undefined && col.type !== 'date' ? typed : editText(col, props.get(row, col))
  editing.value = { rowId: row.id, colKey: col.key, value, typed: typed !== undefined, invalid: false }
  nextTick(() => {
    const input = editorEl.value
    if (!input) return
    input.focus({ preventScroll: true })
    if (typed === undefined && col.type !== 'date') {
      input.select()
    }
  })
}

type Move = 'down' | 'up' | 'right' | 'left' | 'none'

function commitEdit(dir: Move, fromBlur = false) {
  const ed = editing.value
  if (!ed) return
  const row = props.rows.find(r => r.id === ed.rowId)
  const col = props.columns.find(c => c.key === ed.colKey)
  if (!row || !col) {
    editing.value = null
    return
  }
  if (row.kind === 'new') {
    editing.value = null
    const name = ed.value.trim()
    if (name && props.create) {
      const id = props.create(row, name)
      if (id && dir === 'right') {
        nextTick(() => {
          activeRow.value = anchorRow.value = id
          activeCol.value = anchorCol.value = props.columns[1]?.key ?? props.columns[0].key
          scrollToActive()
        })
      }
    }
    if (!fromBlur) focusRoot()
    return
  }
  let value: unknown = ed.value
  if (col.type === 'number') {
    const n = parseNumber(ed.value)
    if (Number.isNaN(n)) {
      if (fromBlur) {
        editing.value = null
      } else {
        ed.invalid = true
      }
      return
    }
    value = n
  } else if (col.type === 'date') {
    value = ed.value || null
  }
  editing.value = null
  if (value !== props.get(row, col)) props.set(row, col, value)
  if (dir === 'down') move(1, 0)
  else if (dir === 'up') move(-1, 0)
  else if (dir === 'right') move(0, 1, false, false, true)
  else if (dir === 'left') move(0, -1, false, false, true)
  if (!fromBlur) focusRoot()
}

function cancelEdit() {
  editing.value = null
  focusRoot()
}

function onEditorKey(e: KeyboardEvent) {
  const ed = editing.value
  if (!ed) return
  const col = props.columns.find(c => c.key === ed.colKey)
  if (e.key === 'Enter') { e.preventDefault(); commitEdit(e.shiftKey ? 'up' : 'down') }
  else if (e.key === 'Tab') { e.preventDefault(); commitEdit(e.shiftKey ? 'left' : 'right') }
  else if (e.key === 'Escape') { e.preventDefault(); cancelEdit() }
  else if (ed.typed && col?.type !== 'date' && (e.key === 'ArrowUp' || e.key === 'ArrowDown')) {
    e.preventDefault()
    commitEdit(e.key === 'ArrowUp' ? 'up' : 'down')
  } else ed.invalid = false
}

function onSelectPick(value: unknown) {
  const s = selectFor.value
  if (s && value !== null && value !== undefined && value !== props.get(s.row, s.col)) props.set(s.row, s.col, value)
  selectPop.value?.hide()
}

function onSelectShow() {
  nextTick(() => document.querySelector<HTMLElement>('.dg-select-pop .p-listbox-list-container [tabindex], .dg-select-pop [role="listbox"]')?.focus({ preventScroll: true }))
}

function onSelectHide() {
  selectFor.value = null
  focusRoot()
}

// Colour cells pick from the column's swatches: arrows move, Enter or Space picks, Esc closes.
const colorPop = ref<InstanceType<typeof Popover>>()
const colorFor = ref<{ row: GridRow; col: GridColumn } | null>(null)
const SWATCH_COLS = 10
const swatchEls = () => [...document.querySelectorAll<HTMLElement>('.dg-color-pop .dg-swatch-btn')]

function onColorPick(value: unknown) {
  const s = colorFor.value
  if (s && value !== props.get(s.row, s.col)) props.set(s.row, s.col, value)
  colorPop.value?.hide()
}

function onColorShow() {
  nextTick(() => {
    const els = swatchEls()
    ;(els.find(b => b.getAttribute('aria-checked') === 'true') ?? els[0])?.focus({ preventScroll: true })
  })
}

function onColorHide() {
  colorFor.value = null
  focusRoot()
}

function onSwatchKey(e: KeyboardEvent) {
  const step = { ArrowRight: 1, ArrowLeft: -1, ArrowDown: SWATCH_COLS, ArrowUp: -SWATCH_COLS }[e.key]
  if (!step) return
  e.preventDefault()
  const els = swatchEls()
  const i = els.indexOf(document.activeElement as HTMLElement)
  els[Math.min(els.length - 1, Math.max(0, i + step))]?.focus()
}

/** A typed character on a select cell picks the first option starting with it ("2" picks P2). */
function pickByChar(row: GridRow, col: GridColumn, ch: string) {
  const c = ch.toLowerCase()
  const opt = col.options?.find(o => o.label.toLowerCase().startsWith(c) || String(o.value).toLowerCase().startsWith(c))
    ?? col.options?.find(o => o.label.toLowerCase().includes(c))
  if (opt) props.set(row, col, opt.value)
}

// ---- Range operations ----

function cellsInRect(fn: (row: GridRow, col: GridColumn, ci: number) => void) {
  const { r1, r2, c1, c2 } = rect.value
  for (let r = r1; r <= r2; r++) {
    for (let c = c1; c <= c2; c++) fn(navRows.value[r], props.columns[c], c)
  }
}

function clearRect() {
  cellsInRect((row, col, ci) => {
    if (!isReadonly(row, col, ci) && col.type !== 'select' && col.type !== 'check' && props.get(row, col) != null) props.set(row, col, null)
  })
}

function fillDown() {
  const { r1, r2, c1, c2 } = rect.value
  const from = r1 === r2 ? r1 - 1 : r1
  const to = r1 === r2 ? r1 : r2
  if (from < 0) return
  const source = navRows.value[from]
  if (source.kind !== 'data') return
  for (let c = c1; c <= c2; c++) {
    const col = props.columns[c]
    const v = props.get(source, col)
    for (let r = from + 1; r <= to; r++) {
      const row = navRows.value[r]
      if (row.kind === 'data' && !isReadonly(row, col, c)) props.set(row, col, Array.isArray(v) ? [...v] : v)
    }
  }
}

function removeRows() {
  if (!props.remove) return
  const { r1, r2 } = rect.value
  const rows = navRows.value.slice(r1, r2 + 1).filter(r => r.kind === 'data')
  if (rows.length) props.remove(rows)
}

function onCopy(e: ClipboardEvent, cut = false) {
  if (e.target !== root.value) return
  e.preventDefault()
  const { r1, r2, c1, c2 } = rect.value
  const out: string[][] = []
  for (let r = r1; r <= r2; r++) {
    const line: string[] = []
    for (let c = c1; c <= c2; c++) line.push(clipboardText(navRows.value[r], props.columns[c]))
    out.push(line)
  }
  e.clipboardData?.setData('text/plain', toTsv(out))
  if (cut) clearRect()
}

/** Converts pasted text for a column; undefined when it doesn't fit. */
function parseFor(col: GridColumn, text: string): unknown {
  switch (col.type) {
    case 'number': {
      const n = parseNumber(text)
      return Number.isNaN(n) ? undefined : n
    }
    case 'date': return parseDate(text)
    case 'select': {
      const t = text.trim().toLowerCase()
      return col.options?.find(o => o.label.toLowerCase() === t || String(o.value).toLowerCase() === t)?.value
    }
    case 'color': {
      const m = /^#?([0-9a-f]{6})$/i.exec(text.trim())
      return m ? `#${m[1].toLowerCase()}` : undefined
    }
    case 'check': {
      const t = text.trim().toLowerCase()
      return ['true', 'yes', 'x', '1'].includes(t) ? true : ['false', 'no', '0'].includes(t) ? false : undefined
    }
    case 'custom': return undefined
    default: return text.trim()
  }
}

function onPaste(e: ClipboardEvent) {
  if (e.target !== root.value) return
  e.preventDefault()
  pasteText(e.clipboardData?.getData('text/plain') ?? '')
}

/** Multi-cell text pasted into a cell editor goes to the grid instead, starting at that cell. */
function onEditorPaste(e: ClipboardEvent) {
  const text = e.clipboardData?.getData('text/plain') ?? ''
  if (!/[\t\n]/.test(text.replace(/\r?\n$/, ''))) return
  e.preventDefault()
  editing.value = null
  focusRoot()
  pasteText(text)
}

function pasteText(text: string) {
  const data = parseTsv(text)
  if (!data.length || (data.length === 1 && data[0].length === 1 && data[0][0] === '')) return
  const { r1, c1 } = rect.value
  let pasted = 0, skipped = 0
  const put = (row: GridRow, ci: number, text: string) => {
    const col = props.columns[ci]
    if (!col || isReadonly(row, col, ci)) { if (text !== '') skipped++; return }
    const v = parseFor(col, text)
    if (v === undefined) { if (text !== '') skipped++; return }
    props.set(row, col, v)
    pasted++
  }

  const start = navRows.value[r1]
  if (start?.kind === 'new' && c1 === 0 && props.create) {
    // Pasting onto "Add …" creates one row per line.
    for (const line of data) {
      const name = line[0]?.trim()
      if (!name) continue
      const id = props.create(start, name)
      pasted++
      // props.rows only catches up on the next render, so address the new row directly.
      if (id) line.slice(1).forEach((text, i) => put({ id, kind: 'data', section: start.section }, i + 1, text))
    }
  } else if (data.length === 1 && data[0].length === 1) {
    // One value fills the whole selection.
    cellsInRect((row, _col, ci) => { if (row.kind === 'data') put(row, ci, data[0][0]) })
  } else {
    data.forEach((line, dr) => {
      const row = navRows.value[r1 + dr]
      if (!row || row.kind !== 'data') { skipped += line.filter(t => t !== '').length; return }
      line.forEach((text, dc) => {
        if (c1 + dc < props.columns.length) put(row, c1 + dc, text)
        else if (text !== '') skipped++
      })
    })
  }
  if (skipped) {
    toast.add({
      severity: 'warn', life: 5000, summary: `Pasted ${pasted} cell${pasted === 1 ? '' : 's'}`,
      detail: `${skipped} value${skipped === 1 ? '' : 's'} didn't fit (for example text in a number column) and ${skipped === 1 ? 'was' : 'were'} skipped.`,
    })
  }
}

// ---- Moving rows ----

const hasRowMenu = computed(() => !!(props.remove || props.move || props.rowActions))

/** Data rows of one section, in order. */
function sectionRows(section: string | undefined) {
  return props.rows.filter(r => r.kind === 'data' && r.section === section)
}

/** The selected data rows when {@code row} is part of the selection, otherwise just {@code row}. */
function rowsFor(row: GridRow): GridRow[] {
  const { r1, r2 } = rect.value
  const ri = navRows.value.indexOf(row)
  if (ri >= r1 && ri <= r2) {
    const sel = navRows.value.slice(r1, r2 + 1).filter(r => r.kind === 'data')
    if (sel.length) return sel
  }
  return [row]
}

/** Inserts {@code moving} at index {@code at} of {@code section}'s rows. */
function moveTo(moving: GridRow[], section: string | undefined, at: number) {
  if (!props.move || !moving.length) return
  const ids = new Set(moving.map(r => r.id))
  const before = sectionRows(section).slice(at).find(r => !ids.has(r.id))
  props.move(moving, { section, beforeId: before?.id ?? null })
}

/** Moves rows one step up or down within their section. */
function moveBy(rows: GridRow[], dir: -1 | 1) {
  const section = rows[0]?.section
  const moving = rows.filter(r => r.section === section)
  const list = sectionRows(section)
  const idx = moving.map(r => list.findIndex(x => x.id === r.id)).filter(i => i >= 0)
  if (!idx.length) return
  const first = Math.min(...idx), last = Math.max(...idx)
  if (dir < 0 && first > 0) moveTo(moving, section, first - 1)
  else if (dir > 0 && last < list.length - 1) moveTo(moving, section, last + 2)
}

const dragRows = ref<GridRow[] | null>(null)
const dropHint = ref<{ rowId: string; pos: 'before' | 'after' } | null>(null)

function onDragStart(e: DragEvent, row: GridRow) {
  const rows = rowsFor(row)
  dragRows.value = rows
  e.dataTransfer?.setData('text/plain', rows.map(r => r.id).join('\n'))
  if (e.dataTransfer) e.dataTransfer.effectAllowed = 'move'
  const tr = (e.target as HTMLElement).closest('tr')
  if (tr && e.dataTransfer) e.dataTransfer.setDragImage(tr, 12, 16)
}

function onDragOver(e: DragEvent, row: GridRow) {
  if (!dragRows.value) return
  e.preventDefault()
  if (e.dataTransfer) e.dataTransfer.dropEffect = 'move'
  if (row.kind === 'data') {
    const box = (e.currentTarget as HTMLElement).getBoundingClientRect()
    dropHint.value = { rowId: row.id, pos: e.clientY < box.top + box.height / 2 ? 'before' : 'after' }
  } else {
    dropHint.value = { rowId: row.id, pos: row.kind === 'section' ? 'after' : 'before' }
  }
}

function onDrop(e: DragEvent, row: GridRow) {
  e.preventDefault()
  const moving = dragRows.value
  const hint = dropHint.value
  onDragEnd()
  if (!moving || !hint) return
  if (row.kind === 'section') {
    if (collapsed.value.has(row.id)) toggleSection(row.id)
    moveTo(moving, row.id, 0)
  } else if (row.kind === 'new') {
    moveTo(moving, row.section, Number.MAX_SAFE_INTEGER)
  } else {
    const list = sectionRows(row.section)
    const i = list.findIndex(r => r.id === row.id)
    moveTo(moving, row.section, hint.pos === 'before' ? i : i + 1)
  }
  focusRoot()
}

function onDragEnd() {
  dragRows.value = null
  dropHint.value = null
}

const rowMenu = ref<InstanceType<typeof TieredMenu>>()
const rowContext = ref<InstanceType<typeof ContextMenu>>()
const menuItems = ref<MenuItem[]>([])

function buildMenu(row: GridRow) {
  const rows = rowsFor(row)
  if (rows.length === 1) setActive(navRows.value.indexOf(row), colIndex(activeCol.value), false)
  const n = rows.length
  const items: MenuItem[] = []
  if (props.move) {
    items.push(
      { label: 'Move up', icon: 'pi pi-arrow-up', command: () => moveBy(rows, -1) },
      { label: 'Move down', icon: 'pi pi-arrow-down', command: () => moveBy(rows, 1) },
    )
  }
  items.push(...(props.rowActions?.(rows) ?? []))
  if (props.remove) {
    if (items.length) items.push({ separator: true })
    items.push({ label: n === 1 ? 'Remove' : `Remove ${n} rows`, icon: 'pi pi-trash', class: 'danger', command: () => props.remove!(rows) })
  }
  menuItems.value = items
}

function openRowMenu(e: MouseEvent, row: GridRow) {
  buildMenu(row)
  rowMenu.value?.toggle(e)
}

function openContextMenu(e: MouseEvent, row: GridRow) {
  if (!hasRowMenu.value || row.kind !== 'data') return
  if (editing.value) commitEdit('none', true)
  buildMenu(row)
  rowContext.value?.show(e)
}

// ---- Keyboard and mouse ----

function onKey(e: KeyboardEvent) {
  if (e.target !== root.value || editing.value) return
  const mod = e.metaKey || e.ctrlKey
  const row = navRows.value[rowIndex(activeRow.value)]
  const ci = colIndex(activeCol.value)
  const col = props.columns[ci]
  if (e.altKey && (e.key === 'ArrowUp' || e.key === 'ArrowDown') && row?.kind === 'data' && props.move) {
    e.preventDefault()
    moveBy(rowsFor(row), e.key === 'ArrowUp' ? -1 : 1)
    return
  }
  switch (e.key) {
    case 'ArrowUp': e.preventDefault(); move(-1, 0, e.shiftKey, mod); return
    case 'ArrowDown': e.preventDefault(); move(1, 0, e.shiftKey, mod); return
    case 'ArrowLeft': e.preventDefault(); move(0, -1, e.shiftKey, mod); return
    case 'ArrowRight': e.preventDefault(); move(0, 1, e.shiftKey, mod); return
    case 'Home': e.preventDefault(); move(mod ? -1 : 0, -1, e.shiftKey, true); return
    case 'End': e.preventDefault(); move(mod ? 1 : 0, 1, e.shiftKey, true); return
    case 'Tab': e.preventDefault(); move(0, e.shiftKey ? -1 : 1, false, false, true); return
    case 'Enter':
    case 'F2': e.preventDefault(); startEdit(); return
    case 'Escape': anchorRow.value = activeRow.value; anchorCol.value = activeCol.value; return
    case 'Delete':
    case 'Backspace':
      e.preventDefault()
      if (mod) removeRows()
      else clearRect()
      return
  }
  if (mod && e.key.toLowerCase() === 'd') { e.preventDefault(); fillDown(); return }
  if (mod && e.key.toLowerCase() === 'a') {
    e.preventDefault()
    setActive(0, 0, false)
    setActive(navRows.value.length - 1, props.columns.length - 1, true)
    return
  }
  if (!mod && !e.altKey && e.key.length === 1 && row && col && !isReadonly(row, col, ci)) {
    e.preventDefault()
    if (col.type === 'select') pickByChar(row, col, e.key)
    else if (col.type === 'text' || col.type === 'number') startEdit(e.key)
    else startEdit()
  }
}

let dragging = false

function onMouseDown(e: MouseEvent, row: GridRow, ci: number) {
  if (e.button !== 0) return
  if (editing.value && editing.value.rowId === row.id && editing.value.colKey === props.columns[ci].key) return
  e.preventDefault()
  if (editing.value) commitEdit('none', true)
  focusRoot()
  setActive(navRows.value.indexOf(row), ci, e.shiftKey)
  dragging = true
  if (row.kind === 'new' && ci === 0 && !e.shiftKey) startEdit()
}

function onMouseEnter(row: GridRow, ci: number) {
  if (dragging) setActive(navRows.value.indexOf(row), ci, true)
}

function onMouseUp() {
  dragging = false
}
window.addEventListener('mouseup', onMouseUp)
onBeforeUnmount(() => window.removeEventListener('mouseup', onMouseUp))

function toggleSection(id: string) {
  const s = new Set(collapsed.value)
  if (s.has(id)) s.delete(id)
  else s.add(id)
  collapsed.value = s
}

function isEditing(row: GridRow, col: GridColumn) {
  return editing.value?.rowId === row.id && editing.value.colKey === col.key
}

defineExpose<GridApi>({
  focus: focusRoot,
  setAllCollapsed(on: boolean) {
    collapsed.value = new Set(on ? props.rows.filter(r => r.kind === 'section').map(r => r.id) : [])
  },
  focusCell(rowId: string, colKey: string) {
    const row = props.rows.find(r => r.id === rowId)
    if (row?.section && collapsed.value.has(row.section)) toggleSection(row.section)
    nextTick(() => {
      const ri = navRows.value.findIndex(r => r.id === rowId)
      if (ri < 0) return
      setActive(ri, colIndex(colKey), false)
      focusRoot()
    })
  },
})
</script>

<template>
  <div ref="root" class="dg" tabindex="0" role="grid" :aria-label="label" :style="{ maxHeight }"
       @keydown="onKey" @copy="onCopy" @cut="onCopy($event, true)" @paste="onPaste">
    <table>
      <colgroup>
        <col v-for="c in columns" :key="c.key" :style="{ width: c.width ? `${c.width}px` : undefined }" />
        <col v-if="hasRowMenu" style="width: 40px" />
      </colgroup>
      <thead>
        <tr>
          <th v-for="(h, i) in groupHeaders" :key="i" :colspan="h.span" :rowspan="h.col && hasGroups ? 2 : 1"
              :class="{ 'dg-group': !h.col, 'dg-sticky': h.col?.sticky, 'dg-num': h.col?.type === 'number', 'dg-center': h.col?.type === 'check' }"
              :style="stickyStyle(h.col)">
            {{ h.label }}
            <i v-if="h.col?.help" v-tooltip.top="h.col.help" class="pi pi-question-circle dg-help" />
          </th>
          <th v-if="hasRowMenu" :rowspan="hasGroups ? 2 : 1" class="dg-actions" />
        </tr>
        <tr v-if="hasGroups">
          <th v-for="c in columns.filter(c => c.group)" :key="c.key" class="dg-sub" :class="{ 'dg-num': c.type === 'number' }">
            {{ c.header }}
            <i v-if="c.help" v-tooltip.top="c.help" class="pi pi-question-circle dg-help" />
          </th>
        </tr>
        <tr v-if="resettable.size" class="dg-reset-row" :class="{ 'dg-third': hasGroups }">
          <th v-for="c in columns" :key="c.key" :class="{ 'dg-sticky': c.sticky, 'dg-num': c.type === 'number', 'dg-center': c.type === 'check' }"
              :style="stickyStyle(c)">
            <button v-if="resettable.has(c.key)" v-tooltip.top="'Set this column back to Base'" type="button"
                    class="dg-reset" @mousedown.stop @click="resetColumn(c)">
              <i class="pi pi-replay" /> Reset
            </button>
          </th>
          <th v-if="hasRowMenu" class="dg-actions" />
        </tr>
      </thead>
      <tbody>
        <template v-for="row in visibleRows" :key="row.id">
          <tr v-if="row.kind === 'section'" class="dg-section-row"
              :class="{ 'dg-drop-after': dropHint?.rowId === row.id }"
              @mousedown.prevent="toggleSection(row.id)" @dragover="onDragOver($event, row)" @drop="onDrop($event, row)">
            <td :colspan="columns.length + (hasRowMenu ? 1 : 0)">
              <span class="dg-section">
                <i class="pi" :class="collapsed.has(row.id) ? 'pi-chevron-right' : 'pi-chevron-down'" />
                <span v-if="row.color" class="dg-dot" :style="{ background: row.color }" />
                <span class="dg-section-label">{{ row.label }}</span>
                <span v-if="row.meta" class="dg-section-meta">{{ row.meta }}</span>
              </span>
            </td>
          </tr>
          <tr v-else :class="{
                'dg-new-row': row.kind === 'new',
                'dg-off': row.off,
                'dg-dragging': dragRows?.some(r => r.id === row.id),
                'dg-drop-before': dropHint?.rowId === row.id && dropHint.pos === 'before',
                'dg-drop-after': dropHint?.rowId === row.id && dropHint.pos === 'after',
              }"
              @dragover="onDragOver($event, row)" @drop="onDrop($event, row)" @contextmenu.prevent="openContextMenu($event, row)">
            <td v-for="(c, ci) in columns" :key="c.key" :data-row="row.id" :data-col="c.key"
                :class="cellClass(row, ci)" :style="stickyStyle(c)" :title="row.kind === 'new' ? undefined : error?.(row, c) ?? tipOf(row, c)"
                @mousedown="onMouseDown($event, row, ci)" @mouseenter="onMouseEnter(row, ci)" @dblclick="c.type !== 'check' && startEdit()">
              <span v-if="ci === 0 && props.move && row.kind === 'data'" class="dg-grip" draggable="true" title="Drag to move"
                    @mousedown.stop @dragstart="onDragStart($event, row)" @dragend="onDragEnd">
                <i class="pi pi-bars" />
              </span>
              <input v-if="isEditing(row, c)" :ref="setEditor" v-model="editing!.value" class="dg-editor"
                     :class="{ 'dg-editor-invalid': editing!.invalid }"
                     :type="c.type === 'date' ? 'date' : 'text'"
                     :inputmode="c.type === 'number' ? 'decimal' : undefined"
                     @keydown.stop="onEditorKey" @paste.stop="onEditorPaste" @blur="commitEdit('none', true)" />
              <template v-else-if="row.kind === 'new'">
                <span v-if="ci === 0" class="dg-new"><i class="pi pi-plus" /> {{ newPlaceholder ?? 'Add…' }}</span>
              </template>
              <template v-else-if="c.type === 'custom'">
                <slot :name="`cell-${c.key}`" :row="row" :value="get(row, c)" />
              </template>
              <span v-else-if="c.type === 'check'" class="dg-check" :class="{ on: !!get(row, c) }" role="checkbox"
                    :aria-checked="!!get(row, c)" @click="!isReadonly(row, c, ci) && toggle(row, c)">
                <i v-if="get(row, c)" class="pi pi-check" />
              </span>
              <span v-else-if="c.type === 'color'" class="dg-color">
                <span class="dg-swatch" :style="{ background: (get(row, c) as string) || 'transparent' }" />
                <i v-if="!isReadonly(row, c, ci)" class="pi pi-chevron-down" />
              </span>
              <span v-else-if="c.type === 'select'" class="dg-select">
                <span><s v-if="wasOf(row, c) !== undefined" class="dg-was">{{ wasOf(row, c) }}</s>{{ display(row, c) }}</span>
                <i v-if="!isReadonly(row, c, ci)" class="pi pi-chevron-down" />
              </span>
              <span v-else-if="c.empty && !display(row, c)" class="dg-text dg-empty">
                <s v-if="wasOf(row, c) !== undefined" class="dg-was">{{ wasOf(row, c) }}</s>{{ c.empty }}
              </span>
              <span v-else class="dg-text"><s v-if="wasOf(row, c) !== undefined" class="dg-was">{{ wasOf(row, c) }}</s>{{ display(row, c) }}</span>
            </td>
            <td v-if="hasRowMenu" class="dg-actions">
              <button v-if="row.kind === 'data'" class="dg-row-menu" tabindex="-1" title="Move or remove"
                      aria-label="Row actions" @mousedown.stop @click="openRowMenu($event, row)">
                <i class="pi pi-ellipsis-v" />
              </button>
            </td>
          </tr>
        </template>
      </tbody>
    </table>
  </div>

  <TieredMenu ref="rowMenu" :model="menuItems" popup />
  <ContextMenu ref="rowContext" :model="menuItems" />
  <Popover ref="selectPop" class="dg-select-pop" @show="onSelectShow" @hide="onSelectHide">
    <Listbox v-if="selectFor" :options="selectFor.col.options" option-label="label" option-value="value"
             :model-value="get(selectFor.row, selectFor.col)" class="dg-listbox"
             @update:model-value="onSelectPick" />
  </Popover>
  <Popover ref="colorPop" class="dg-color-pop" @show="onColorShow" @hide="onColorHide">
    <div v-if="colorFor" class="dg-swatches" role="radiogroup" aria-label="Colour" @keydown="onSwatchKey">
      <button v-for="o in colorFor.col.options" :key="o.value" v-tooltip.top="o.label" type="button" class="dg-swatch-btn"
              role="radio" :aria-checked="o.value === get(colorFor.row, colorFor.col)" :aria-label="o.label"
              :style="{ background: o.value as string }" @click="onColorPick(o.value)">
        <i v-if="o.value === get(colorFor.row, colorFor.col)" class="pi pi-check" />
      </button>
    </div>
  </Popover>
</template>

<style scoped>
.dg {
  overflow: auto;
  border: 1px solid var(--p-content-border-color);
  border-radius: var(--p-content-border-radius);
  background: var(--p-content-background);
  outline: none;
  position: relative;
  --dg-row: 34px;
}
table {
  border-collapse: separate;
  border-spacing: 0;
  table-layout: fixed;
  min-width: 100%;
  width: max-content;
}
th, td {
  height: var(--dg-row);
  padding: 0 10px;
  border-right: 1px solid var(--p-content-border-color);
  border-bottom: 1px solid var(--p-content-border-color);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  text-align: left;
  font-size: 0.875rem;
  font-variant-numeric: tabular-nums;
}
th:last-child, td:last-child { border-right: none; }
thead th {
  position: sticky;
  top: 0;
  z-index: 2;
  background: var(--p-content-hover-background);
  color: var(--p-text-muted-color);
  font-weight: 600;
  font-size: 0.7rem;
  letter-spacing: 0.05em;
  text-transform: uppercase;
  user-select: none;
}
thead tr:nth-child(2) th { top: var(--dg-row); }
thead tr.dg-third th { top: calc(2 * var(--dg-row)); }
.dg-reset-row th { height: 28px; padding: 0 6px; text-transform: none; letter-spacing: normal; }
.dg-reset {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 6px;
  font: inherit;
  font-size: 0.75rem;
  font-weight: 500;
  color: var(--side-b-ink);
  background: transparent;
  border: 0;
  border-radius: var(--radius);
  cursor: pointer;
}
.dg-reset .pi { font-size: 0.7rem; }
.dg-reset:hover { background: var(--side-b-soft); }
.dg-reset:focus-visible { outline: var(--focus); }
th.dg-group { text-align: center; color: var(--p-text-color); font-weight: 600; }
th.dg-sub { font-weight: 500; }
.dg-help { font-size: 0.75rem; margin-left: 4px; opacity: 0.7; cursor: help; }
.dg-num { text-align: right; }
td { position: relative; cursor: cell; user-select: none; }
td.dg-sticky, th.dg-sticky { position: sticky; z-index: 1; background: var(--p-content-background); }
.dg-center { text-align: center; }
thead th.dg-sticky { z-index: 3; background: var(--p-content-hover-background); }
/* Opaque, so cells scrolling under a sticky column don't show through. */
td.dg-readonly { background: color-mix(in srgb, var(--p-content-hover-background) 60%, var(--p-content-background)); color: var(--p-text-muted-color); }
td.dg-idle { background: var(--p-content-background); }
td.dg-selected { background: color-mix(in srgb, var(--p-primary-color) 12%, var(--p-content-background)); }
td.dg-active { box-shadow: inset 0 0 0 2px color-mix(in srgb, var(--p-primary-color) 45%, transparent); }
.dg:focus-within td.dg-active { box-shadow: inset 0 0 0 2px var(--p-primary-color); }
td.dg-changed { font-weight: 650; color: var(--p-text-color); background: var(--side-b-soft); box-shadow: inset 0 0 0 1px var(--side-b); }
td.dg-selected.dg-changed { background: color-mix(in srgb, var(--p-primary-color) 14%, var(--side-b-soft)); }
.dg-was { margin-right: 6px; font-size: 0.72rem; font-weight: 400; color: var(--side-b-ink); }
td.dg-error { box-shadow: inset 0 0 0 1px var(--bad); background: color-mix(in srgb, var(--bad) 8%, var(--p-content-background)); }
td.dg-error::after {
  content: '';
  position: absolute;
  top: 0;
  right: 0;
  border-style: solid;
  border-width: 0 7px 7px 0;
  border-color: transparent var(--bad) transparent transparent;
}
td.dg-active.dg-error { box-shadow: inset 0 0 0 2px var(--bad); }
.dg-editor {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  border: none;
  outline: 2px solid var(--p-primary-color);
  outline-offset: -2px;
  padding: 0 8px;
  font: inherit;
  color: var(--p-text-color);
  background: var(--p-content-background);
  text-align: inherit;
}
.dg-editor-invalid { outline-color: var(--bad); animation: dg-shake 0.2s; }
@keyframes dg-shake { 25% { transform: translateX(-3px); } 75% { transform: translateX(3px); } }
.dg-section-row td {
  overflow: visible; /* overflow: hidden would stop the label from sticking while scrolling sideways */
  background: var(--p-content-hover-background);
  cursor: pointer;
  padding: 0 8px;
}
.dg-section { position: sticky; left: 8px; display: inline-flex; align-items: center; gap: 8px; }
.dg-section .pi { font-size: 0.8rem; color: var(--p-text-muted-color); }
.dg-section-label { font-weight: 600; }
.dg-section-meta { color: var(--p-text-muted-color); font-size: 0.85rem; }
.dg-dot { width: 10px; height: 10px; border-radius: calc(var(--radius) / 2); }
.dg-new { color: var(--p-text-muted-color); }
.dg-new .pi { font-size: 0.75rem; }
.dg-new-row td { cursor: text; }
.dg-new-row td.dg-readonly { background: transparent; }
.dg-check {
  display: inline-grid;
  place-items: center;
  width: 16px;
  height: 16px;
  vertical-align: middle;
  border: 1px solid var(--p-form-field-border-color);
  border-radius: var(--radius);
  background: var(--p-content-background);
  cursor: pointer;
}
.dg-check.on { border-color: var(--p-primary-color); background: var(--p-primary-color); color: var(--p-primary-contrast-color); }
.dg-check .pi { font-size: 0.65rem; font-weight: 700; }
td.dg-readonly .dg-check { cursor: default; opacity: 0.5; }
tr.dg-off td:not(.dg-center) { color: var(--p-text-muted-color); }
tr.dg-off td:not(.dg-center) > * { opacity: 0.6; }
tr.dg-off td.dg-center + td .dg-text, tr.dg-off td.dg-sticky .dg-text { text-decoration: line-through; }
.dg-swatch { display: inline-block; width: 18px; height: 18px; border-radius: var(--radius); vertical-align: middle; border: 1px solid var(--p-content-border-color); }
.dg-color { display: flex; justify-content: space-between; align-items: center; }
.dg-color .pi { font-size: 0.8rem; color: var(--p-text-muted-color); }
.dg-swatches { display: grid; grid-template-columns: repeat(10, 24px); gap: 6px; }
.dg-swatch-btn {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  padding: 0;
  color: #fff;
  border: 0;
  border-radius: var(--radius);
  cursor: pointer;
}
.dg-swatch-btn:hover { box-shadow: 0 0 0 2px var(--p-content-background), 0 0 0 3px var(--p-text-muted-color); }
.dg-swatch-btn:focus-visible { outline: var(--focus); outline-offset: 2px; }
.dg-swatch-btn[aria-checked='true'] { box-shadow: 0 0 0 2px var(--p-content-background), 0 0 0 3px var(--p-text-color); }
.dg-swatch-btn .pi { font-size: 0.7rem; font-weight: 700; }
.dg-empty { color: var(--p-text-muted-color); opacity: 0.7; }
.dg-select { display: flex; justify-content: space-between; align-items: center; }
.dg-select .pi { font-size: 0.8rem; color: var(--p-text-muted-color); }
.dg-actions { padding: 0; text-align: center; }
.dg-row-menu {
  border: none;
  background: transparent;
  color: var(--p-text-muted-color);
  cursor: pointer;
  width: 100%;
  height: calc(var(--dg-row) - 1px);
  opacity: 0;
}
tr:hover .dg-row-menu, td.dg-actions:focus-within .dg-row-menu { opacity: 1; }
.dg-row-menu:hover { color: var(--p-text-color); }
.dg-grip {
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  width: 18px;
  display: grid;
  place-items: center;
  color: var(--p-text-muted-color);
  cursor: grab;
  opacity: 0;
  z-index: 1;
}
.dg-grip .pi { font-size: 0.8rem; }
tr:hover .dg-grip { opacity: 1; }
td.dg-has-grip { padding-left: 20px; }
tr.dg-dragging td { opacity: 0.45; }
tr.dg-drop-before td { box-shadow: inset 0 2px 0 var(--p-primary-color); }
tr.dg-drop-after td { box-shadow: inset 0 -2px 0 var(--p-primary-color); }
.dg-listbox { border: none; min-width: 10rem; }
</style>
