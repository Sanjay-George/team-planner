<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, type Ref } from 'vue'
import Button from 'primevue/button'
import IconField from 'primevue/iconfield'
import InputIcon from 'primevue/inputicon'
import InputText from 'primevue/inputtext'
import SelectButton from 'primevue/selectbutton'
import type { AllocSegment, Group, GroupLoad, PlanResult, ProjectResult, ScenarioDoc, TaskResult } from '../../api'
import { DEFAULT_PARALLEL_PCT } from '../../lib/people'
import { formatDate, formatNumber, todayIso } from '../../lib/format'
import {
  busyWith, DAY_MS, isoOf, isoWeek, readiness, teamSlices, utc, utilisation, workCalendar,
  type Readiness, type TimelineLink, type TimelineMark,
} from './insights'
import TimelineOverview, { type OverviewBar } from './TimelineOverview.vue'

/**
 * Plan timeline. "By project": a row per task, with a lane per team showing how many people work on it at a time,
 * and the time it waits for a busy team. "By team": each team's load split by task. A team-load strip stays at the
 * bottom of the project view, and the overview strip at the top shows where in the plan you are.
 */
const props = defineProps<{
  result: PlanResult
  doc: ScenarioDoc
  /** Dates to cover at least, so two timelines line up (compare view). */
  range?: { from: string; to: string }
  /** Zoom and sideways scroll shared with another timeline. */
  link?: TimelineLink
  /** Badges on tasks and projects by id, such as "+3 d" in the compare view. */
  marks?: Map<string, TimelineMark>
  maxHeight?: string
  /** Leaves out the legend, for two timelines on one page. */
  compact?: boolean
  /** Leaves out the toolbar and overview too: the second of two linked timelines, steered by the first. */
  bare?: boolean
}>()
/** The selected task or project id. A parent can bind it to keep two timelines in step. */
const selected = defineModel<string | null>('selected', { default: null })

const LANE_H = 24
const MAX_PX = 60
const TEAM_PAD = 16
const TEAM_CH = 88
const FOOT_ROW = 32
const FOOT_CH = 22

function stored<T>(key: string, fallback: T, valid: (v: unknown) => boolean): Ref<T> {
  let value = fallback
  try {
    const raw = localStorage.getItem(`team-planner.timeline.${key}`)
    if (raw !== null && valid(JSON.parse(raw))) value = JSON.parse(raw)
  } catch { /* storage blocked */ }
  const r = ref(value) as Ref<T>
  watch(r, v => { try { localStorage.setItem(`team-planner.timeline.${key}`, JSON.stringify(v)) } catch { /* storage blocked */ } })
  return r
}

type View = 'project' | 'team'
const storedView = stored<View>('view', 'project', v => v === 'project' || v === 'team')
const view = computed<View>({
  get: () => (props.link?.view as View | undefined) ?? storedView.value,
  set: v => { storedView.value = v; if (props.link) props.link.view = v },
})
const labelW = stored('label-width', 320, v => typeof v === 'number' && v >= 200 && v <= 640)
const footerOpen = stored('footer-open', true, v => typeof v === 'boolean')
/** Scroller width; the label column gives way on narrow screens. */
const boxW = ref(1000)
const lw = computed(() => Math.min(labelW.value, Math.max(180, Math.round(boxW.value * 0.42))))
const viewOptions = [
  { label: 'By project', value: 'project', icon: 'pi pi-folder' },
  { label: 'By team', value: 'team', icon: 'pi pi-users' },
]

// ---- Time scale ----

const cal = computed(() => workCalendar(props.result.startDate))
const origin = computed(() => utc(props.range?.from ?? props.result.startDate) - 3 * DAY_MS)
const lastT = computed(() => {
  let max = Math.max(utc(props.result.startDate), props.range ? utc(props.range.to) : 0)
  const see = (d: string | null | undefined) => { if (d) max = Math.max(max, utc(d)) }
  props.result.tasks.forEach(t => { see(t.end); see(t.deadline) })
  props.result.projects.forEach(p => { see(p.finish); see(p.deadline) })
  return max + 14 * DAY_MS
})
const totalDays = computed(() => Math.ceil((lastT.value - origin.value) / DAY_MS))
const px = ref(8)
const width = computed(() => Math.ceil(totalDays.value * px.value))
const dayOf = (d: string) => (utc(d) - origin.value) / DAY_MS
const x = (d: string) => dayOf(d) * px.value
/** Right edge of an inclusive end date. */
const xEnd = (d: string) => x(d) + px.value

const monthFmt = new Intl.DateTimeFormat(undefined, { month: 'short', timeZone: 'UTC' })
const monthYearFmt = new Intl.DateTimeFormat(undefined, { month: 'short', year: 'numeric', timeZone: 'UTC' })
const longMonthYearFmt = new Intl.DateTimeFormat(undefined, { month: 'long', year: 'numeric', timeZone: 'UTC' })

interface Band { left: number; width: number; label: string; strong?: boolean }

function monthBands(): Band[] {
  const out: Band[] = []
  const s = new Date(origin.value)
  let t = Date.UTC(s.getUTCFullYear(), s.getUTCMonth(), 1)
  while (t < lastT.value) {
    const d = new Date(t)
    const next = Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + 1, 1)
    const left = Math.max(0, ((t - origin.value) / DAY_MS) * px.value)
    const w = ((Math.min(next, lastT.value) - origin.value) / DAY_MS) * px.value - left
    out.push({ left, width: w, label: '', strong: d.getUTCMonth() === 0 })
    // Labels stick to the left edge while scrolling, so they must fit their month.
    out[out.length - 1].label = px.value >= 2.5
      ? w >= 150 ? longMonthYearFmt.format(d) : w >= 96 ? monthYearFmt.format(d) : w >= 48 ? monthFmt.format(d) : ''
      : w >= 40 ? monthFmt.format(d) : w >= 16 ? monthFmt.format(d)[0] : ''
    t = next
  }
  return out
}

/** Top tier: months, or years when zoomed far out. Bottom tier: days, weeks or months. */
const axis = computed(() => {
  const p = px.value
  const months = monthBands()
  if (p < 2.5) {
    const years: Band[] = []
    for (let y = new Date(origin.value).getUTCFullYear(); Date.UTC(y, 0, 1) < lastT.value; y++) {
      const left = Math.max(0, ((Date.UTC(y, 0, 1) - origin.value) / DAY_MS) * p)
      const right = ((Math.min(Date.UTC(y + 1, 0, 1), lastT.value) - origin.value) / DAY_MS) * p
      years.push({ left, width: right - left, label: right - left >= 40 ? String(y) : '', strong: true })
    }
    return { top: years, bottom: months }
  }
  const step = p >= 18 ? 1 : 7
  let t = origin.value
  if (step === 7) while (new Date(t).getUTCDay() !== 1) t += DAY_MS
  const dayFmt = new Intl.DateTimeFormat(undefined, { day: 'numeric', timeZone: 'UTC' })
  const weekdayFmt = new Intl.DateTimeFormat(undefined, { weekday: 'narrow', day: 'numeric', timeZone: 'UTC' })
  const ticks: Band[] = []
  for (; t < lastT.value; t += step * DAY_MS) {
    const d = isoOf(t)
    const label = step === 1 ? (p >= 34 ? weekdayFmt : dayFmt).format(new Date(t))
      : 7 * p >= 70 ? `${dayFmt.format(new Date(t))} · W${isoWeek(d)}` : dayFmt.format(new Date(t))
    ticks.push({ left: dayOf(d) * p, width: step * p, label })
  }
  return { top: months, bottom: ticks }
})

const weekends = computed(() => {
  if (px.value < 3) return []
  const out: number[] = []
  let t = origin.value
  while (new Date(t).getUTCDay() !== 6) t += DAY_MS
  for (; t < lastT.value; t += 7 * DAY_MS) out.push(((t - origin.value) / DAY_MS) * px.value)
  return out
})

const startX = computed(() => x(props.result.startDate))
const today = todayIso()
const todayX = computed(() => (utc(today) >= origin.value && utc(today) < lastT.value ? x(today) + px.value / 2 : null))

// ---- Data ----

/** {@code next}: start of the following segment when it continues on the next working day (draw through the weekend). */
interface Seg { from: string; to: string; fromDay: number; toDay: number; people: number; next?: string }

/** Joins back-to-back segments with the same number of people (the simulator splits at every event). */
function merge(allocs: AllocSegment[], groupId: string): Seg[] {
  const out: Seg[] = []
  for (const a of allocs.filter(s => s.groupId === groupId).sort((p, q) => p.fromDay - q.fromDay)) {
    const last = out[out.length - 1]
    if (last && last.toDay + 1 === a.fromDay && Math.abs(last.people - a.people) < 1e-9) {
      last.to = a.to
      last.toDay = a.toDay
    } else {
      out.push({ from: a.from, to: a.to, fromDay: a.fromDay, toDay: a.toDay, people: a.people })
    }
  }
  return linkNext(out)
}

/** Marks segments followed directly (next working day) by another one, so no weekend gap is drawn between them. */
function linkNext<T extends { fromDay: number; toDay: number; from: string; next?: string }>(segs: T[]): T[] {
  for (let i = 0; i + 1 < segs.length; i++) {
    if (segs[i + 1].fromDay === segs[i].toDay + 1) segs[i].next = segs[i + 1].from
  }
  return segs
}

/** Right edge of a segment, running up to the next one across a weekend. */
const segEnd = (s: { to: string; next?: string }) => (s.next ? x(s.next) : xEnd(s.to))

const groups = computed(() => props.doc.groups)
const docTask = (id: string) => props.doc.tasks.find(t => t.id === id)
const projectColor = (id: string) => props.doc.projects.find(p => p.id === id)?.color || '#64748b'
const projectName = (id: string) => props.result.projects.find(p => p.projectId === id)?.name || ''
const ready = computed(() => readiness(props.result, props.doc))
const resultById = computed(() => new Map(props.result.tasks.map(t => [t.taskId, t])))

const ownQuery = ref('')
const query = computed({
  get: () => (props.link ? props.link.query ?? '' : ownQuery.value),
  set: v => { if (props.link) props.link.query = v; else ownQuery.value = v },
})
const q = computed(() => query.value.trim().toLowerCase())
const matches = (t: TaskResult) => !q.value || t.name.toLowerCase().includes(q.value) || projectName(t.projectId).toLowerCase().includes(q.value)

/** A stretch where one of a task's teams has nobody on it although the task could run: waiting to start, or paused. */
interface Gap { fromDay: number; toDay: number }
/** One per team in every task row, in team order, so a team is always on the same line; empty when it has no part. */
interface Lane { group: Group; segs: Seg[]; gaps: Gap[] }

/** Gaps of one team's part: from the day the task could start to the team's first people, and between its stretches. */
function gapsOf(segs: Seg[], readyDay: number | null): Gap[] {
  const out: Gap[] = []
  if (readyDay !== null && segs.length && segs[0].fromDay > readyDay) out.push({ fromDay: readyDay, toDay: segs[0].fromDay - 1 })
  for (let i = 0; i + 1 < segs.length; i++) {
    if (segs[i + 1].fromDay > segs[i].toDay + 1) out.push({ fromDay: segs[i].toDay + 1, toDay: segs[i + 1].fromDay - 1 })
  }
  return out
}
type Row =
  | { kind: 'project'; id: string; project: ProjectResult; color: string; count: number; height: number }
  | { kind: 'task'; id: string; task: TaskResult; color: string; lanes: Lane[]; wait?: Readiness; height: number }
  | { kind: 'team'; id: string; load: GroupLoad; count: number; busy: number | null; height: number }
  | { kind: 'teamtask'; id: string; task: TaskResult; color: string; group: Group; segs: Seg[]; height: number }

const ownCollapsed = ref(new Set<string>())
/** Collapsed project or team row ids. Linked timelines share them by key, since their ids differ. */
const collapsed = computed<Set<string>>({
  get: () => {
    const keys = props.link?.collapsed
    return keys ? new Set(groupIds.value.filter(id => keys.has(groupKey(id)))) : ownCollapsed.value
  },
  set: s => {
    const keys = props.link?.collapsed
    if (!keys) { ownCollapsed.value = s; return }
    const mine = new Set(groupIds.value.map(groupKey))
    props.link!.collapsed = new Set([...[...keys].filter(k => !mine.has(k)), ...[...s].map(groupKey)])
  },
})
function groupKey(id: string) {
  if (!id.startsWith('team:')) return props.result.projects.find(p => p.projectId === id)?.projectKey ?? id
  return `team:${props.result.groups.find(g => `team:${g.groupId}` === id)?.groupKey ?? id}`
}
function toggle(id: string) {
  const s = new Set(collapsed.value)
  if (s.has(id)) s.delete(id)
  else s.add(id)
  collapsed.value = s
}
const groupIds = computed(() => (view.value === 'project' ? props.result.projects.map(p => p.projectId) : props.result.groups.map(g => `team:${g.groupId}`)))
const allCollapsed = computed(() => groupIds.value.length > 0 && groupIds.value.every(id => collapsed.value.has(id)))
function toggleAll() {
  collapsed.value = allCollapsed.value ? new Set() : new Set(groupIds.value)
}

const rows = computed<Row[]>(() => {
  const out: Row[] = []
  if (view.value === 'project') {
    for (const p of props.result.projects) {
      const tasks = props.result.tasks.filter(t => t.projectId === p.projectId && matches(t))
      if (q.value && !tasks.length) continue
      const color = projectColor(p.projectId)
      out.push({ kind: 'project', id: p.projectId, project: p, color, count: tasks.length, height: 42 })
      if (collapsed.value.has(p.projectId) && !q.value) continue
      for (const t of tasks) {
        const wait = ready.value.get(t.taskId)
        const lanes = groups.value.map(g => {
          const segs = merge(t.allocations, g.id)
          return { group: g, segs, gaps: gapsOf(segs, wait?.readyDay ?? t.startDay) }
        })
        out.push({ kind: 'task', id: t.taskId, task: t, color, lanes, wait, height: Math.max(38, 10 + lanes.length * LANE_H) })
      }
    }
  } else {
    for (const load of props.result.groups) {
      const group = groups.value.find(g => g.id === load.groupId)
      const tasks = props.result.tasks
        .map(t => ({ t, segs: merge(t.allocations, load.groupId) }))
        .filter(x => x.segs.length && matches(x.t))
        .sort((a, b) => (a.t.startDay ?? 0) - (b.t.startDay ?? 0))
      const id = `team:${load.groupId}`
      out.push({ kind: 'team', id, load, count: tasks.length, busy: utilisation(props.result, load.groupId), height: TEAM_PAD + TEAM_CH + 12 })
      if ((collapsed.value.has(id) && !q.value) || !group) continue
      for (const { t, segs } of tasks) {
        out.push({ kind: 'teamtask', id: `${load.groupId}:${t.taskId}`, task: t, color: projectColor(t.projectId), group, segs, height: 34 })
      }
    }
  }
  return out
})

const tops = computed(() => {
  const m = new Map<string, number>()
  let y = 0
  for (const r of rows.value) {
    m.set(r.id, y)
    y += r.height
  }
  return { map: m, total: y }
})
const matchCount = computed(() => (q.value ? props.result.tasks.filter(matches).length : 0))

/** Project deadlines as lines through the project's rows. */
const deadlineLines = computed(() => {
  if (view.value !== 'project') return []
  return props.result.projects.filter(p => p.deadline && tops.value.map.has(p.projectId)).map(p => {
    const top = tops.value.map.get(p.projectId)!
    let bottom = top
    for (const r of rows.value) {
      if ((r.kind === 'project' && r.id === p.projectId) || (r.kind === 'task' && r.task.projectId === p.projectId)) {
        bottom = tops.value.map.get(r.id)! + r.height
      }
    }
    return { x: xEnd(p.deadline!), top, bottom, late: !!p.lateDays }
  })
})

// ---- Text ----

const people = (n: number) => `${formatNumber(n)} ${n === 1 ? 'person' : 'people'}`
const peopleShort = (n: number) => formatNumber(n)
const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`
const shortFmt = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short', timeZone: 'UTC' })
const short = (d: string) => shortFmt.format(new Date(utc(d)))
const pillFmt = new Intl.DateTimeFormat(undefined, { weekday: 'short', day: 'numeric', month: 'short', timeZone: 'UTC' })
const workingDays = (s: Seg) => s.toDay - s.fromDay + 1
const parallelOf = (t: TaskResult) => docTask(t.taskId)?.parallelPct ?? props.doc.parallelPct ?? DEFAULT_PARALLEL_PCT
const names = (list: string[], max = 3) =>
  list.length <= max ? list.join(', ') : `${list.slice(0, max).join(', ')} and ${list.length - max} more`

/** The people on a stretch; the first stretch of a team also names the team when there is room. */
function segLabel(s: Seg, team?: string) {
  const w = segEnd(s) - x(s.from)
  const named = team && `${team} · ${people(s.people)}`
  if (named && w >= named.length * 7 + 16) return named
  if (w >= 76) return people(s.people)
  if (w >= 18) return peopleShort(s.people)
  return ''
}

function readyText(r: Readiness) {
  const when = formatDate(r.ready)
  if (r.because.kind === 'after') return `${when}, when ${names(r.because.names)} ${r.because.names.length === 1 ? 'is' : 'are'} done`
  if (r.because.kind === 'notBefore') return `${when}, the project's "not before" date`
  return `${when}, the plan start`
}
const waitText = (r: Readiness) =>
  `${plural(r.waited, 'working day')}: ${names(r.busyTeams)} ${r.busyTeams.length === 1 ? 'was' : 'were'} fully booked`

// ---- Focus, dependencies ----

const hovered = ref<string | null>(null)
const focusId = computed(() => selected.value ?? hovered.value)
let selfSelect = false

/** Selects from inside this timeline (an outside change also scrolls to the item). */
function pick(id: string | null) {
  if (selected.value === id) return
  selfSelect = true
  selected.value = id
}

watch(selected, id => {
  if (selfSelect) { selfSelect = false; return }
  if (id) nextTick(() => scrollToItem(id, !props.link))
})

/** Hover: direct dependencies. Selected: the whole chain before and after the task. A project: its tasks. */
const related = computed(() => {
  const id = focusId.value
  if (!id) return null
  if (props.doc.projects.some(p => p.id === id)) {
    return { all: new Set([id, ...props.doc.tasks.filter(t => t.projectId === id).map(t => t.id)]) }
  }
  const preds = new Set<string>(), succs = new Set<string>()
  const deep = selected.value === id
  const walk = (start: string, next: (t: string) => string[], into: Set<string>) => {
    const stack = [start]
    while (stack.length) {
      for (const n of next(stack.pop()!)) {
        if (!into.has(n)) { into.add(n); if (deep) stack.push(n) }
      }
    }
  }
  walk(id, t => docTask(t)?.dependsOn ?? [], preds)
  walk(id, t => props.doc.tasks.filter(x => x.dependsOn.includes(t)).map(x => x.id), succs)
  return { all: new Set([id, ...preds, ...succs]) }
})

const arrows = computed(() => {
  const rel = related.value
  if (!rel || view.value !== 'project') return []
  const id = focusId.value!
  const deep = selected.value === id
  const mid = (taskId: string) => {
    const top = tops.value.map.get(taskId)
    const row = rows.value.find(r => r.id === taskId)
    return top === undefined || !row ? undefined : top + row.height / 2
  }
  const out: string[] = []
  for (const to of rel.all) {
    for (const from of docTask(to)?.dependsOn ?? []) {
      if (!rel.all.has(from) || (!deep && from !== id && to !== id)) continue
      const a = resultById.value.get(from), b = resultById.value.get(to)
      const y1 = mid(from), y2 = mid(to)
      if (!a?.end || !b?.start || y1 === undefined || y2 === undefined) continue
      const x1 = xEnd(a.end), x2 = x(b.start)
      const bend = Math.max(18, Math.abs(x2 - x1) / 2)
      out.push(`M ${x1} ${y1} C ${x1 + bend} ${y1}, ${x2 - bend} ${y2}, ${x2 - 1} ${y2}`)
    }
  }
  return out
})

const isDim = (row: Row) => {
  const rel = related.value
  if (!rel) return false
  if (row.kind === 'task' || row.kind === 'teamtask') return !rel.all.has(row.task.taskId)
  return false
}

function onTaskClick(id: string) {
  if (dragMoved) return
  pick(selected.value === id ? null : id)
}

function onBodyClick(e: MouseEvent) {
  if (dragMoved) return
  if (!(e.target as HTMLElement).closest('.tl-task-span, .tl-label-task, .tl-gap, .tl-seg, .tl-label-teamtask, .stack-part, .tl-span')) {
    pick(null)
  }
}

const markOf = (id: string) => props.marks?.get(id)

// ---- Tooltip ----

interface TipLine { label: string; text: string; strong?: boolean; bad?: boolean; warn?: boolean }
interface Tip { x: number; y: number; title: string; subtitle?: string; color?: string; lines: TipLine[]; foot?: string }
const tip = ref<Tip | null>(null)

function describe(segs: Seg[]) {
  if (segs.length === 1) {
    const s = segs[0]
    return `${people(s.people)}, ${short(s.from)} – ${short(s.to)} (${plural(workingDays(s), 'working day')})`
  }
  return segs.map(s => `${people(s.people)} ${short(s.from)} – ${short(s.to)}`).join(', then ')
}

function taskTip(e: MouseEvent, t: TaskResult, focusGroup?: string): Tip {
  const lines: TipLine[] = []
  if (t.start && t.end && t.startDay !== null && t.endDay !== null) {
    lines.push({ label: 'When', text: `${formatDate(t.start)} – ${formatDate(t.end)} · ${plural(t.endDay - t.startDay + 1, 'working day')}`, strong: true })
  } else {
    lines.push({ label: 'When', text: "Can't be planned (a team has no people, or more than 5 years of work).", bad: true })
  }
  const task = docTask(t.taskId)
  for (const g of groups.value) {
    const segs = merge(t.allocations, g.id)
    if (!segs.length) continue
    const d = task?.demands.find(x => x.groupId === g.id)
    const slowed = d && segs.some(s => s.people < d.people - 1e-9)
    const used = segs.reduce((sum, x) => sum + x.people * workingDays(x), 0)
    const work = d
      ? ` · ${formatNumber(d.effort)} person-days, max ${peopleShort(d.people)}`
        + (slowed ? ` (fewer while ${g.name || 'the team'} is busy elsewhere)` : '')
        + (used > d.effort + 1e-9 ? ` · at ${parallelOf(t)}% parallel, uses ${formatNumber(used)} of the team's time` : '')
      : ''
    lines.push({ label: g.name || 'Team', text: describe(segs) + work, strong: focusGroup === g.id })
  }
  const r = ready.value.get(t.taskId)
  if (r) {
    lines.push({ label: 'Can start', text: readyText(r) })
    if (r.waited) {
      lines.push({ label: 'Waits', text: `${waitText(r)}${r.busyWith.length ? ` with ${names(r.busyWith)}` : ''}`, warn: true })
    }
  }
  const deps = task?.dependsOn ?? []
  if (deps.length > 1) lines.push({ label: 'Waits for', text: deps.map(id => docTask(id)?.name || '?').join(', ') })
  if (t.deadline) {
    const late = t.lateDays ?? 0
    lines.push({ label: 'Deadline', text: `${formatDate(t.deadline)} · ${late ? `${plural(late, 'working day')} late` : 'on time'}`, bad: late > 0 })
  }
  const foot = view.value === 'project'
    ? (selected.value === t.taskId ? 'Click again to clear · double-click to zoom in' : 'Click to trace everything it waits for · double-click to zoom in')
    : undefined
  return { x: e.clientX, y: e.clientY, title: t.name, subtitle: projectName(t.projectId), color: projectColor(t.projectId), lines, foot }
}

function gapTip(e: MouseEvent, t: TaskResult, group: Group, gap: Gap, r?: Readiness): Tip {
  const days = gap.toDay - gap.fromDay + 1
  const others = busyWith(props.result, [group.id], gap.fromDay, gap.toDay, t.taskId)
  const started = isPause(t, group, gap)
  const lines: TipLine[] = [
    ...(!started && r ? [{ label: 'Can start', text: readyText(r) }] : []),
    { label: 'When', text: `${formatDate(dateOfDay(gap.fromDay))} – ${formatDate(dateOfDay(gap.toDay))} · ${plural(days, 'working day')}`, strong: true },
    { label: 'Why', text: `${group.name || 'The team'} was fully booked`, warn: true },
  ]
  if (others.length) lines.push({ label: 'Busy with', text: names(others, 5) })
  return {
    x: e.clientX, y: e.clientY, title: `${t.name}: ${group.name || 'team'} ${started ? 'paused' : 'not started yet'}`,
    color: projectColor(t.projectId), lines, foot: 'Tasks higher in the list, or in a higher-priority project, get people first.',
  }
}

/** A gap after the team's first people (paused), rather than before them (waiting to start). */
const isPause = (t: TaskResult, group: Group, gap: Gap) =>
  t.allocations.some(a => a.groupId === group.id && a.toDay < gap.fromDay)

function gapText(row: Extract<Row, { kind: 'task' }>, lane: Lane, gap: Gap) {
  const days = gap.toDay - gap.fromDay + 1
  const w = x(dateOfDay(gap.toDay + 1)) - x(dateOfDay(gap.fromDay))
  if (w < 64) return ''
  return `${isPause(row.task, lane.group, gap) ? 'paused' : 'waits'} ${days} d`
}

function projectTip(e: MouseEvent, p: ProjectResult): Tip {
  const lines: TipLine[] = [{ label: 'Priority', text: `P${p.priority}` }]
  if (p.start && p.finish) lines.push({ label: 'When', text: `${formatDate(p.start)} – ${formatDate(p.finish)}`, strong: true })
  if (p.deadline) {
    const late = p.lateDays ?? 0
    lines.push({ label: 'Deadline', text: `${formatDate(p.deadline)} · ${late ? `${plural(late, 'working day')} late` : 'on time'}`, bad: late > 0 })
  }
  return { x: e.clientX, y: e.clientY, title: p.name, color: projectColor(p.projectId), lines, foot: 'Double-click to zoom to the project' }
}

/** Load on a date, and which tasks use the team then with how many people. */
function teamTip(e: MouseEvent, load: GroupLoad, focusTask?: string): Tip | null {
  const date = dateAt(e.clientX)
  if (!date) return null
  const seg = load.load.find(s => s.from <= date && date <= s.to)
  const dow = new Date(utc(date)).getUTCDay()
  const lines: TipLine[] = []
  if (dow === 0 || dow === 6) {
    lines.push({ label: formatDate(date), text: 'Weekend' })
  } else {
    const busy = seg?.people ?? 0
    const pct = load.capacity > 0 ? Math.round((busy / load.capacity) * 100) : 0
    lines.push({ label: formatDate(date), text: `${people(busy)} of ${formatNumber(load.capacity)} busy (${pct}%)`, strong: true })
    for (const t of props.result.tasks) {
      const a = t.allocations.find(s => s.groupId === load.groupId && s.from <= date && date <= s.to)
      if (a) lines.push({ label: t.name, text: `${people(a.people)} · ${projectName(t.projectId)}`, strong: t.taskId === focusTask })
    }
    if (busy < load.capacity - 1e-9) lines.push({ label: 'Free', text: people(+(load.capacity - busy).toFixed(2)) })
  }
  return { x: e.clientX, y: e.clientY, title: load.name, subtitle: `Team of ${people(load.capacity)}`, lines }
}

/** Over a task bar: the tooltip for the pause under the pointer, or for the task with the lane's team highlighted. */
function onTaskMove(e: MouseEvent, row: Extract<Row, { kind: 'task' }>) {
  const target = e.target as HTMLElement
  const groupId = target.closest<HTMLElement>('[data-group]')?.dataset.group
  const lane = row.lanes.find(l => l.group.id === groupId)
  const gap = target.dataset.gap !== undefined ? lane?.gaps[Number(target.dataset.gap)] : undefined
  tip.value = lane && gap ? gapTip(e, row.task, lane.group, gap, row.wait) : taskTip(e, row.task, groupId)
}

function onTeamMove(e: MouseEvent, load: GroupLoad) {
  const taskId = (e.target as Element).getAttribute('data-task') ?? undefined
  tip.value = teamTip(e, load, taskId)
  hovered.value = taskId ?? null
}

const tipStyle = computed(() => {
  const t = tip.value
  if (!t) return {}
  const left = t.x + 400 > window.innerWidth ? Math.max(8, t.x - 396) : t.x + 16
  const top = t.y + 260 > window.innerHeight ? Math.max(8, t.y - 240) : t.y + 18
  return { left: `${left}px`, top: `${top}px` }
})

// ---- Team charts ----

const dateOfDay = (i: number) => cal.value.dateOf(i)

/** Stacked load per team, one rectangle per task and stretch, in chart coordinates (0 at the top of the chart). */
const teamCharts = computed(() => {
  const out = new Map<string, { rects: { x: number; w: number; y: number; h: number; color: string; taskId: string }[]; grid: number[] }>()
  if (view.value !== 'team') return out
  for (const load of props.result.groups) {
    const cap = load.capacity
    const rects: { x: number; w: number; y: number; h: number; color: string; taskId: string }[] = []
    if (cap > 0) {
      const slices = teamSlices(props.result, load.groupId)
      slices.forEach((s, i) => {
        const x0 = x(dateOfDay(s.fromDay))
        const x1 = slices[i + 1]?.fromDay === s.toDay + 1 ? x(dateOfDay(s.toDay + 1)) : xEnd(dateOfDay(s.toDay))
        for (const part of s.parts) {
          const h = (TEAM_CH * part.people) / cap
          rects.push({ x: x0, w: x1 - x0, y: TEAM_CH - (TEAM_CH * part.y0) / cap - h, h, color: projectColor(part.projectId), taskId: part.taskId })
        }
      })
    }
    const grid = cap > 1 && cap <= 24 ? Array.from({ length: Math.ceil(cap) - 1 }, (_, i) => TEAM_CH - (TEAM_CH * (i + 1)) / cap) : []
    out.set(load.groupId, { rects, grid })
  }
  return out
})

const loadSegs = (load: GroupLoad) => linkNext(load.load.map(s => ({ ...s, next: undefined as string | undefined })))
function loadPath(load: GroupLoad, h: number, onlyFull = false) {
  if (!(load.capacity > 0)) return ''
  const yOf = (busy: number) => h * (1 - Math.min(1, busy / load.capacity))
  return loadSegs(load).filter(s => !onlyFull || s.people >= load.capacity - 1e-9)
    .map(s => `M ${x(s.from)} ${h} V ${yOf(s.people)} H ${segEnd(s)} V ${h} Z`).join(' ')
}
const footer = computed(() => props.result.groups.map(load => ({
  load, busy: utilisation(props.result, load.groupId), area: loadPath(load, FOOT_CH), full: loadPath(load, FOOT_CH, true),
})))
const footerH = computed(() => (view.value === 'project' && footer.value.length ? 30 + (footerOpen.value ? footer.value.length * FOOT_ROW : 0) : 0))

// ---- Crosshair ----

const scroller = ref<HTMLElement>()
const hoverDay = ref<number | null>(null)
let hoverFrame = 0
let lastMove: MouseEvent | null = null

function dateAt(clientX: number): string | null {
  const el = scroller.value
  if (!el) return null
  const tx = clientX - el.getBoundingClientRect().left - lw.value + el.scrollLeft
  if (clientX - el.getBoundingClientRect().left < lw.value) return null
  return isoOf(origin.value + Math.floor(tx / px.value) * DAY_MS)
}

function onHover(e: MouseEvent) {
  lastMove = e
  if (hoverFrame) return
  hoverFrame = requestAnimationFrame(() => {
    hoverFrame = 0
    const d = lastMove && !drag ? dateAt(lastMove.clientX) : null
    hoverDay.value = d ? dayOf(d) : null
  })
}
const hoverDate = computed(() => (hoverDay.value === null ? null : isoOf(origin.value + hoverDay.value * DAY_MS)))
const hoverLabel = computed(() => (hoverDate.value ? `${pillFmt.format(new Date(utc(hoverDate.value)))} · W${isoWeek(hoverDate.value)}` : ''))
function footerReadout(load: GroupLoad, busy: number | null) {
  const d = hoverDate.value
  if (!d) return busy === null ? '' : `${Math.round(busy * 100)}% busy`
  const dow = new Date(utc(d)).getUTCDay()
  if (dow === 0 || dow === 6) return 'weekend'
  const now = load.load.find(s => s.from <= d && d <= s.to)?.people ?? 0
  return `${peopleShort(now)} of ${formatNumber(load.capacity)} busy`
}

function onLeave() {
  tip.value = null
  hovered.value = null
  hoverDay.value = null
  lastMove = null
}

// ---- Scrolling and zoom ----

const scrollLeft = ref(0)
const viewW = ref(800)
const fitPx = computed(() => Math.min(40, Math.max(0.2, (viewW.value - 16) / totalDays.value)))
const minPx = fitPx
const clampPx = (p: number) => Math.min(MAX_PX, Math.max(minPx.value, p))

type Preset = 'month' | 'quarter' | 'half' | 'all'
const preset = ref<Preset | null>('all')
const presetDays: Record<Exclude<Preset, 'all'>, number> = { month: 31, quarter: 92, half: 183 }
const presetOptions = [
  { label: 'Month', value: 'month' }, { label: 'Quarter', value: 'quarter' },
  { label: 'Half year', value: 'half' }, { label: 'All', value: 'all' },
]

let anim = 0
/** Zooms to {@code target}, keeping the date at {@code anchor} (px from the visible track's left edge) in place. */
function zoomTo(target: number, anchor?: number, animate = true) {
  const el = scroller.value
  if (!el) return
  cancelAnimationFrame(anim)
  stopInertia()
  target = clampPx(target)
  const ax = anchor ?? viewW.value / 2
  const day = (el.scrollLeft + ax) / px.value
  const apply = (p: number) => {
    px.value = p
    nextTick(() => setScroll(el, day * p - ax))
  }
  if (!animate || Math.abs(Math.log(target / px.value)) < 0.01) return apply(target)
  const from = px.value, t0 = performance.now()
  const step = (now: number) => {
    const f = Math.min(1, (now - t0) / 220), k = 1 - (1 - f) ** 3
    apply(Math.exp(Math.log(from) + (Math.log(target) - Math.log(from)) * k))
    if (f < 1) anim = requestAnimationFrame(step)
  }
  anim = requestAnimationFrame(step)
}

/** Shows {@code days} days from {@code startDay} (days from the timeline's origin). */
function showRange(startDay: number, days: number, animate = true) {
  const el = scroller.value
  if (!el) return
  cancelAnimationFrame(anim)
  stopInertia()
  const toPx = clampPx(viewW.value / days)
  const fromPx = px.value, fromStart = el.scrollLeft / px.value, t0 = performance.now()
  const apply = (p: number, s: number) => {
    px.value = p
    nextTick(() => setScroll(el, s * p))
  }
  if (!animate) return apply(toPx, startDay)
  const step = (now: number) => {
    const f = Math.min(1, (now - t0) / 260), k = 1 - (1 - f) ** 3
    apply(Math.exp(Math.log(fromPx) + (Math.log(toPx) - Math.log(fromPx)) * k), fromStart + (startDay - fromStart) * k)
    if (f < 1) anim = requestAnimationFrame(step)
  }
  anim = requestAnimationFrame(step)
}

function manualZoom(target: number, anchor?: number, animate = true) {
  preset.value = null
  zoomTo(target, anchor, animate)
}

function choosePreset(p: Preset | null) {
  if (!p) return
  preset.value = p
  if (p === 'all') fit(true)
  else zoomTo(viewW.value / presetDays[p], 0) // keep the left edge, so "All" → "Month" shows the start
}

function fit(animate = false) {
  preset.value = 'all'
  showRange(0, viewW.value / fitPx.value, animate)
}

function zoomToSpan(from: string, to: string) {
  preset.value = null
  const days = dayOf(to) + 1 - dayOf(from)
  const pad = Math.max(2, days * 0.15)
  showRange(dayOf(from) - pad, days + 2 * pad)
}

function onOverview(start: number, days: number) {
  preset.value = null
  const el = scroller.value
  if (!el) return
  cancelAnimationFrame(anim)
  stopInertia()
  const p = clampPx(viewW.value / days)
  if (p !== px.value) px.value = p
  nextTick(() => setScroll(el, start * p))
}

function onWheel(e: WheelEvent) {
  const el = scroller.value
  if (!el) return
  const overAxis = !!(e.target as HTMLElement).closest('.tl-axis-row')
  if (!(e.ctrlKey || e.metaKey) && !(overAxis && Math.abs(e.deltaY) > Math.abs(e.deltaX))) return
  e.preventDefault()
  const ax = e.clientX - el.getBoundingClientRect().left - lw.value
  manualZoom(px.value * Math.exp(-Math.max(-50, Math.min(50, e.deltaY)) * 0.008), Math.max(0, ax), false)
}

// Safari sends pinch as gesture events rather than ctrl+wheel.
let gestureStart = 0
function onGestureStart(e: Event) { e.preventDefault(); gestureStart = px.value }
function onGestureChange(e: Event) {
  e.preventDefault()
  const g = e as Event & { scale: number; clientX: number }
  const el = scroller.value
  if (!el) return
  manualZoom(gestureStart * g.scale, g.clientX - el.getBoundingClientRect().left - lw.value, false)
}

// Drag to pan, with a little momentum when let go.
let drag: { x: number; y: number; left: number; top: number; id: number } | null = null
let dragMoved = false
let samples: { t: number; x: number; y: number }[] = []
let inertia = 0

function stopInertia() {
  cancelAnimationFrame(inertia)
  inertia = 0
}

function onPointerDown(e: PointerEvent) {
  if (e.button !== 0 || !scroller.value) return
  if ((e.target as HTMLElement).closest('button, input, .tl-corner')) return
  stopInertia()
  cancelAnimationFrame(anim)
  drag = { x: e.clientX, y: e.clientY, left: scroller.value.scrollLeft, top: scroller.value.scrollTop, id: e.pointerId }
  samples = [{ t: e.timeStamp, x: e.clientX, y: e.clientY }]
  dragMoved = false
}

function onPointerMove(e: PointerEvent) {
  if (!drag || !scroller.value) return
  const dx = e.clientX - drag.x, dy = e.clientY - drag.y
  if (!dragMoved && Math.hypot(dx, dy) < 4) return
  if (!dragMoved) {
    dragMoved = true
    tip.value = null
    hoverDay.value = null
    try { scroller.value.setPointerCapture(drag.id) } catch { /* pointer already gone */ }
    scroller.value.classList.add('dragging')
  }
  scroller.value.scrollLeft = drag.left - dx
  scroller.value.scrollTop = drag.top - dy
  samples.push({ t: e.timeStamp, x: e.clientX, y: e.clientY })
  if (samples.length > 6) samples.shift()
}

function onPointerUp(e: PointerEvent) {
  const el = scroller.value
  if (dragMoved && el && drag) {
    if (el.hasPointerCapture(drag.id)) el.releasePointerCapture(drag.id)
    el.classList.remove('dragging')
    // Let the click that follows the drag see dragMoved, then reset.
    setTimeout(() => (dragMoved = false))
    const recent = samples.filter(s => e.timeStamp - s.t < 90)
    if (recent.length >= 2) {
      const a = recent[0], b = recent[recent.length - 1]
      const dt = Math.max(1, b.t - a.t)
      let vx = (b.x - a.x) / dt, vy = (b.y - a.y) / dt
      if (Math.hypot(vx, vy) > 0.25) {
        let prev = performance.now()
        const step = (now: number) => {
          const ms = now - prev
          prev = now
          el.scrollLeft -= vx * ms
          el.scrollTop -= vy * ms
          const decay = Math.pow(0.992, ms)
          vx *= decay
          vy *= decay
          inertia = Math.hypot(vx, vy) > 0.02 ? requestAnimationFrame(step) : 0
        }
        inertia = requestAnimationFrame(step)
      }
    }
  }
  drag = null
}

/** Scrolls and updates the overview right away (the scroll event can come a frame later). */
function setScroll(el: HTMLElement, left: number) {
  el.scrollLeft = left
  scrollLeft.value = el.scrollLeft
}

function onScroll() {
  if (scroller.value) scrollLeft.value = scroller.value.scrollLeft
}

// Label column width, dragged at the corner's edge.
let resize: { x: number; w: number } | null = null
function onResizeDown(e: PointerEvent) {
  resize = { x: e.clientX, w: lw.value }
  ;(e.target as HTMLElement).setPointerCapture(e.pointerId)
  e.preventDefault()
}
function onResizeMove(e: PointerEvent) {
  if (resize) labelW.value = Math.round(Math.min(640, Math.max(200, resize.w + e.clientX - resize.x)))
}
function onResizeUp() { resize = null }

// ---- Full screen, keys, search ----

const full = ref(false)
const search = ref<{ $el: HTMLElement } | null>(null)
watch(full, f => {
  document.body.style.overflow = f ? 'hidden' : ''
  nextTick(() => scroller.value?.focus({ preventScroll: true }))
})

/** Brings a task or project into view; {@code sideways} also scrolls to its start. */
function scrollToItem(id: string, sideways = true) {
  const el = scroller.value
  if (!el) return
  const t = resultById.value.get(id)
  const p = props.result.projects.find(x => x.projectId === id)
  const start = t?.start ?? p?.start
  if (!t && !p) return
  const rowId = view.value === 'project' || p ? id : rows.value.find(r => r.kind === 'teamtask' && r.task.taskId === id)?.id
  const top = rowId ? tops.value.map.get(rowId) : undefined
  el.scrollTo({
    top: top === undefined ? el.scrollTop : Math.max(0, top - 80),
    left: sideways && start ? Math.max(0, x(start) - 80) : el.scrollLeft,
    behavior: 'smooth',
  })
}

function onSearchKey(e: KeyboardEvent) {
  if (e.key === 'Enter') {
    const first = props.result.tasks.find(t => q.value && matches(t))
    if (first) {
      pick(first.taskId)
      nextTick(() => scrollToItem(first.taskId))
    }
  } else if (e.key === 'Escape') {
    query.value = ''
    scroller.value?.focus({ preventScroll: true })
  }
}

function onKey(e: KeyboardEvent) {
  const el = scroller.value
  if (!el || e.metaKey || e.ctrlKey || e.altKey) return
  const k = e.key
  if (k === 'ArrowLeft' || k === 'ArrowRight') {
    el.scrollBy({ left: (k === 'ArrowLeft' ? -1 : 1) * viewW.value * 0.25, behavior: 'smooth' })
  } else if (k === '+' || k === '=') manualZoom(px.value * 1.6)
  else if (k === '-' || k === '_') manualZoom(px.value / 1.6)
  else if (k === '0') fit(true)
  else if ((k === 'f' || k === 'F') && !props.compact) full.value = !full.value
  else if (k === 'Home') el.scrollTo({ left: Math.max(0, startX.value - 40), behavior: 'smooth' })
  else if (k === '/') search.value?.$el.focus()
  else if (k === 'Escape') {
    if (selected.value) pick(null)
    else if (full.value) full.value = false
    else return
  } else return
  e.preventDefault()
}

function onWindowKey(e: KeyboardEvent) {
  if (full.value && e.key === 'Escape' && !(e.target instanceof HTMLElement && e.target.closest('.tl'))) full.value = false
}

// ---- Lifecycle ----

const resizeObserver = new ResizeObserver(() => {
  const el = scroller.value
  // Only a new width needs a refit; height changes come from scrollbars and collapsing rows.
  if (!el || el.clientWidth === boxW.value) return
  boxW.value = el.clientWidth
  viewW.value = el.clientWidth - lw.value
  if (preset.value === 'all') fit()
})
watch(lw, () => {
  if (scroller.value) viewW.value = scroller.value.clientWidth - lw.value
  if (preset.value === 'all') fit()
})

onMounted(() => {
  const el = scroller.value
  if (!el) return
  el.addEventListener('wheel', onWheel, { passive: false })
  el.addEventListener('gesturestart', onGestureStart)
  el.addEventListener('gesturechange', onGestureChange)
  window.addEventListener('keydown', onWindowKey)
  boxW.value = el.clientWidth
  viewW.value = el.clientWidth - lw.value
  resizeObserver.observe(el)
  // Shown again next to a linked timeline: take its zoom and scroll instead of fitting (and moving it too).
  const l = props.link
  if (!l || l.from === null) { fit(); return }
  applying = true
  px.value = l.px
  preset.value = l.preset as Preset | null
  nextTick(() => {
    setScroll(el, l.left)
    applying = false
  })
})
onBeforeUnmount(() => {
  const el = scroller.value
  el?.removeEventListener('wheel', onWheel)
  el?.removeEventListener('gesturestart', onGestureStart)
  el?.removeEventListener('gesturechange', onGestureChange)
  window.removeEventListener('keydown', onWindowKey)
  resizeObserver.disconnect()
  cancelAnimationFrame(anim)
  cancelAnimationFrame(hoverFrame)
  stopInertia()
  document.body.style.overflow = ''
})
watch(view, () => { tip.value = null })

// ---- Shared zoom and scroll (compare view) ----

const me = Symbol('timeline')
let applying = false
watch([px, scrollLeft], () => {
  const l = props.link
  if (!l || applying) return
  if (Math.abs(l.px - px.value) < 1e-6 && Math.abs(l.left - scrollLeft.value) < 0.5) return
  Object.assign(l, { px: px.value, left: scrollLeft.value, preset: preset.value, from: me })
})
watch(() => props.link && [props.link.px, props.link.left, props.link.from], () => {
  const l = props.link
  const el = scroller.value
  if (!l || !el || l.from === me || l.from === null) return
  applying = true
  cancelAnimationFrame(anim)
  stopInertia()
  px.value = l.px
  preset.value = l.preset as Preset | null
  nextTick(() => {
    setScroll(el, l.left)
    applying = false
  })
})

const overviewBars = computed<OverviewBar[]>(() => props.result.projects.filter(p => p.start && p.finish).map(p => ({
  from: dayOf(p.start!), to: dayOf(p.finish!) + 1, color: projectColor(p.projectId), late: !!p.lateDays,
})))
const overviewMarks = computed(() => [
  { day: dayOf(props.result.startDate), kind: 'start' as const },
  ...(todayX.value !== null ? [{ day: dayOf(today), kind: 'today' as const }] : []),
])
</script>

<template>
  <div class="tl" :class="{ full }" :style="{ '--label-w': `${lw}px` }">
    <div v-if="!bare" class="tl-toolbar">
      <SelectButton v-model="view" :options="viewOptions" option-label="label" option-value="value" :allow-empty="false" size="small">
        <template #option="{ option }"><i :class="option.icon" /> {{ option.label }}</template>
      </SelectButton>
      <IconField class="tl-search">
        <InputIcon class="pi pi-search" />
        <InputText ref="search" v-model="query" size="small" placeholder="Find a task or project" aria-label="Find a task or project"
                   @keydown="onSearchKey" />
      </IconField>
      <span v-if="q" class="tl-count">{{ matchCount ? `${plural(matchCount, 'task')} · Enter to jump` : 'No match' }}</span>
      <span class="tl-spacer" />
      <SelectButton :model-value="preset" :options="presetOptions" option-label="label" option-value="value" size="small"
                    :allow-empty="false" aria-label="Zoom" @update:model-value="choosePreset" />
      <Button v-if="!compact" v-tooltip.bottom="full ? 'Exit full screen (F or Esc)' : 'Full screen (F)'" :icon="full ? 'pi pi-window-minimize' : 'pi pi-window-maximize'"
              text rounded size="small" :aria-label="full ? 'Exit full screen' : 'Full screen'" @click="full = !full" />
    </div>

    <TimelineOverview v-if="!bare" :total-days="totalDays" :view-start="scrollLeft / px" :view-days="viewW / px" :bars="overviewBars"
                      :marks="overviewMarks" @view="onOverview" />

    <div ref="scroller" class="tl-scroll" tabindex="0" :style="{ maxHeight: full ? undefined : maxHeight }" @pointerdown="onPointerDown" @pointermove="onPointerMove"
         @pointerup="onPointerUp" @pointercancel="onPointerUp" @mousemove="onHover" @mouseleave="onLeave"
         @scroll.passive="onScroll" @keydown="onKey">
      <div class="tl-canvas" :style="{ width: `${lw + width}px` }">
        <div class="tl-axis-row">
          <div class="tl-corner">
            <button class="tl-collapse" type="button" :title="allCollapsed ? 'Expand all' : 'Collapse all'" @click="toggleAll">
              <i class="pi" :class="allCollapsed ? 'pi-angle-double-down' : 'pi-angle-double-up'" />
            </button>
            {{ view === 'project' ? 'Project and task' : 'Team and task' }}
            <span class="tl-resize" title="Drag to resize" @pointerdown.stop="onResizeDown" @pointermove="onResizeMove"
                  @pointerup="onResizeUp" @pointercancel="onResizeUp" />
          </div>
          <div class="tl-axis" :style="{ width: `${width}px` }" title="Scroll here to zoom">
            <div v-for="(m, i) in axis.top" :key="`a${i}`" class="tl-band top" :class="{ strong: m.strong }"
                 :style="{ left: `${m.left}px`, width: `${m.width}px` }"><span>{{ m.label }}</span></div>
            <div v-for="(t, i) in axis.bottom" :key="`b${i}`" class="tl-band bottom" :style="{ left: `${t.left}px`, width: `${t.width}px` }">
              {{ t.label }}
            </div>
            <div class="tl-flag start" :style="{ left: `${startX}px` }">{{ today === result.startDate ? 'Start · today' : 'Start' }}</div>
            <div v-if="todayX !== null && today !== result.startDate" class="tl-flag today" :style="{ left: `${todayX}px` }">Today</div>
            <div v-if="hoverDay !== null" class="tl-pill" :style="{ left: `${Math.max(hoverDay * px + px / 2, scrollLeft + 80)}px` }">{{ hoverLabel }}</div>
          </div>
        </div>

        <div class="tl-body" :style="{ height: `${tops.total}px` }" @click="onBodyClick">
          <svg class="tl-bg" :width="width" :height="tops.total" :style="{ left: `${lw}px` }">
            <rect v-for="(w, i) in weekends" :key="`w${i}`" :x="w" y="0" :width="2 * px" :height="tops.total" class="weekend" />
            <line v-for="(m, i) in axis.top" :key="`ml${i}`" :x1="m.left" :x2="m.left" y1="0" :y2="tops.total" class="month-line" />
            <line :x1="startX" :x2="startX" y1="0" :y2="tops.total" class="start-line" />
            <line v-if="todayX !== null" :x1="todayX" :x2="todayX" y1="0" :y2="tops.total" class="today-line" />
            <line v-for="(d, i) in deadlineLines" :key="`d${i}`" :x1="d.x" :x2="d.x" :y1="d.top + 8" :y2="d.bottom"
                  class="deadline-line" :class="{ late: d.late }" />
            <template v-if="hoverDay !== null">
              <rect v-if="px >= 6" :x="hoverDay * px" y="0" :width="px" :height="tops.total" class="cross" />
              <line :x1="hoverDay * px + px / 2" :x2="hoverDay * px + px / 2" y1="0" :y2="tops.total" class="cross-line" />
            </template>
          </svg>

          <div v-for="row in rows" :key="row.id" class="tl-row" :class="[`tl-${row.kind}`, {
                 dim: isDim(row),
                 focus: (row.kind === 'task' || row.kind === 'teamtask') && row.task.taskId === focusId,
               }]" :style="{ height: `${row.height}px` }">
            <!-- Project heading -->
            <template v-if="row.kind === 'project'">
              <div class="tl-label tl-label-group" @click="toggle(row.id)">
                <i class="pi" :class="collapsed.has(row.id) && !q ? 'pi-chevron-right' : 'pi-chevron-down'" />
                <span class="dot" :style="{ background: row.color }" />
                <span class="name">{{ row.project.name }}</span>
                <span v-if="markOf(row.id)?.text" class="tl-badge" :data-tone="markOf(row.id)!.tone">{{ markOf(row.id)!.text }}</span>
                <span v-if="row.project.lateDays" class="meta late">{{ row.project.lateDays }} d late</span>
                <span class="meta">P{{ row.project.priority }} · {{ plural(row.count, 'task') }}</span>
              </div>
              <div class="tl-track">
                <div v-if="row.project.start && row.project.finish" class="tl-span"
                     :style="{ left: `${x(row.project.start)}px`, width: `${xEnd(row.project.finish) - x(row.project.start)}px`, background: row.color }"
                     :class="{ marked: markOf(row.id) }" :data-tone="markOf(row.id)?.tone"
                     @mousemove="tip = projectTip($event, row.project)" @mouseleave="tip = null" @click="onTaskClick(row.id)"
                     @dblclick="zoomToSpan(row.project.start, row.project.finish)" />
                <div v-if="row.project.lateDays && row.project.deadline && row.project.finish" class="tl-overrun"
                     :style="{ left: `${xEnd(row.project.deadline)}px`, width: `${xEnd(row.project.finish) - xEnd(row.project.deadline)}px` }"
                     @mousemove="tip = projectTip($event, row.project)" @mouseleave="tip = null" />
                <span v-if="row.project.finish" class="tl-span-label" :style="{ left: `${xEnd(row.project.finish) + 8}px` }">
                  done {{ short(row.project.finish) }}
                </span>
                <span v-if="row.project.deadline" class="tl-deadline" :class="{ late: row.project.lateDays }"
                      :style="{ left: `${xEnd(row.project.deadline)}px` }" @mousemove="tip = projectTip($event, row.project)"
                      @mouseleave="tip = null" />
              </div>
            </template>

            <!-- Task, by project -->
            <template v-else-if="row.kind === 'task'">
              <div class="tl-label tl-label-task" @click="onTaskClick(row.id)" @mouseenter="hovered = row.id" @mouseleave="hovered = null">
                <span class="name" :class="{ bad: !row.task.finished }">{{ row.task.name }}</span>
                <span v-if="markOf(row.id)?.text" class="tl-badge" :data-tone="markOf(row.id)!.tone">{{ markOf(row.id)!.text }}</span>
                <span class="lanes">
                  <span v-for="l in row.lanes" :key="l.group.id" class="lane-name" :class="{ none: !l.segs.length }">{{ l.group.name }}</span>
                </span>
              </div>
              <div class="tl-track" @mouseenter="hovered = row.id" @mouseleave="hovered = null; tip = null">
                <template v-if="row.lanes.length > 1">
                  <div v-for="(l, li) in row.lanes" :key="l.group.id" class="tl-band" :style="{ top: `${7 + li * LANE_H}px` }" />
                </template>
                <div v-if="row.task.start && row.task.end" class="tl-task-span" :class="{ marked: markOf(row.id) }"
                     :data-tone="markOf(row.id)?.tone"
                     :style="{ left: `${x(row.task.start)}px`, width: `${xEnd(row.task.end) - x(row.task.start)}px`, borderColor: row.color }"
                     @mousemove="onTaskMove($event, row)" @click="onTaskClick(row.id)"
                     @dblclick="zoomToSpan(row.task.start, row.task.end)">
                  <div v-for="(l, li) in row.lanes" :key="l.group.id" class="tl-lane" :data-group="l.group.id"
                       :style="{ top: `${4 + li * LANE_H}px` }">
                    <div v-for="(s, si) in l.segs" :key="si" class="tl-seg"
                         :style="{ left: `${x(s.from) - x(row.task.start)}px`, width: `${segEnd(s) - x(s.from)}px`, background: row.color }">
                      {{ segLabel(s, si === 0 && row.lanes.length > 1 ? l.group.name : undefined) }}
                    </div>
                    <div v-for="(g, gi) in l.gaps" :key="`g${gi}`" class="tl-gap" :data-gap="gi"
                         :style="{ left: `${x(dateOfDay(g.fromDay)) - x(row.task.start)}px`, width: `${x(dateOfDay(g.toDay + 1)) - x(dateOfDay(g.fromDay))}px`, '--c': row.color }">
                      {{ gapText(row, l, g) }}
                    </div>
                  </div>
                </div>
                <span v-if="row.task.deadline" class="tl-deadline small" :class="{ late: row.task.lateDays }"
                      :style="{ left: `${xEnd(row.task.deadline)}px` }" @mousemove="tip = taskTip($event, row.task)" />
              </div>
            </template>

            <!-- Team heading with its load, stacked by task -->
            <template v-else-if="row.kind === 'team'">
              <div class="tl-label tl-label-group tl-label-team" @click="toggle(row.id)">
                <i class="pi" :class="collapsed.has(row.id) && !q ? 'pi-chevron-right' : 'pi-chevron-down'" />
                <span class="team-text">
                  <span class="name">{{ row.load.name }}</span>
                  <span class="meta">{{ people(row.load.capacity) }} · {{ plural(row.count, 'task') }}</span>
                  <span v-if="row.busy !== null" class="meta">{{ Math.round(row.busy * 100) }}% busy until all is done</span>
                </span>
                <span class="y-axis" :style="{ top: `${TEAM_PAD}px`, height: `${TEAM_CH}px` }">
                  <span class="y-tick cap">{{ formatNumber(row.load.capacity) }}</span>
                  <span class="y-tick zero">0</span>
                </span>
              </div>
              <div class="tl-track" @mousemove="onTeamMove($event, row.load)" @mouseleave="tip = null; hovered = null">
                <svg class="tl-load" :width="width" :height="TEAM_CH" :style="{ top: `${TEAM_PAD}px` }">
                  <line v-for="(y, i) in teamCharts.get(row.load.groupId)?.grid" :key="`g${i}`" x1="0" :x2="width" :y1="y" :y2="y" class="grid-line" />
                  <rect v-for="(r, i) in teamCharts.get(row.load.groupId)?.rects" :key="i" class="stack-part"
                        :class="{ faded: focusId && r.taskId !== focusId }" :data-task="r.taskId"
                        :x="r.x" :y="r.y" :width="Math.max(0.5, r.w)" :height="r.h" :fill="r.color"
                        @click.stop="onTaskClick(r.taskId)" />
                  <line x1="0" :x2="width" y1="0.5" y2="0.5" class="cap-line" />
                  <line x1="0" :x2="width" :y1="TEAM_CH" :y2="TEAM_CH" class="base-line" />
                </svg>
                <span class="cap-label" :style="{ left: `${Math.max(4, scrollLeft + 6)}px`, top: '0px' }">
                  team size: {{ people(row.load.capacity) }}
                </span>
              </div>
            </template>

            <!-- Task, by team -->
            <template v-else>
              <div class="tl-label tl-label-teamtask" @click="onTaskClick(row.task.taskId)"
                   @mouseenter="hovered = row.task.taskId" @mouseleave="hovered = null">
                <span class="dot" :style="{ background: row.color }" />
                <span class="name">{{ row.task.name }}</span>
                <span class="meta">{{ projectName(row.task.projectId) }}</span>
              </div>
              <div class="tl-track" @mouseenter="hovered = row.task.taskId" @mouseleave="hovered = null; tip = null">
                <div v-for="(s, si) in row.segs" :key="si" class="tl-seg standalone"
                     :style="{ left: `${x(s.from)}px`, width: `${segEnd(s) - x(s.from)}px`, background: row.color }"
                     @mousemove="tip = taskTip($event, row.task, row.group.id)" @click="onTaskClick(row.task.taskId)"
                     @dblclick="row.task.start && row.task.end && zoomToSpan(row.task.start, row.task.end)">
                  {{ segLabel(s) }}
                </div>
              </div>
            </template>
          </div>

          <svg v-if="arrows.length" class="tl-arrows" :width="width" :height="tops.total" :style="{ left: `${lw}px` }">
            <defs>
              <marker id="tl-arrow" viewBox="0 0 8 8" refX="7" refY="4" markerWidth="7" markerHeight="7" orient="auto">
                <path d="M 0 0 L 8 4 L 0 8 z" class="arrow-head" />
              </marker>
            </defs>
            <path v-for="(d, i) in arrows" :key="i" :d="d" class="arrow" marker-end="url(#tl-arrow)" />
          </svg>
        </div>

        <!-- Team load, always in view at the bottom of the project view -->
        <div v-if="footerH" class="tl-foot" :style="{ height: `${footerH}px` }">
          <div class="tl-foot-head">
            <button class="tl-label tl-foot-toggle" type="button" @click="footerOpen = !footerOpen">
              <i class="pi" :class="footerOpen ? 'pi-chevron-down' : 'pi-chevron-up'" />
              Team load
              <span class="meta">{{ hoverDate ? formatDate(hoverDate) : 'busy share until all is done' }}</span>
            </button>
          </div>
          <template v-if="footerOpen">
            <div v-for="f in footer" :key="f.load.groupId" class="tl-foot-row">
              <div class="tl-label">
                <span class="name">{{ f.load.name }}</span>
                <span class="meta">{{ footerReadout(f.load, f.busy) }}</span>
              </div>
              <div class="tl-track" @mousemove="tip = teamTip($event, f.load)" @mouseleave="tip = null">
                <svg :width="width" :height="FOOT_CH" class="tl-foot-chart">
                  <path :d="f.area" class="load-area" />
                  <path :d="f.full" class="load-full" />
                  <rect v-if="hoverDay !== null" :x="hoverDay * px" y="0" :width="Math.max(1, px)" :height="FOOT_CH" class="cross strong" />
                </svg>
              </div>
            </div>
          </template>
        </div>
      </div>
    </div>

    <div v-if="!compact" class="tl-legend">
      <span><i class="lg-bar" /> people working (the number is how many)</span>
      <span v-if="view === 'project'"><i class="lg-wait" /> waiting or paused: the team is busy elsewhere</span>
      <span><i class="lg-diamond" /> deadline</span>
      <span v-if="view === 'project'"><i class="lg-late" /> past the project deadline</span>
      <span v-if="view === 'team'"><i class="lg-cap" /> team size</span>
      <span class="tl-spacer" />
      <span class="tl-keys">Drag to move · scroll on the dates or Ctrl/⌘ + scroll to zoom · ← → + − 0 F · / to search</span>
    </div>

    <div v-if="tip" class="tl-tip" :style="tipStyle">
      <div class="tip-title">
        <span v-if="tip.color" class="dot" :style="{ background: tip.color }" />
        <strong>{{ tip.title }}</strong>
        <span v-if="tip.subtitle" class="tip-sub">{{ tip.subtitle }}</span>
      </div>
      <table>
        <tr v-for="(l, i) in tip.lines" :key="i" :class="{ strong: l.strong, bad: l.bad, warn: l.warn }">
          <th>{{ l.label }}</th>
          <td>{{ l.text }}</td>
        </tr>
      </table>
      <div v-if="tip.foot" class="tip-foot">{{ tip.foot }}</div>
    </div>
  </div>
</template>

<style scoped>
.tl {
  border: 1px solid var(--p-content-border-color);
  border-radius: 12px;
  background: var(--p-content-background);
  overflow: hidden;
  display: flex;
  flex-direction: column;
}
.tl.full { position: fixed; inset: 0; z-index: 1000; border-radius: 0; border: none; }
.tl-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  padding: 10px 14px;
  border-bottom: 1px solid var(--p-content-border-color);
}
.tl-toolbar :deep(.p-togglebutton-content) { gap: 6px; }
.tl-search :deep(.p-inputtext) { width: 15rem; }
.tl-count { color: var(--p-text-muted-color); font-size: 0.9rem; }
.tl-spacer { flex: 1; }

.tl-scroll {
  overflow: auto;
  /* Room for the vertical scrollbar even when it isn't needed, so its coming and going doesn't change the width,
     refit "All", toggle the horizontal scrollbar and bring it back: a flicker loop. */
  scrollbar-gutter: stable;
  max-height: 78vh;
  cursor: grab;
  position: relative;
  overscroll-behavior: contain;
  outline: none;
}
.tl.full .tl-scroll { flex: 1; max-height: none; }
.tl-scroll:focus-visible { box-shadow: inset 0 0 0 2px var(--p-primary-color); }
.tl-scroll.dragging { cursor: grabbing; user-select: none; }
.tl-canvas { position: relative; }

.tl-axis-row {
  display: flex;
  position: sticky;
  top: 0;
  z-index: 6;
  height: 52px;
  background: var(--p-content-hover-background);
  border-bottom: 1px solid var(--p-content-border-color);
}
.tl-corner {
  position: sticky;
  left: 0;
  z-index: 7;
  width: var(--label-w);
  flex: none;
  display: flex;
  align-items: flex-end;
  gap: 6px;
  padding: 0 12px 8px 8px;
  font-size: 0.9rem;
  font-weight: 600;
  color: var(--p-text-muted-color);
  background: var(--p-content-hover-background);
  border-right: 1px solid var(--p-content-border-color);
  cursor: default;
}
.tl-collapse {
  border: none;
  background: transparent;
  color: var(--p-text-muted-color);
  cursor: pointer;
  padding: 2px 4px;
  border-radius: 4px;
}
.tl-collapse:hover { color: var(--p-text-color); background: var(--p-content-background); }
.tl-resize { position: absolute; top: 0; right: -4px; width: 8px; height: 100%; cursor: col-resize; }
.tl-resize:hover { background: color-mix(in srgb, var(--p-primary-color) 30%, transparent); }
.tl-axis { position: relative; flex: none; cursor: zoom-in; }
.tl-band { position: absolute; white-space: nowrap; border-left: 1px solid var(--p-content-border-color); }
.tl-band.top { top: 0; height: 26px; padding: 4px 0; font-size: 0.95rem; font-weight: 600; }
.tl-band.top span { position: sticky; left: calc(var(--label-w) + 6px); padding: 0 6px; }
.tl-band.top.strong { border-left-color: var(--p-text-muted-color); }
.tl-band.bottom {
  top: 26px;
  height: 26px;
  padding: 4px 5px;
  font-size: 0.85rem;
  color: var(--p-text-muted-color);
  border-left-color: color-mix(in srgb, var(--p-content-border-color) 70%, transparent);
  overflow: hidden;
}
.tl-flag {
  position: absolute;
  bottom: 2px;
  padding: 0 7px 0 5px;
  border-radius: 0 8px 8px 0;
  font-size: 0.75rem;
  font-weight: 600;
  line-height: 16px;
  pointer-events: none;
}
.tl-flag.start { background: var(--p-primary-color); color: var(--p-primary-contrast-color); }
.tl-flag.today { top: 3px; bottom: auto; background: var(--p-green-600); color: #fff; }
.tl-pill {
  position: absolute;
  top: 13px;
  transform: translateX(-50%);
  padding: 2px 8px;
  border-radius: 10px;
  background: var(--p-text-color);
  color: var(--p-content-background);
  font-size: 0.85rem;
  font-weight: 600;
  white-space: nowrap;
  pointer-events: none;
  z-index: 2;
}

.tl-body { position: relative; }
.tl-bg, .tl-arrows { position: absolute; top: 0; pointer-events: none; }
.tl-arrows { z-index: 3; }
.weekend { fill: color-mix(in srgb, var(--p-text-color) 4%, transparent); }
.month-line { stroke: var(--p-content-border-color); }
.start-line { stroke: var(--p-primary-color); stroke-dasharray: 4 3; }
.today-line { stroke: var(--p-green-600); stroke-width: 2; }
.deadline-line { stroke: var(--p-text-muted-color); stroke-dasharray: 2 3; stroke-width: 1.5; }
.deadline-line.late { stroke: var(--p-red-500); }
.cross { fill: color-mix(in srgb, var(--p-primary-color) 14%, transparent); }
.cross-line { stroke: var(--p-text-color); stroke-dasharray: 3 3; opacity: 0.35; }
.cross.strong { fill: color-mix(in srgb, var(--p-text-color) 45%, transparent); }
.arrow { fill: none; stroke: var(--p-text-color); stroke-width: 1.75; opacity: 0.8; }
.arrow-head { fill: var(--p-text-color); opacity: 0.8; }

.tl-row { display: flex; position: relative; border-bottom: 1px solid color-mix(in srgb, var(--p-content-border-color) 60%, transparent); }
.tl-row.dim .tl-task-span, .tl-row.dim .tl-gap, .tl-row.dim .tl-seg, .tl-row.dim .tl-label .name { opacity: 0.3; }
.tl-row.focus .tl-label { background: var(--p-highlight-background); }
.tl-row.focus .tl-task-span { box-shadow: 0 0 0 2px color-mix(in srgb, var(--p-primary-color) 40%, transparent); }
.tl-label {
  position: sticky;
  left: 0;
  z-index: 2;
  width: var(--label-w);
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 12px;
  font-size: 0.875rem;
  background: var(--p-content-background);
  border-right: 1px solid var(--p-content-border-color);
  cursor: default;
  overflow: hidden;
}
.tl-label .name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tl-label .name.bad { color: var(--p-red-500); }
.tl-label .meta { color: var(--p-text-muted-color); font-size: 0.8rem; white-space: nowrap; }
.tl-label .meta.late { color: var(--p-red-500); font-weight: 600; }
.tl-label-group { cursor: pointer; font-weight: 600; background: var(--p-content-hover-background); }
.tl-label-group .pi { font-size: 0.8rem; color: var(--p-text-muted-color); }
.tl-label-team { align-items: flex-start; padding-top: 12px; }
.tl-label-team .pi { margin-top: 4px; }
.team-text { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.team-text .name { font-size: 0.95rem; }
.team-text .meta { font-weight: 400; }
.y-axis { position: absolute; right: 8px; width: 24px; pointer-events: none; }
.y-tick { position: absolute; right: 0; font-size: 0.75rem; font-weight: 500; color: var(--p-text-muted-color); }
.y-tick.cap { top: 0; transform: translateY(-50%); }
.y-tick.zero { bottom: 0; transform: translateY(50%); }
.tl-project .tl-track, .tl-team .tl-track { background: color-mix(in srgb, var(--p-content-hover-background) 50%, transparent); }
.tl-label-task { padding-left: 34px; cursor: pointer; align-items: stretch; }
.tl-label-task .name { align-self: center; }
.tl-label-task .tl-badge { align-self: center; }
.tl-badge {
  flex: none;
  padding: 0 7px;
  border-radius: 9px;
  font-size: 0.75rem;
  font-weight: 600;
  line-height: 18px;
  white-space: nowrap;
  background: var(--tone-bg);
  color: var(--tone);
}
[data-tone] { --tone: var(--p-amber-700); --tone-bg: color-mix(in srgb, var(--p-amber-400) 25%, transparent); }
[data-tone='better'] { --tone: var(--p-green-700); --tone-bg: color-mix(in srgb, var(--p-green-500) 18%, transparent); }
[data-tone='worse'] { --tone: var(--p-red-600); --tone-bg: color-mix(in srgb, var(--p-red-500) 15%, transparent); }
[data-tone='new'] { --tone: var(--p-primary-color); --tone-bg: color-mix(in srgb, var(--p-primary-color) 15%, transparent); }
[data-tone='gone'] { --tone: var(--p-text-muted-color); --tone-bg: color-mix(in srgb, var(--p-text-muted-color) 15%, transparent); }
:global(.app-dark) [data-tone] { --tone: var(--p-amber-300); }
:global(.app-dark) [data-tone='better'] { --tone: var(--p-green-400); }
:global(.app-dark) [data-tone='worse'] { --tone: var(--p-red-400); }
.tl-task-span.marked, .tl-span.marked { outline: 2px solid var(--tone); outline-offset: 2px; }
.tl-label-task .lanes { display: flex; flex-direction: column; padding-top: 6px; }
.lane-name { height: 24px; line-height: 22px; font-size: 0.75rem; color: var(--p-text-muted-color); text-align: right; white-space: nowrap; }
.lane-name.none { opacity: 0.4; }
/* A faint line per team across the whole row, so each team's bars can be followed back to its name. */
.tl-band {
  position: absolute;
  left: 0;
  right: 0;
  height: 21px;
  border-radius: 4px;
  background: color-mix(in srgb, var(--p-text-color) 3.5%, transparent);
  pointer-events: none;
}
.tl-label-teamtask { padding-left: 34px; cursor: pointer; }
.tl-label-teamtask .meta { max-width: 40%; overflow: hidden; text-overflow: ellipsis; }
.dot { width: 11px; height: 11px; border-radius: 50%; flex: none; }

.tl-track { position: relative; flex: 1; }
.tl-span { position: absolute; top: 14px; height: 12px; border-radius: 6px; opacity: 0.6; cursor: zoom-in; }
.tl-overrun {
  position: absolute;
  top: 12px;
  height: 16px;
  border-radius: 0 6px 6px 0;
  background: repeating-linear-gradient(135deg, var(--p-red-500) 0 4px, color-mix(in srgb, var(--p-red-500) 45%, transparent) 4px 8px);
}
.tl-span-label { position: absolute; top: 11px; font-size: 0.85rem; color: var(--p-text-muted-color); white-space: nowrap; pointer-events: none; }
.tl-task-span {
  position: absolute;
  top: 2px;
  bottom: 2px;
  border-radius: 6px;
  border: 1px solid;
  border-left-width: 4px;
  background: color-mix(in srgb, var(--p-text-color) 4%, transparent);
  cursor: pointer;
}
.tl-lane { position: absolute; left: 0; right: 0; height: 21px; }
.tl-gap {
  position: absolute;
  top: 3px;
  height: 15px;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  white-space: nowrap;
  font-size: 0.75rem;
  color: var(--p-text-muted-color);
  border-top: 1.5px dashed color-mix(in srgb, var(--c) 70%, transparent);
  border-bottom: 1.5px dashed color-mix(in srgb, var(--c) 70%, transparent);
  background: repeating-linear-gradient(135deg, color-mix(in srgb, var(--c) 22%, transparent) 0 4px, transparent 4px 8px);
  cursor: help;
}
.tl-seg {
  position: absolute;
  top: 0;
  height: 21px;
  border-radius: 4px;
  color: #fff;
  font-size: 0.8rem;
  font-weight: 500;
  line-height: 21px;
  padding: 0 6px;
  white-space: nowrap;
  overflow: hidden;
  text-shadow: 0 0 2px rgb(0 0 0 / 0.4);
  box-shadow: inset -1px 0 0 rgb(255 255 255 / 0.4);
}
.tl-seg.standalone { top: 5px; height: 24px; line-height: 24px; cursor: pointer; }
.tl-deadline {
  position: absolute;
  top: 13px;
  width: 14px;
  height: 14px;
  margin-left: -7px;
  transform: rotate(45deg);
  background: var(--p-text-color);
  border: 2px solid var(--p-content-background);
  z-index: 1;
}
.tl-deadline.small { top: 1px; width: 12px; height: 12px; margin-left: -6px; }
.tl-deadline.late { background: var(--p-red-500); }
.tl-load { position: absolute; left: 0; overflow: visible; }
.stack-part { stroke: var(--p-content-background); stroke-width: 0.75; cursor: pointer; transition: opacity 0.12s; }
.stack-part:hover { filter: brightness(1.12); }
.stack-part.faded { opacity: 0.25; }
.grid-line { stroke: color-mix(in srgb, var(--p-content-border-color) 70%, transparent); }
.cap-line { stroke: var(--p-text-color); stroke-dasharray: 5 3; opacity: 0.6; }
.base-line { stroke: var(--p-content-border-color); }
.cap-label { position: absolute; font-size: 0.8rem; color: var(--p-text-muted-color); pointer-events: none; white-space: nowrap; }

.tl-foot {
  position: sticky;
  bottom: 0;
  z-index: 6;
  background: var(--p-content-background);
  border-top: 2px solid var(--p-content-border-color);
  box-shadow: 0 -4px 12px rgb(0 0 0 / 0.06);
}
.tl-foot-head { display: flex; height: 30px; background: var(--p-content-hover-background); }
.tl-foot-toggle {
  height: 30px;
  white-space: nowrap;
  border: none;
  font: inherit;
  font-weight: 600;
  color: var(--p-text-color);
  background: var(--p-content-hover-background);
  cursor: pointer;
  text-align: left;
}
.tl-foot-toggle .pi { font-size: 0.8rem; color: var(--p-text-muted-color); }
.tl-foot-toggle .meta { margin-left: auto; font-weight: 400; min-width: 0; overflow: hidden; text-overflow: ellipsis; }
.tl-foot-row { display: flex; height: 32px; border-top: 1px solid color-mix(in srgb, var(--p-content-border-color) 60%, transparent); }
.tl-foot-chart { position: absolute; top: 5px; left: 0; }
.load-area { fill: color-mix(in srgb, var(--p-primary-color) 35%, transparent); }
.load-full { fill: color-mix(in srgb, var(--p-primary-color) 80%, transparent); }

.tl-legend {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 18px;
  padding: 8px 14px;
  border-top: 1px solid var(--p-content-border-color);
  font-size: 0.85rem;
  color: var(--p-text-muted-color);
}
.tl-legend > span { display: inline-flex; align-items: center; gap: 6px; }
.tl-legend i { display: inline-block; flex: none; }
.lg-bar { width: 22px; height: 12px; border-radius: 3px; background: var(--p-primary-color); }
.lg-wait {
  width: 22px;
  height: 12px;
  border-radius: 3px;
  border: 1.5px dashed var(--p-text-muted-color);
  background: repeating-linear-gradient(135deg, color-mix(in srgb, var(--p-text-muted-color) 30%, transparent) 0 3px, transparent 3px 6px);
}
.lg-diamond { width: 10px; height: 10px; transform: rotate(45deg); background: var(--p-text-color); }
.lg-late { width: 22px; height: 12px; border-radius: 3px; background: repeating-linear-gradient(135deg, var(--p-red-500) 0 3px, color-mix(in srgb, var(--p-red-500) 45%, transparent) 3px 6px); }
.lg-cap { width: 22px; height: 0; border-top: 2px dashed var(--p-text-color); opacity: 0.6; }
.tl-keys { font-size: 0.8rem; }

.tl-tip {
  position: fixed;
  z-index: 1100;
  max-width: 400px;
  padding: 12px 14px;
  border-radius: 10px;
  background: var(--p-content-background);
  color: var(--p-text-color);
  border: 1px solid var(--p-content-border-color);
  box-shadow: 0 10px 28px rgb(0 0 0 / 0.2);
  pointer-events: none;
  font-size: 0.9rem;
}
.tip-title { display: flex; align-items: center; gap: 8px; margin-bottom: 8px; flex-wrap: wrap; font-size: 1rem; }
.tip-sub { color: var(--p-text-muted-color); font-size: 0.9rem; }
.tl-tip table { border-collapse: collapse; }
.tl-tip th { text-align: left; vertical-align: top; padding: 3px 12px 3px 0; color: var(--p-text-muted-color); font-weight: 500; white-space: nowrap; }
.tl-tip td { padding: 3px 0; }
.tl-tip tr.strong th, .tl-tip tr.strong td { color: var(--p-text-color); font-weight: 600; }
.tl-tip tr.bad td { color: var(--p-red-500); }
.tl-tip tr.warn td { color: var(--p-orange-600); }
.tip-foot { margin-top: 8px; padding-top: 6px; border-top: 1px solid var(--p-content-border-color); color: var(--p-text-muted-color); font-size: 0.8rem; }
</style>
