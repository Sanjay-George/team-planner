<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import Button from 'primevue/button'
import Checkbox from 'primevue/checkbox'
import DatePicker from 'primevue/datepicker'
import InputNumber from 'primevue/inputnumber'
import Listbox from 'primevue/listbox'
import type { MenuItem } from 'primevue/menuitem'
import Popover from 'primevue/popover'
import { useToast } from 'primevue/usetoast'
import { uuid, type Group, type SizeChange, type Task } from '../api'
import { baseline, demandIn, leftOut, type Out } from '../lib/alternative'
import { formatDate, formatNumber } from '../lib/format'
import { PROJECT_COLORS, PROJECT_PALETTE } from '../tokens'
import { taskDays, DEFAULT_PARALLEL_PCT, PARALLEL_HELP } from '../lib/people'
import { sameChanges, sizeDelta } from '../lib/teamSize'
import { CHANGES_COL, daysCol, dependentsOf, issueKey, PARALLEL_COL, peopleCol, type Issue, type Table } from '../lib/validate'
import { useAlternative, useScenario } from '../store'
import DataGrid from './grid/DataGrid.vue'
import HolidaysField from './HolidaysField.vue'
import TeamSizePopover from './TeamSizePopover.vue'
import type { GridApi, GridColumn, GridRow, MoveTarget } from './grid/types'

/**
 * The Input step. {@code base}: the plan, all editable. {@code b}: its alternative B, where only teams, their work
 * on each task, project priority and dates, task dates, and which projects and tasks are in can change; cells that
 * differ from A show A's value. Which tasks are done follows A.
 * {@code a-view}: the plan, read-only, next to B.
 */
const props = defineProps<{ mode?: 'base' | 'b' | 'a-view' }>()
const mode = props.mode ?? 'base'
/** Projects and tasks are fixed: no adding, removing, renaming or reordering. */
const locked = mode !== 'base'
const readOnly = mode === 'a-view'

const store = mode === 'b' ? useAlternative() : useScenario()
const planA = useScenario()
const toast = useToast()
const doc = computed(() => store.doc!)

const issueMap = computed(() => new Map(store.issues.map(i => [issueKey(i.rowId, i.col), i.message])))
const errorOf = (row: GridRow, col: GridColumn) => issueMap.value.get(issueKey(row.id, col.key))

const groupsGrid = ref<GridApi>()
const projectsGrid = ref<GridApi>()
const tasksGrid = ref<GridApi>()
const grids: Record<Exclude<Table, 'scenario'>, typeof tasksGrid> = {
  groups: groupsGrid, projects: projectsGrid, tasks: tasksGrid,
}

/** Jumps to the cell an issue is about. */
function showIssue(i: Issue) {
  const table = i.table
  if (table === 'scenario') return
  if (table === 'tasks') query.value = ''
  nextTick(() => grids[table].value?.focusCell(i.rowId, i.col))
}
defineExpose({ showIssue })

// ---- Plan-wide settings ----

const startDate = computed<Date | null>({
  get: () => {
    const s = doc.value.startDate
    if (!s) return null
    const [y, m, d] = s.split('-').map(Number)
    return new Date(y, m - 1, d)
  },
  set: (d: Date | null) => {
    doc.value.startDate = d
      ? `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
      : ''
  },
})

function notifyUndoable(summary: string, detail?: string) {
  toast.add({ group: 'undo', severity: 'secondary', summary, detail, life: 10000 })
}

const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`

/** Moves the items with {@code ids} before {@code beforeId}, or to the end. */
function reorder<T extends { id: string }>(list: T[], ids: Set<string>, beforeId: string | null): T[] {
  const moving = list.filter(x => ids.has(x.id))
  const rest = list.filter(x => !ids.has(x.id))
  const at = beforeId ? rest.findIndex(x => x.id === beforeId) : -1
  rest.splice(at < 0 ? rest.length : at, 0, ...moving)
  return rest
}

// ---- Differences from A (B only) ----

const base = computed(() => (mode === 'b' && planA.doc ? baseline(planA.doc) : null))
const numText = (v: number | null | undefined) => (v === null || v === undefined ? '' : formatNumber(v))

/** A cell B changed: its tooltip, and A's value shown crossed out (none for a team new in B). */
interface Diff { tip: string; was?: string }
const diff = (a: string): Diff => ({ tip: `A: ${a || 'empty'}`, was: a || '—' })

function groupDiff(row: GridRow, col: GridColumn): Diff | undefined {
  const g = base.value && groupById(row.id)
  if (!g) return undefined
  const o = base.value!.groups.get(g.key)
  if (!o) return { tip: 'New in B' }
  if (col.key === 'name' && o.name !== g.name) return diff(o.name)
  if (col.key === 'capacity' && o.capacity !== g.capacity) return diff(numText(o.capacity))
  if (col.key === CHANGES_COL && !sameChanges(o.changes, g.changes)) return diff(changesText(o))
  return undefined
}

function projectDiff(row: GridRow, col: GridColumn): Diff | undefined {
  const p = base.value && projectById(row.id)
  const o = p && base.value!.projects.get(p.key)
  if (!p || !o) return undefined
  if (col.key === IN_COL) return p.excluded ? { tip: 'Left out of B' } : undefined
  if (col.key === 'priority' && o.priority !== p.priority) return diff(`P${o.priority}`)
  if ((col.key === 'deadline' || col.key === 'earliestStart') && (o[col.key] ?? null) !== (p[col.key] ?? null)) {
    return diff(formatDate(o[col.key]))
  }
  return undefined
}

function taskDiff(row: GridRow, col: GridColumn): Diff | undefined {
  const t = base.value && taskById.value.get(row.id)
  if (!t) return undefined
  if (col.key === IN_COL) return t.excluded ? { tip: 'Left out of B' } : undefined
  if (col.key === 'deadline' || col.key === 'earliestStart') {
    const o = base.value!.tasks.get(t.key)
    return o && (o[col.key] ?? null) !== (t[col.key] ?? null) ? diff(formatDate(o[col.key])) : undefined
  }
  const c = parseCol(col.key)
  if (!c) return undefined
  const d = t.demands.find(x => x.groupId === c.group.id)
  if (!base.value!.groups.has(c.group.key)) return d ? { tip: 'New team in B' } : undefined
  const o = demandIn(base.value!, t.key, c.group.key)
  const value = (x: typeof d) => (x ? (c.kind === 'days' ? x.effort : x.people) : null)
  return value(d) !== value(o) ? diff(numText(value(o))) : undefined
}

// Resets put a changed cell back to Base as it is now, which may differ from when the scenario was made.

function resetGroup(row: GridRow, col: GridColumn) {
  const g = groupById(row.id)
  const o = g && base.value?.groups.get(g.key)
  if (!o) return
  if (col.key === 'name') g.name = o.name
  if (col.key === 'capacity') g.capacity = o.capacity
  if (col.key === CHANGES_COL) g.changes = copyChanges(o.changes)
}

function resetProject(row: GridRow, col: GridColumn) {
  const p = projectById(row.id)
  const o = p && base.value?.projects.get(p.key)
  if (!o) return
  if (col.key === IN_COL) p.excluded = false
  else if (col.key === 'priority' || col.key === 'deadline' || col.key === 'earliestStart') Object.assign(p, { [col.key]: o[col.key] ?? null })
}

function resetTask(row: GridRow, col: GridColumn) {
  const t = taskById.value.get(row.id)
  const o = t && base.value?.tasks.get(t.key)
  if (!t || !o) return
  if (col.key === IN_COL) { t.excluded = false; return }
  if (col.key === 'deadline' || col.key === 'earliestStart') { t[col.key] = o[col.key] ?? null; return }
  const c = parseCol(col.key)
  if (!c || !base.value!.groups.has(c.group.key)) return
  const od = demandIn(base.value!, t.key, c.group.key)
  const d = t.demands.find(x => x.groupId === c.group.id)
  if (!od) t.demands = t.demands.filter(x => x.groupId !== c.group.id)
  else if (!d) t.demands.push({ groupId: c.group.id, effort: od.effort, people: od.people })
  else if (c.kind === 'days') d.effort = od.effort
  else d.people = od.people
}

const tipOf = (f:(row: GridRow, col: GridColumn) => Diff | undefined) => (row: GridRow, col: GridColumn) => f(row, col)?.tip
const wasOf = (f: (row: GridRow, col: GridColumn) => Diff | undefined) => (row: GridRow, col: GridColumn) => f(row, col)?.was
const allReadonly = () => true

/** B: only the tasks with a changed cell, or out of B. */
const onlyChanged = ref(false)
const taskIsChanged = (t: Task) => out.value.has(t.id) || taskColumns.value.some(c => !!taskDiff({ id: t.id, kind: 'data' }, c))

// ---- In B (B only): projects and tasks can be left out ----

const IN_COL = 'in'
/** Tasks out of B, and why. */
const out = computed(() => (mode === 'b' ? leftOut(doc.value) : new Map<string, Out>()))
const inColumn = (what: string): GridColumn => ({
  key: IN_COL, header: 'In B', type: 'check', width: 64, sticky: true,
  help: `Untick to leave the ${what} out of B and see what fits without it. Tasks that wait for it are left out too.`,
})

/** Why a task is out, for the tooltip on its In B box. */
function outText(t: Task) {
  if (t.done) return 'Done: not planned.'
  const o = out.value.get(t.id)
  if (!o || o.by === 'self') return undefined
  if (o.by === 'project') return 'Out with its project.'
  return `Out: waits for ${o.ids.map(id => taskById.value.get(id)?.name || '?').join(', ')}.`
}

// ---- Teams ----

const groupColumns: GridColumn[] = [
  { key: 'name', header: 'Team', type: 'text', width: 130 },
  {
    key: 'capacity', header: 'People', type: 'number', width: 80,
    help: 'How many people the team has when the plan starts, in whole people. 0 turns the team off until someone joins.',
  },
  {
    key: CHANGES_COL, header: 'Size changes', type: 'custom', width: 180,
    help: 'Growing or shrinking later: the team size from a date on. New people start on the first working day on or '
      + 'after it and take work by priority, like everyone else.',
  },
]
const groupRows = computed<GridRow[]>(() => [
  ...doc.value.groups.map(g => ({ id: g.id, kind: 'data' as const })),
  ...(readOnly ? [] : [{ id: 'new:groups', kind: 'new' as const }]),
])
const groupById = (id: string) => doc.value.groups.find(g => g.id === id)

function getGroup(row: GridRow, col: GridColumn) {
  const g = groupById(row.id)
  if (g && col.key === CHANGES_COL) return g.changes ?? []
  return g ? g[col.key as 'name' | 'capacity'] : null
}
function setGroup(row: GridRow, col: GridColumn, v: unknown) {
  const g = groupById(row.id)
  if (!g) return
  if (col.key === 'name') g.name = String(v ?? '')
  // A copy: fill-down hands every row the same list.
  else if (col.key === CHANGES_COL) g.changes = Array.isArray(v) ? copyChanges(v) : []
  else Object.assign(g, { capacity: v })
}
function createGroup(_row: GridRow, name: string) {
  const id = uuid()
  doc.value.groups.push({ id, key: id, name, capacity: 1, changes: [] })
  return id
}

const copyChanges = (list: SizeChange[] | undefined) => (list ?? []).map(c => ({ ...c }))

/** A team's changes as they read in its cell: "+1 4 Jan 2027", one per date. */
function changeChips(g: Group) {
  const deltas = sizeDelta(g)
  return (g.changes ?? []).map((c, i) => ({
    key: c.from, date: formatDate(c.from), size: c.size,
    delta: deltas[i] > 0 ? `+${deltas[i]}` : deltas[i] < 0 ? `−${-deltas[i]}` : '±0',
  }))
}
const changesText = (g: Group) => changeChips(g).map(c => `${c.delta} ${c.date}`).join(', ')

function groupCopy(row: GridRow) {
  const g = groupById(row.id)
  return g ? changesText(g) : ''
}

const sizePop = ref<InstanceType<typeof TeamSizePopover>>()
function editGroupCustom(row: GridRow, col: GridColumn, el: HTMLElement) {
  const g = groupById(row.id)
  if (g && col.key === CHANGES_COL) sizePop.value?.show(g, el, readOnly)
}
function groupHint(row: GridRow, col: GridColumn) {
  const g = groupById(row.id)
  if (!g || col.key !== CHANGES_COL || !g.changes?.length) return undefined
  return changeChips(g).map(c => `${c.delta} from ${c.date}: ${c.size} ${c.size === 1 ? 'person' : 'people'}`).join('\n')
}
function moveGroups(rows: GridRow[], target: MoveTarget) {
  doc.value.groups = reorder(doc.value.groups, new Set(rows.map(r => r.id)), target.beforeId)
}

function removeGroups(rows: GridRow[]) {
  const ids = new Set(rows.map(r => r.id))
  let demands = 0
  doc.value.tasks.forEach(t => {
    const before = t.demands.length
    t.demands = t.demands.filter(d => !ids.has(d.groupId))
    demands += before - t.demands.length
  })
  doc.value.groups = doc.value.groups.filter(g => !ids.has(g.id))
  notifyUndoable(rows.length === 1 ? 'Team removed' : `${rows.length} teams removed`,
    demands ? `Its work on ${plural(demands, 'task')} was removed too.` : undefined)
}

// ---- Projects ----

const priorityOptions = [1, 2, 3, 4, 5].map(n => ({ label: `P${n}`, value: n }))
const projectColumns = computed<GridColumn[]>(() => [
  ...(mode === 'b' ? [inColumn('project')] : []),
  { key: 'name', header: 'Project', type: 'text', width: 200 },
  {
    key: 'priority', header: 'Priority', type: 'select', width: 96, options: priorityOptions,
    help: 'P1 projects are planned first; everything else is planned around them.',
  },
  {
    key: 'deadline', header: 'Deadline', type: 'date', width: 120,
    help: 'Optional. Meeting deadlines counts more than priority.',
  },
  {
    key: 'earliestStart', header: 'Not before', type: 'date', width: 120,
    help: 'Optional. No work on this project starts before this date.',
  },
  { key: 'color', header: 'Color', type: 'color', width: 64, options: PROJECT_PALETTE.map(c => ({ label: c.name, value: c.value })) },
])
const projectRows = computed<GridRow[]>(() => [
  ...doc.value.projects.map(p => ({ id: p.id, kind: 'data' as const, off: mode === 'b' && !!p.excluded })),
  ...(locked ? [] : [{ id: 'new:projects', kind: 'new' as const }]),
])
const projectById = (id: string) => doc.value.projects.find(p => p.id === id)
/** In B, a project's priority and dates, and whether it is in, are its own; the rest follows A. */
const projectReadonly = (_row: GridRow, col: GridColumn) =>
  readOnly || (locked && ![IN_COL, 'priority', 'deadline', 'earliestStart'].includes(col.key))

function getProject(row: GridRow, col: GridColumn) {
  const p = projectById(row.id)
  if (p && col.key === IN_COL) return !p.excluded
  return p ? p[col.key as 'name' | 'priority' | 'deadline' | 'earliestStart' | 'color'] : null
}
function setProject(row: GridRow, col: GridColumn, v: unknown) {
  const p = projectById(row.id)
  if (!p) return
  if (col.key === IN_COL) p.excluded = !v
  else if (col.key === 'name') p.name = String(v ?? '')
  else if (col.key === 'priority') { if (typeof v === 'number') p.priority = v }
  else Object.assign(p, { [col.key]: v ?? null })
}
function createProject(_row: GridRow, name: string) {
  const id = uuid()
  const color = PROJECT_COLORS[doc.value.projects.length % PROJECT_COLORS.length]
  doc.value.projects.push({ id, key: id, name, priority: 3, deadline: null, earliestStart: null, color })
  return id
}
function moveProjects(rows: GridRow[], target: MoveTarget) {
  doc.value.projects = reorder(doc.value.projects, new Set(rows.map(r => r.id)), target.beforeId)
}

function removeProjects(rows: GridRow[]) {
  const ids = new Set(rows.map(r => r.id))
  const gone = new Set(doc.value.tasks.filter(t => ids.has(t.projectId)).map(t => t.id))
  doc.value.projects = doc.value.projects.filter(p => !ids.has(p.id))
  doc.value.tasks = doc.value.tasks.filter(t => !gone.has(t.id))
  doc.value.tasks.forEach(t => (t.dependsOn = t.dependsOn.filter(id => !gone.has(id))))
  notifyUndoable(rows.length === 1 ? 'Project removed' : `${rows.length} projects removed`,
    gone.size ? `Together with ${plural(gone.size, 'task')}.` : undefined)
}

// ---- Tasks ----

const DONE_COL = 'done'
const taskColumns = computed<GridColumn[]>(() => [
  ...(mode === 'b' ? [inColumn('task')] : []),
  { key: 'name', header: 'Task', type: 'text', width: 240, sticky: true },
  {
    key: DONE_COL, header: 'Done', type: 'check', width: 64, sticky: true,
    help: 'Tick when the task is finished. It is no longer planned, and tasks that wait for it can start.',
  },
  ...doc.value.groups.flatMap(g => {
    const team = g.name || 'this team'
    return [
      {
        key: daysCol(g.id), header: 'Effort', type: 'number' as const, width: 84, group: g.name || 'Team',
        help: `Total work for ${team}, in person-days. 10 = one person for two weeks, or two people for one week. `
          + `Leave empty if ${team} isn't involved.`,
      },
      {
        key: peopleCol(g.id), header: 'Max', type: 'number' as const, width: 68, group: g.name || 'Team',
        help: `Max people: the most people from ${team} that work on this task at once. People go to tasks by priority: a task `
          + 'starts with whoever is free and gets more as others finish, up to this number.',
      },
    ]
  }),
  {
    key: PARALLEL_COL, header: 'Parallel %', type: 'number', width: 110,
    empty: String(doc.value.parallelPct ?? DEFAULT_PARALLEL_PCT),
    help: 'How much of the work can be split between people. At 100%, two people take half the time; at 0%, a '
      + `second person doesn't help at all. Empty = the plan's default (${doc.value.parallelPct ?? DEFAULT_PARALLEL_PCT}%).`,
  },
  {
    key: 'deadline', header: 'Deadline', type: 'date', width: 132,
    help: 'Optional. The date this task must be finished by. Meeting deadlines counts more than priority.',
  },
  {
    key: 'earliestStart', header: 'Not before', type: 'date', width: 132,
    help: 'Optional. No work on this task starts before this date, such as while waiting for an answer.',
  },
  {
    key: 'deps', header: 'Waits for', type: 'custom', width: 280,
    help: 'Tasks that must be finished before this one can start.',
  },
])

// ---- Search, fold, shortcuts ----

const query = ref('')
/** Hides the tasks that are done, and projects with nothing else left. */
const hideDone = ref(false)
const hasDone = computed(() => doc.value.tasks.some(t => t.done))
const searchOpen = ref(false)
const searchInput = ref<HTMLInputElement>()
const allCollapsed = ref(false)
const keysPop = ref<InstanceType<typeof Popover>>()

function openSearch() {
  searchOpen.value = true
  nextTick(() => searchInput.value?.focus())
}
function closeSearch() {
  query.value = ''
  searchOpen.value = false
}
function toggleAll() {
  allCollapsed.value = !allCollapsed.value
  tasksGrid.value?.setAllCollapsed(allCollapsed.value)
}

const SHORTCUTS: [string[], string][] = [
  [['Type'], 'Edit the cell'],
  [['Enter'], 'Change the value, or pick from a list'],
  [['Tab', '←↑↓→'], 'Move'],
  [['Shift', '←↑↓→'], 'Select'],
  [['Ctrl/⌘', 'D'], 'Fill down'],
  [['Ctrl/⌘', 'C', 'V'], 'Copy and paste, also with Excel'],
  [['Alt', '↑↓'], 'Move rows (or drag the grip)'],
  [['Delete'], 'Clear the cells'],
  [['Ctrl/⌘', 'Delete'], 'Remove the rows'],
  [['Ctrl/⌘', 'Z'], 'Undo'],
]

const taskRows = computed<GridRow[]>(() => {
  const q = query.value.trim().toLowerCase()
  return doc.value.projects.flatMap(p => {
    const all = doc.value.tasks.filter(t => t.projectId === p.id)
    const tasks = all.filter(t => (!q || t.name.toLowerCase().includes(q)) && (!onlyChanged.value || taskIsChanged(t))
      && !(hideDone.value && t.done))
    if ((q || onlyChanged.value || (hideDone.value && all.length)) && !tasks.length) return []
    const section = `sec:${p.id}`
    return [
      { id: section, kind: 'section' as const, label: p.name || 'Unnamed project', color: p.color,
        meta: mode === 'b' && p.excluded ? `P${p.priority} · not in B` : `P${p.priority}` },
      ...tasks.map(t => ({ id: t.id, kind: 'data' as const, section, off: !!t.done || out.value.has(t.id) })),
      ...(locked || q ? [] : [{ id: `new:${p.id}`, kind: 'new' as const, section }]),
    ]
  })
})

const taskById = computed(() => new Map(doc.value.tasks.map(t => [t.id, t])))
// Max people typed earlier for a team, kept while its days are cleared, so retyping days doesn't reset it.
const rememberedPeople = new Map<string, number>()

function parseCol(key: string): { kind: 'days' | 'people'; group: Group } | null {
  const [kind, gid] = key.split(':')
  const group = doc.value.groups.find(g => g.id === gid)
  return (kind === 'days' || kind === 'people') && group ? { kind, group } : null
}

function getTask(row: GridRow, col: GridColumn) {
  const t = taskById.value.get(row.id)
  if (!t) return null
  if (col.key === IN_COL) return !out.value.has(t.id)
  if (col.key === DONE_COL) return !!t.done
  if (col.key === 'name') return t.name
  if (col.key === 'deps') return t.dependsOn
  if (col.key === 'deadline') return t.deadline ?? null
  if (col.key === 'earliestStart') return t.earliestStart ?? null
  if (col.key === PARALLEL_COL) return t.parallelPct
  const c = parseCol(col.key)
  const d = c && t.demands.find(x => x.groupId === c.group.id)
  if (!d) return null
  return c.kind === 'days' ? d.effort : d.people
}

function defaultPeople(g: Group) {
  return typeof g.capacity === 'number' && g.capacity > 0 ? Math.min(1, g.capacity) : 1
}

function setTask(row: GridRow, col: GridColumn, v: unknown) {
  const t = taskById.value.get(row.id)
  if (!t) return
  if (col.key === IN_COL) { t.excluded = !v; return }
  if (col.key === DONE_COL) { t.done = !!v; return }
  if (col.key === 'name') { t.name = String(v ?? ''); return }
  if (col.key === 'deps') { t.dependsOn = Array.isArray(v) ? v.filter(id => id !== t.id) : []; return }
  if (col.key === 'deadline') { t.deadline = (v as string | null) ?? null; return }
  if (col.key === 'earliestStart') { t.earliestStart = (v as string | null) ?? null; return }
  if (col.key === PARALLEL_COL) { t.parallelPct = (v as number | null) ?? null; return }
  const c = parseCol(col.key)
  if (!c) return
  const memo = `${t.id}|${c.group.id}`
  const d = t.demands.find(x => x.groupId === c.group.id)
  if (c.kind === 'days') {
    if (v == null) {
      if (d) rememberedPeople.set(memo, d.people)
      t.demands = t.demands.filter(x => x.groupId !== c.group.id)
    } else if (d) {
      d.effort = v as number
    } else {
      t.demands.push({ groupId: c.group.id, effort: v as number, people: rememberedPeople.get(memo) ?? defaultPeople(c.group) })
    }
  } else if (d) {
    d.people = v == null ? defaultPeople(c.group) : (v as number)
  }
}

function taskReadonly(row: GridRow, col: GridColumn) {
  // A task out with its project, or because it waits for one that is out, comes back with that one. One that is done
  // isn't planned either way.
  if (col.key === IN_COL) return readOnly || !!taskById.value.get(row.id)?.done || (out.value.get(row.id)?.by ?? 'self') !== 'self'
  if (readOnly || (locked && !parseCol(col.key) && col.key !== 'deadline' && col.key !== 'earliestStart')) return true
  return idleTask(row, col)
}

/** Max people waits for person-days. */
const idleTask = (row: GridRow, col: GridColumn) =>
  col.key.startsWith('people:') && getTask(row, { ...col, key: col.key.replace('people:', 'days:') }) === null

const parallelOf = (t: Task) => t.parallelPct ?? doc.value.parallelPct ?? DEFAULT_PARALLEL_PCT

/** Tooltips on the people and parallel cells: how long the team's part takes with all its people on it. */
function taskHint(row: GridRow, col: GridColumn) {
  const t = taskById.value.get(row.id)
  if (!t) return undefined
  if (col.key === IN_COL) return outText(t)
  if (col.key === PARALLEL_COL) {
    return t.parallelPct === null ? `Empty: uses the plan's default, ${parallelOf(t)}%.` : undefined
  }
  const c = parseCol(col.key)
  if (!c || c.kind !== 'people') return undefined
  const d = t.demands.find(x => x.groupId === c.group.id)
  const team = c.group.name || 'this team'
  if (!d) return `Enter the effort for ${team} first.`
  if (!(d.people > 0) || !(d.effort >= 0)) return undefined
  const days = taskDays(d.effort, d.people, parallelOf(t))
  const used = days * d.people
  const people = `${formatNumber(d.people)} ${d.people === 1 ? 'person' : 'people'}`
  return `${formatNumber(d.effort)} person-days with ${people} at ${parallelOf(t)}% parallel: `
    + `${team}'s part takes at least ${plural(days, 'working day')}`
    + (used > d.effort + 1e-9 ? ` and uses ${formatNumber(used)} person-days of the team's time` : '')
    + '. Longer when fewer people are free.'
}

function depsText(row: GridRow) {
  const t = taskById.value.get(row.id)
  return (t?.dependsOn ?? []).map(id => taskById.value.get(id)?.name ?? '?').join(', ')
}

function createTask(row: GridRow, name: string) {
  const projectId = row.id.slice('new:'.length)
  const id = uuid()
  const task: Task = {
    id, key: id, projectId, name, demands: [], dependsOn: [], deadline: null, parallelPct: null, earliestStart: null,
  }
  const tasks = doc.value.tasks
  let at = tasks.length
  for (let i = tasks.length - 1; i >= 0; i--) {
    if (tasks[i].projectId === projectId) { at = i + 1; break }
  }
  tasks.splice(at, 0, task)
  return id
}

function projectOfSection(section: string | undefined) {
  return section?.startsWith('sec:') ? section.slice('sec:'.length) : undefined
}

function moveTasks(rows: GridRow[], target: MoveTarget) {
  const projectId = projectOfSection(target.section)
  if (!projectId) return
  const ids = new Set(rows.map(r => r.id))
  const moving = doc.value.tasks.filter(t => ids.has(t.id))
  const changed = moving.some(t => t.projectId !== projectId)
  moving.forEach(t => (t.projectId = projectId))
  const rest = doc.value.tasks.filter(t => !ids.has(t.id))
  let at = target.beforeId ? rest.findIndex(t => t.id === target.beforeId) : -1
  if (at < 0) {
    // End of the project: after its last task, or at the very end.
    at = rest.length
    for (let i = rest.length - 1; i >= 0; i--) {
      if (rest[i].projectId === projectId) { at = i + 1; break }
    }
  }
  rest.splice(at, 0, ...moving)
  doc.value.tasks = rest
  if (changed) {
    notifyUndoable(`${moving.length === 1 ? 'Task' : plural(moving.length, 'task')} moved to ${projectById(projectId)?.name || 'another project'}`)
  }
}

function taskActions(rows: GridRow[]): MenuItem[] {
  const ids = new Set(rows.map(r => r.id))
  const current = new Set(doc.value.tasks.filter(t => ids.has(t.id)).map(t => t.projectId))
  const targets = doc.value.projects.filter(p => !(current.size === 1 && current.has(p.id)))
  if (!targets.length) return []
  return [{
    label: 'Move to project',
    icon: 'pi pi-folder-open',
    items: targets.map(p => ({ label: p.name || 'Unnamed project', command: () => moveTasks(rows, { section: `sec:${p.id}`, beforeId: null }) })),
  }]
}

function removeTasks(rows: GridRow[]) {
  const ids = new Set(rows.map(r => r.id))
  doc.value.tasks = doc.value.tasks.filter(t => !ids.has(t.id))
  doc.value.tasks.forEach(t => (t.dependsOn = t.dependsOn.filter(id => !ids.has(id))))
  notifyUndoable(rows.length === 1 ? 'Task removed' : `${rows.length} tasks removed`)
}

// ---- "Waits for" picker ----

const depsPop = ref<InstanceType<typeof Popover>>()
const depsTask = ref<Task | null>(null)
const depsValue = ref<string[]>([])

const depsOptions = computed(() => {
  const t = depsTask.value
  if (!t) return []
  const blocked = dependentsOf(doc.value.tasks, t.id)
  return doc.value.projects
    .map(p => ({
      label: p.name || 'Unnamed project',
      items: doc.value.tasks.filter(o => o.projectId === p.id && o.id !== t.id).map(o => ({
        label: blocked.has(o.id) ? `${o.name || 'Unnamed task'} (waits for this task)` : o.name || 'Unnamed task',
        value: o.id,
        disabled: blocked.has(o.id),
      })),
    }))
    .filter(g => g.items.length)
})

function editCustom(row: GridRow, col: GridColumn, el: HTMLElement) {
  if (col.key !== 'deps') return
  const t = taskById.value.get(row.id)
  if (!t) return
  depsTask.value = t
  depsValue.value = [...t.dependsOn]
  depsPop.value?.show({ currentTarget: el } as unknown as Event, el)
}

function onDepsShow() {
  // preventScroll: a scroll would close the popover straight away.
  nextTick(() => document.querySelector<HTMLElement>('.deps-pop .p-listbox-filter')?.focus({ preventScroll: true }))
}

function onDepsHide() {
  const t = depsTask.value
  if (t && JSON.stringify(depsValue.value) !== JSON.stringify(t.dependsOn)) t.dependsOn = [...depsValue.value]
  depsTask.value = null
  tasksGrid.value?.focus()
}

const TASKS_HELP = 'For each team, effort is the work in person-days for one person alone, and max is the most people on it at '
  + 'once. People go to tasks by priority and move on when a task is done. Only the parallel share of the work splits '
  + 'between people: 20 person-days with 2 people at 80% takes 12 working days, not 10.'
</script>

<template>
  <div class="inputs">
    <div class="settings">
      <label class="field">
        Plan starts
        <i v-if="locked" v-tooltip.bottom="'Same as A'" class="pi pi-lock lock" />
        <DatePicker v-model="startDate" date-format="d M yy" show-icon icon-display="input" size="small"
                    :manual-input="false" :disabled="locked" class="start-picker" />
      </label>
      <label class="field">
        Parallel by default
        <i v-if="locked" v-tooltip.bottom="'Same as A'" class="pi pi-lock lock" />
        <InputNumber v-model="doc.parallelPct" :min="0" :max="100" suffix="%" :allow-empty="false" size="small"
                     :disabled="locked" input-class="parallel-input" aria-label="Default parallel share" />
        <i v-tooltip.bottom="PARALLEL_HELP" class="pi pi-info-circle ui-info" />
      </label>
      <span class="field">
        Holidays
        <i v-if="locked" v-tooltip.bottom="'Same as A'" class="pi pi-lock lock" />
        <HolidaysField :holidays="doc.holidays" :readonly="locked" />
      </span>
    </div>

    <div class="inputs-top">
      <section class="ui-card">
        <header class="ui-card-head"><h3>Teams</h3></header>
        <DataGrid ref="groupsGrid" :changed="base ? tipOf(groupDiff) : undefined" :base="base ? wasOf(groupDiff) : undefined" :reset="base ? resetGroup : undefined"
                  label="Teams" :columns="groupColumns" :rows="groupRows" :get="getGroup" :set="setGroup" :error="errorOf"
                  :hint="groupHint" :copy-text="groupCopy"
                  :readonly="readOnly ? allReadonly : undefined" :create="readOnly ? undefined : createGroup"
                  :remove="readOnly ? undefined : removeGroups" :move="readOnly ? undefined : moveGroups"
                  new-placeholder="Add a team" @edit-custom="editGroupCustom">
          <template #[`cell-${CHANGES_COL}`]="{ row }">
            <span class="deps">
              <span v-for="c in changeChips(groupById(row.id)!)" :key="c.key" class="dep">
                <strong>{{ c.delta }}</strong> {{ c.date }}
              </span>
            </span>
          </template>
        </DataGrid>
      </section>
      <section class="ui-card">
        <header class="ui-card-head">
          <h3>Projects</h3>
          <i v-if="mode === 'b'" v-tooltip.bottom="'Projects follow A. In B, priority, deadline, not before and In B can change.'" class="pi pi-lock ui-info" />
          <i v-else v-tooltip.bottom="'Priority decides who goes first when teams are busy.'" class="pi pi-info-circle ui-info" />
        </header>
        <DataGrid ref="projectsGrid" label="Projects" :columns="projectColumns" :rows="projectRows" :get="getProject"
                  :set="setProject" :error="errorOf" :readonly="projectReadonly"
                  :changed="base ? tipOf(projectDiff) : undefined" :base="base ? wasOf(projectDiff) : undefined"
                  :reset="base ? resetProject : undefined"
                  :create="locked ? undefined : createProject" :remove="locked ? undefined : removeProjects"
                  :move="locked ? undefined : moveProjects" new-placeholder="Add a project" />
      </section>
    </div>

    <section class="ui-card">
      <header class="ui-card-head">
        <h3>Tasks</h3>
        <i v-if="mode === 'b'" v-tooltip.bottom="'Names, order, done, waits for and parallel follow A.'" class="pi pi-lock ui-info" />
        <i v-else v-tooltip.bottom="TASKS_HELP" class="pi pi-info-circle ui-info" />
        <div class="ui-card-tools">
          <label v-if="hasDone" class="only-changed"><Checkbox v-model="hideDone" binary /> Hide done</label>
          <label v-if="mode === 'b'" class="only-changed"><Checkbox v-model="onlyChanged" binary /> Only changed rows</label>
          <span v-if="searchOpen" class="search">
            <i class="pi pi-search" />
            <input ref="searchInput" v-model="query" placeholder="Find a task" aria-label="Find a task"
                   @keydown.esc.prevent="closeSearch" />
            <button type="button" class="search-x" aria-label="Close search" @click="closeSearch"><i class="pi pi-times" /></button>
          </span>
          <Button v-else v-tooltip.bottom="'Find a task'" icon="pi pi-search" text severity="secondary" size="small"
                  aria-label="Find a task" @click="openSearch" />
          <Button v-tooltip.bottom="allCollapsed ? 'Expand all' : 'Collapse all'" text severity="secondary" size="small"
                  :icon="allCollapsed ? 'pi pi-angle-double-down' : 'pi pi-angle-double-up'"
                  :aria-label="allCollapsed ? 'Expand all' : 'Collapse all'" @click="toggleAll" />
          <Button v-tooltip.bottom="'Keyboard shortcuts'" icon="pi pi-question-circle" text severity="secondary" size="small"
                  aria-label="Keyboard shortcuts" @click="keysPop?.toggle($event)" />
        </div>
      </header>
      <p v-if="!doc.projects.length" class="empty">Add a project first.</p>
      <p v-else-if="query && !taskRows.length" class="empty">No task matches "{{ query }}".</p>
      <p v-else-if="onlyChanged && !taskRows.length" class="empty">No task differs from A.</p>
      <p v-else-if="hideDone && !taskRows.length" class="empty">Every task is done.</p>
      <DataGrid v-else ref="tasksGrid" :changed="base ? tipOf(taskDiff) : undefined" :base="base ? wasOf(taskDiff) : undefined"
                :reset="base ? resetTask : undefined"
                label="Tasks" :columns="taskColumns"
                :rows="taskRows" :get="getTask" :set="setTask" :readonly="taskReadonly" :idle="idleTask" :error="errorOf" :hint="taskHint"
                :copy-text="depsText" :create="locked ? undefined : createTask" :remove="locked ? undefined : removeTasks"
                :move="locked ? undefined : moveTasks" :row-actions="locked ? undefined : taskActions"
                new-placeholder="Add a task" max-height="calc(100vh - 220px)" @edit-custom="editCustom">
        <template #cell-deps="{ row }">
          <span class="deps">
            <span v-for="id in taskById.get(row.id)?.dependsOn ?? []" :key="id" class="dep"
                  :class="{ 'dep-done': taskById.get(id)?.done }">
              {{ taskById.get(id)?.name || '?' }}
            </span>
          </span>
        </template>
      </DataGrid>
    </section>

    <TeamSizePopover ref="sizePop" @hide="groupsGrid?.focus()" />

    <Popover ref="keysPop">
      <table class="keys">
        <tr v-for="([keys, what], i) in SHORTCUTS" :key="i">
          <td><template v-for="(k, j) in keys" :key="j"><kbd>{{ k }}</kbd>{{ ' ' }}</template></td>
          <td>{{ what }}</td>
        </tr>
      </table>
    </Popover>

    <Popover ref="depsPop" class="deps-pop" @show="onDepsShow" @hide="onDepsHide">
      <div class="deps-head">
        <strong>{{ depsTask?.name || 'This task' }}</strong> waits for
      </div>
      <Listbox v-model="depsValue" :options="depsOptions" option-group-label="label" option-group-children="items"
               option-label="label" option-value="value" option-disabled="disabled" multiple filter checkmark
               :meta-key-selection="false" filter-placeholder="Search tasks" scroll-height="18rem" class="deps-list">
        <template #empty>No other tasks yet.</template>
      </Listbox>
    </Popover>
  </div>
</template>

<style scoped>
.inputs { display: flex; flex-direction: column; gap: 16px; }
.settings { display: flex; align-items: center; gap: 22px; color: var(--p-text-muted-color); }
.field { display: inline-flex; align-items: center; gap: 8px; }
.start-picker { width: 10rem; }
.field :deep(.parallel-input) { width: 4.5rem; }
.lock { font-size: 0.75rem; }
.only-changed { display: inline-flex; align-items: center; gap: 6px; margin-right: 8px; font-size: 0.85rem; color: var(--p-text-muted-color); cursor: pointer; }
/* Teams as wide as their columns; projects take the rest. */
.inputs-top { display: grid; grid-template-columns: auto minmax(0, 1fr); gap: 16px; align-items: start; }
@media (max-width: 1280px) { .inputs-top { grid-template-columns: minmax(0, 1fr); } }
.empty { margin: 0; padding: 12px 16px 16px; color: var(--p-text-muted-color); border-top: 1px solid var(--p-content-border-color); }
.search {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  width: 15rem;
  height: 2rem;
  padding: 0 4px 0 10px;
  border: 1px solid var(--p-primary-color);
  border-radius: var(--radius);
  box-shadow: 0 0 0 1px var(--p-primary-color);
  color: var(--p-text-muted-color);
}
.search .pi { font-size: 0.8rem; }
.search input { flex: 1; min-width: 0; font: inherit; color: var(--p-text-color); background: transparent; border: 0; outline: 0; }
.search-x { display: grid; place-items: center; padding: 4px; color: inherit; background: transparent; border: 0; border-radius: var(--radius); cursor: pointer; }
.search-x:hover { color: var(--p-text-color); }
.keys { border-collapse: collapse; font-size: 0.8rem; }
.keys td { padding: 3px 6px; white-space: nowrap; }
.keys td:first-child { text-align: right; }
/* width 0 + min-width 100%: the chips never widen the column; what doesn't fit is cut off. */
.deps { display: flex; gap: 4px; overflow: hidden; width: 0; min-width: 100%; }
.dep {
  padding: 0 7px;
  white-space: nowrap;
  border-radius: var(--radius);
  background: var(--p-content-hover-background);
  border: 1px solid var(--p-content-border-color);
  font-size: 0.78rem;
}
.dep-done { color: var(--p-text-muted-color); text-decoration: line-through; }
.deps-head { margin-bottom: 8px; color: var(--p-text-muted-color); }
.deps-head strong { color: var(--p-text-color); }
.deps-list { width: 22rem; }
</style>
