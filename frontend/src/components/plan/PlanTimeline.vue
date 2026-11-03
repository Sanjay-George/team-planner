<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch, type Ref } from 'vue'
import Button from 'primevue/button'
import SelectButton from 'primevue/selectbutton'
import type { AllocSegment, Group, GroupLoad, PlanResult, ProjectResult, ScenarioDoc, Task, TaskResult } from '../../api'
import { formatDate, formatNumber, todayIso } from '../../lib/format'
import { flash } from '../../lib/reveal'
import { peakSize, sizeOnDate, sizeRange, sizeSteps } from '../../lib/teamSize'
import ChangeTag from './ChangeTag.vue'
import { busyWith, DAY_MS, holidayDates, isoOf, isoWeek, readiness, teamSlices, utc, utilisation, workCalendar, type Readiness } from './insights'
import { dayChange } from './summary'

/**
 * Plan timeline. "By project": a row per task with a lane for each team that works on it, showing how many people
 * are on it and when it waits for a busy team. "By team": each team's load split by task. Team load stays in view at
 * the bottom. With {@code compare}, every lane splits into A above B ("paired"), or B's bars sit on A's outlines
 * ("overlay"); rows are matched by key.
 */
const props = defineProps<{
  result: PlanResult
  doc: ScenarioDoc
  compare?: { result: PlanResult; doc: ScenarioDoc } | null
  maxHeight?: string
}>()

const MAX_PX = 60
const PAD = 8
const TEAM_GAP = 7
const PAIR_GAP = 2
const PROJECT_H = 32
const MIN_ROW = 32
const TEAM_PAD = 16
const FOOT_ROW = 44
const FOOT_CH = 32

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
type Layout = 'paired' | 'overlay'
const view = stored<View>('view', 'project', v => v === 'project' || v === 'team')
const layout = stored<Layout>('layout', 'overlay', v => v === 'paired' || v === 'overlay')
/** Paired: both plans' lines, or only A's or B's. */
type Show = 'both' | 'a' | 'b'
const show = stored<Show>('show', 'both', v => v === 'both' || v === 'a' || v === 'b')
const labelW = stored('label-width', 300, v => typeof v === 'number' && v >= 200 && v <= 640)
const footerOpen = stored('footer-open', true, v => typeof v === 'boolean')
const onlyMoved = ref(false)
/** Scroller width; the label column gives way on narrow screens. */
const boxW = ref(1000)
const lw = computed(() => Math.min(labelW.value, Math.max(180, Math.round(boxW.value * 0.42))))
const viewOptions = [
  { label: 'By project', value: 'project', icon: 'pi pi-folder' },
  { label: 'By team', value: 'team', icon: 'pi pi-users' },
]
/** How A and B are drawn, as one choice: B's bars on A's outlines, or paired lines for both, A only or B only. */
type Draw = 'overlay' | Show
const drawOptions = [
  { label: 'Overlay', value: 'overlay', tip: "B's bars on A's outlines" },
  { label: 'A + B', value: 'both', tip: "A's line above B's for each team" },
  { label: 'A', value: 'a', tip: "Only A's lines" },
  { label: 'B', value: 'b', tip: "Only B's lines" },
]
const draw = computed<Draw>({
  get: () => (layout.value === 'overlay' ? 'overlay' : show.value),
  set: v => {
    if (v === 'overlay') layout.value = 'overlay'
    else { layout.value = 'paired'; show.value = v }
  },
})

// ---- Sides: A alone, or A and B ----

interface Side {
  key: 'a' | 'b'
  result: PlanResult
  doc: ScenarioDoc
  cal: ReturnType<typeof workCalendar>
  taskByKey: Map<string, TaskResult>
  projectByKey: Map<string, ProjectResult>
  groupByKey: Map<string, Group>
  loadByKey: Map<string, GroupLoad>
  docTaskByKey: Map<string, Task>
  ready: Map<string, Readiness>
}

function sideOf(key: 'a' | 'b', result: PlanResult, doc: ScenarioDoc): Side {
  return {
    key, result, doc,
    cal: workCalendar(result.startDate, result.holidays),
    taskByKey: new Map(result.tasks.map(t => [t.taskKey, t])),
    projectByKey: new Map(result.projects.map(p => [p.projectKey, p])),
    groupByKey: new Map(doc.groups.map(g => [g.key, g])),
    loadByKey: new Map(result.groups.map(g => [g.groupKey, g])),
    docTaskByKey: new Map(doc.tasks.map(t => [t.key, t])),
    ready: readiness(result, doc),
  }
}

const sides = computed<Side[]>(() => [
  sideOf('a', props.result, props.doc),
  ...(props.compare ? [sideOf('b', props.compare.result, props.compare.doc)] : []),
])
const A = computed(() => sides.value[0])
const cmp = computed(() => sides.value.length > 1)
const paired = computed(() => !cmp.value || layout.value === 'paired')
/** Indices of the sides drawn as lines: in Compare's paired view, both, A's or B's; otherwise every side. */
const shown = computed(() => (cmp.value && paired.value && show.value !== 'both' ? [show.value === 'a' ? 0 : 1] : sides.value.map((_, i) => i)))
/** Compare: B leaves the task or project out, so B's plan doesn't have it. */
const outOfB = (row: Row) => cmp.value && (row.kind === 'project' ? !row.sides[1] : row.kind === 'task' && !row.tasks[1])
/** Bars are this tall: thinner when two share a team's lane. */
const LH = computed(() => (cmp.value ? 11 : 12))
const TEAM_CH = computed(() => (cmp.value ? 56 : 88))

/** Every team in either plan, in A's order, then B's new ones. */
const allTeams = computed(() => {
  const out: { key: string; name: string }[] = []
  for (const s of sides.value) {
    for (const g of s.doc.groups) if (!out.some(x => x.key === g.key)) out.push({ key: g.key, name: g.name || 'Team' })
  }
  return out
})

// ---- Time scale ----

const origin = computed(() => utc(props.result.startDate) - 3 * DAY_MS)
const lastT = computed(() => {
  let max = utc(props.result.startDate)
  const see = (d: string | null | undefined) => { if (d) max = Math.max(max, utc(d)) }
  for (const s of sides.value) {
    s.result.tasks.forEach(t => { see(t.end); see(t.deadline) })
    s.result.projects.forEach(p => { see(p.finish); see(p.deadline) })
  }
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

/** Holidays of the plan (B always has A's). */
const holidays = computed(() => (props.result.holidays ?? []).map(h => ({ ...h, left: x(h.from), width: xEnd(h.to) - x(h.from) })))
const holidayOn = computed(() => holidayDates(props.result.holidays))
/** "Weekend" or the holiday's name on a day nobody works, else null. */
function dayOff(date: string): string | null {
  const dow = new Date(utc(date)).getUTCDay()
  if (dow === 0 || dow === 6) return 'Weekend'
  const h = holidayOn.value.get(date)
  return h === undefined ? null : h.trim() || 'Holiday'
}

/**
 * Stretches nobody works through a holiday, widened over the weekends next to it, in pixels. Bars, waits and loads are
 * cut there, so a task that runs across Christmas shows as paused rather than worked through.
 */
const offBlocks = computed(() => {
  const days = [...holidayOn.value.keys()].sort()
  const out: { left: number; right: number }[] = []
  const isWeekend = (t: number) => [0, 6].includes(new Date(t).getUTCDay())
  for (const d of days) {
    let from = utc(d), to = utc(d)
    while (isWeekend(from - DAY_MS)) from -= DAY_MS
    while (isWeekend(to + DAY_MS) || holidayOn.value.has(isoOf(to + DAY_MS))) to += DAY_MS
    const left = x(isoOf(from)), right = xEnd(isoOf(to))
    const last = out[out.length - 1]
    if (last && left <= last.right + 0.5) last.right = Math.max(last.right, right)
    else out.push({ left, right })
  }
  return out
})
/** {@code [left, right)} without the holidays: the pieces to draw, and the holiday stretches cut out between them. */
function cut(left: number, right: number) {
  const pieces: { left: number; width: number }[] = []
  const breaks: { left: number; width: number }[] = []
  let at = left
  for (const b of offBlocks.value) {
    if (b.right <= at || b.left >= right) continue
    if (b.left > at) pieces.push({ left: at, width: b.left - at })
    const end = Math.min(b.right, right)
    breaks.push({ left: Math.max(b.left, at), width: end - Math.max(b.left, at) })
    at = end
  }
  if (right > at) pieces.push({ left: at, width: right - at })
  return { pieces: pieces.filter(p => p.width > 0.5), breaks: breaks.filter(b => b.width > 0.5) }
}

const startX = computed(() => x(props.result.startDate))
const today = todayIso()
const todayX = computed(() => (utc(today) >= origin.value && utc(today) < lastT.value ? x(today) + px.value / 2 : null))

// ---- Bars ----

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

/** A stretch where a team has nobody on a task although it could run: waiting to start, or paused. */
interface Gap { fromDay: number; toDay: number; pieces: { left: number; width: number }[] }
function gapsOf(side: Side, segs: Seg[], readyDay: number | null): Gap[] {
  const gap = (fromDay: number, toDay: number) =>
    ({ fromDay, toDay, pieces: cut(x(side.cal.dateOf(fromDay)), x(side.cal.dateOf(toDay + 1))).pieces })
  const out: Gap[] = []
  if (readyDay !== null && segs.length && segs[0].fromDay > readyDay) out.push(gap(readyDay, segs[0].fromDay - 1))
  for (let i = 0; i + 1 < segs.length; i++) {
    if (segs[i + 1].fromDay > segs[i].toDay + 1) out.push(gap(segs[i].toDay + 1, segs[i + 1].fromDay - 1))
  }
  return out
}

/**
 * A task's bar in the overlay, all teams on one line: pieces where any team works, waits where none does, and the
 * holiday breaks.
 */
function overlayBar(side: Side, task: TaskResult | null | undefined) {
  const runs: { from: string; to: string; fromDay: number; toDay: number; next?: string }[] = []
  for (const a of [...(task?.allocations ?? [])].sort((p, q) => p.fromDay - q.fromDay)) {
    const last = runs[runs.length - 1]
    if (last && a.fromDay <= last.toDay + 1) {
      if (a.toDay > last.toDay) { last.to = a.to; last.toDay = a.toDay }
    } else {
      runs.push({ from: a.from, to: a.to, fromDay: a.fromDay, toDay: a.toDay })
    }
  }
  linkNext(runs)
  const pieces: { left: number; width: number }[] = []
  const breaks: { left: number; width: number }[] = []
  for (const r of runs) {
    const c = cut(x(r.from), segEnd(r))
    pieces.push(...c.pieces)
    breaks.push(...c.breaks)
  }
  const waits = gapsOf(side, runs.map(r => ({ ...r, people: 0 })), null).flatMap(g => g.pieces)
  return { pieces, breaks, waits }
}

/** One side's part of a team lane; null when the team doesn't exist on that side. */
interface SubLane { groupId: string; segs: Seg[]; gaps: Gap[] }
interface TeamLane { key: string; name: string; subs: (SubLane | null)[] }

function subLane(side: Side, task: TaskResult | undefined, teamKey: string): SubLane | null {
  const g = side.groupByKey.get(teamKey)
  if (!g) return null
  if (!task) return { groupId: g.id, segs: [], gaps: [] }
  const segs = merge(task.allocations, g.id)
  return { groupId: g.id, segs, gaps: gapsOf(side, segs, side.ready.get(task.taskId)?.readyDay ?? task.startDay) }
}

/** Teams with work on the task in either plan, in the fixed team order. */
function teamsOf(taskKey: string): string[] {
  const keys = new Set<string>()
  for (const s of sides.value) {
    for (const d of s.docTaskByKey.get(taskKey)?.demands ?? []) {
      const g = s.doc.groups.find(x => x.id === d.groupId)
      if (g) keys.add(g.key)
    }
  }
  return allTeams.value.map(t => t.key).filter(k => keys.has(k))
}

const projectColor = (key: string) =>
  sides.value.map(s => s.doc.projects.find(p => p.key === key)?.color).find(Boolean) || '#64748b'
const projectNameOf = (side: Side, id: string) => side.result.projects.find(p => p.projectId === id)?.name || ''
const teamName = (key: string) => allTeams.value.find(t => t.key === key)?.name ?? 'Team'

// ---- Rows ----

const ownQuery = ref('')
const q = computed(() => ownQuery.value.trim().toLowerCase())
const matches = (t: TaskResult) => !q.value || t.name.toLowerCase().includes(q.value)
  || projectNameOf(A.value, t.projectId).toLowerCase().includes(q.value)

type Row =
  | { kind: 'project'; id: string; key: string; color: string; sides: (ProjectResult | null)[]; change: number | null; height: number }
  | { kind: 'task'; id: string; key: string; color: string; tasks: (TaskResult | null)[]; teams: TeamLane[]; band: boolean
      change: number | null; height: number }
  | { kind: 'team'; id: string; key: string; loads: (GroupLoad | null)[]; count: number; height: number }
  | { kind: 'teamtask'; id: string; teamKey: string; key: string; color: string; tasks: (TaskResult | null)[]
      subs: (SubLane | null)[]; height: number }

const collapsed = ref(new Set<string>())
function toggle(id: string) {
  const s = new Set(collapsed.value)
  if (s.has(id)) s.delete(id)
  else s.add(id)
  collapsed.value = s
}
const groupIds = computed(() => (view.value === 'project' ? props.result.projects.map(p => p.projectId) : allTeams.value.map(t => `team:${t.key}`)))
/** "Projects only": every project (or team) folded. Opening one turns it off. */
const allCollapsed = computed(() => groupIds.value.length > 0 && groupIds.value.every(id => collapsed.value.has(id)))
function toggleAll() {
  collapsed.value = allCollapsed.value ? new Set() : new Set(groupIds.value)
}

/** Height of one team's block in a task row: a bar per side. */
const blockH = computed(() => (paired.value ? shown.value.length * LH.value + (shown.value.length - 1) * PAIR_GAP : LH.value))
const blockTop = (i: number) => PAD + i * (blockH.value + TEAM_GAP)
const subTop = (i: number, si: number) => blockTop(i) + shown.value.indexOf(si) * (LH.value + PAIR_GAP)

const rows = computed<Row[]>(() => {
  const out: Row[] = []
  const ss = sides.value
  if (view.value === 'project') {
    for (const p of A.value.result.projects) {
      // "Moved only" leaves out tasks that start and end on the same days in A and B, and projects left without tasks.
      const moved = (t: TaskResult) => {
        const [ta, tb] = ss.map(s => s.taskByKey.get(t.taskKey))
        return ta?.start !== tb?.start || ta?.end !== tb?.end
      }
      const tasks = A.value.result.tasks.filter(t => t.projectId === p.projectId && matches(t) && (!onlyMoved.value || !cmp.value || moved(t)))
      if ((q.value || (onlyMoved.value && cmp.value)) && !tasks.length) continue
      const color = projectColor(p.projectKey)
      const pSides = ss.map(s => s.projectByKey.get(p.projectKey) ?? null)
      out.push({
        kind: 'project', id: p.projectId, key: p.projectKey, color, sides: pSides, height: PROJECT_H,
        change: cmp.value ? dayChange(pSides[0]?.finish, pSides[1]?.finish, props.result.holidays) : null,
      })
      if (collapsed.value.has(p.projectId) && !q.value) continue
      tasks.forEach((t, i) => {
        const tSides = ss.map(s => s.taskByKey.get(t.taskKey) ?? null)
        const teams = teamsOf(t.taskKey).map(k => ({ key: k, name: teamName(k), subs: ss.map((s, si) => subLane(s, tSides[si] ?? undefined, k)) }))
        const n = teams.length
        const height = paired.value ? Math.max(MIN_ROW, PAD * 2 + n * blockH.value + Math.max(0, n - 1) * TEAM_GAP) : 30
        const [ta, tb] = tSides
        out.push({
          kind: 'task', id: t.taskId, key: t.taskKey, color, tasks: tSides, teams, band: i % 2 === 1, height,
          change: cmp.value ? dayChange(ta?.end, tb?.end, props.result.holidays) : null,
        })
      })
    }
  } else {
    for (const team of allTeams.value) {
      const loads = ss.map(s => s.loadByKey.get(team.key) ?? null)
      const keys = new Set<string>()
      const starts = new Map<string, number>()
      ss.forEach((s, si) => {
        const g = s.groupByKey.get(team.key)
        if (!g) return
        for (const t of s.result.tasks) {
          if (!t.allocations.some(a => a.groupId === g.id) || !(si === 0 ? matches(t) : matches(A.value.taskByKey.get(t.taskKey) ?? t))) continue
          keys.add(t.taskKey)
          starts.set(t.taskKey, Math.min(starts.get(t.taskKey) ?? Infinity, t.startDay ?? Infinity))
        }
      })
      const id = `team:${team.key}`
      const charts = ss.length
      out.push({ kind: 'team', id, key: team.key, loads, count: keys.size, height: TEAM_PAD + charts * TEAM_CH.value + (charts - 1) * 12 + 14 })
      if (collapsed.value.has(id) && !q.value) continue
      for (const key of [...keys].sort((a, b) => starts.get(a)! - starts.get(b)!)) {
        const tSides = ss.map(s => s.taskByKey.get(key) ?? null)
        const any = tSides.find(Boolean)!
        const projectKey = ss.map(s => s.result.projects.find(p => p.projectId === any.projectId)?.projectKey).find(Boolean) ?? ''
        out.push({
          kind: 'teamtask', id: `${id}:${key}`, teamKey: team.key, key, color: projectColor(projectKey), tasks: tSides,
          subs: ss.map((s, si) => subLane(s, tSides[si] ?? undefined, team.key)),
          height: cmp.value ? PAD * 2 + 2 * LH.value + PAIR_GAP : 34,
        })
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
const noMatch = computed(() => !!q.value && !A.value.result.tasks.some(matches))

/** Project deadlines as dashed lines through the project's task rows; A's is faded where B moved it. */
const deadlineLines = computed(() => {
  if (view.value !== 'project') return []
  const out: { x: number; top: number; bottom: number; late: boolean; soft: boolean }[] = []
  for (const r of rows.value) {
    if (r.kind !== 'project') continue
    const top = tops.value.map.get(r.id)! + PROJECT_H / 2
    let bottom = top
    for (const t of rows.value) {
      if (t.kind === 'task' && A.value.taskByKey.get(t.key)?.projectId === r.id) bottom = tops.value.map.get(t.id)! + t.height
    }
    if (bottom === top) continue
    for (const d of projectDeadlines(r)) out.push({ x: xEnd(d.date), top: top + 8, bottom, late: d.late, soft: d.soft })
  }
  return out
})

/** One diamond per distinct deadline among the sides. */
function projectDeadlines(r: Extract<Row, { kind: 'project' }>) {
  const last = r.sides[r.sides.length - 1]
  const out: { date: string; late: boolean; soft: boolean }[] = []
  r.sides.forEach(p => {
    if (p?.deadline && !out.some(d => d.date === p.deadline)) {
      out.push({ date: p.deadline, late: !!p.lateDays, soft: cmp.value && p.deadline !== last?.deadline })
    }
  })
  return out
}

function taskDeadlines(r: Extract<Row, { kind: 'task' }>) {
  const last = r.tasks[r.tasks.length - 1]
  const out: { date: string; late: boolean; soft: boolean }[] = []
  r.tasks.forEach(t => {
    if (t?.deadline && !out.some(d => d.date === t.deadline)) {
      out.push({ date: t.deadline, late: !!t.lateDays, soft: cmp.value && t.deadline !== last?.deadline })
    }
  })
  return out
}

/** Room for the team names at the right of a task label. */
const teamLabelW = (r: Extract<Row, { kind: 'task' }>) =>
  Math.min(Math.round(lw.value * 0.4), 18 + Math.max(0, ...r.teams.map(t => t.name.length)) * 6.5)

/** Where a span of a task or project sits on the track. */
function spanOf(start: string | null | undefined, end: string | null | undefined) {
  return start && end ? { left: x(start), width: xEnd(end) - x(start) } : null
}

// ---- Text ----

const people = (n: number) => `${formatNumber(n)} ${n === 1 ? 'person' : 'people'}`
const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`
const shortFmt = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short', timeZone: 'UTC' })
const short = (d: string) => shortFmt.format(new Date(utc(d)))
const pillFmt = new Intl.DateTimeFormat(undefined, { weekday: 'short', day: 'numeric', month: 'short', timeZone: 'UTC' })
const workingDays = (s: Seg) => s.toDay - s.fromDay + 1
const names = (list: string[], max = 3) =>
  list.length <= max ? list.join(', ') : `${list.slice(0, max).join(', ')} and ${list.length - max} more`

/** Gap where the number of people changes. */
const SEG_GAP = 2

/**
 * A bar in pieces around holidays, with the holiday stretches between them. Its people show on the widest piece, when
 * there are two or more and there is room for the number.
 */
function segParts(s: Seg) {
  const { pieces, breaks } = cut(x(s.from), segEnd(s) - (s.next ? SEG_GAP : 0))
  const widest = pieces.reduce((w, p, i) => (p.width > pieces[w].width ? i : w), 0)
  const label = s.people >= 2 - 1e-9 ? formatNumber(Math.round(s.people * 10) / 10) : ''
  return { breaks, pieces: pieces.map((p, i) => ({ ...p, label: i === widest && p.width >= 12 ? label : '' })) }
}

function readyText(r: Readiness) {
  const when = formatDate(r.ready)
  if (r.because.kind === 'after') return `${when}, when ${names(r.because.names)} ${r.because.names.length === 1 ? 'is' : 'are'} done`
  if (r.because.kind === 'notBefore') return `${when}, the ${r.because.of}'s "not before" date`
  return `${when}, the plan start`
}

// ---- Focus: hovering a task only lights it and marks the tasks it waits for (←) and holds up (→); clicking a task
// traces its whole chain and fades everything else, until Esc or a click on empty space. The same in every chart.
// Tasks that are done aren't planned, so they link nothing. ----

const selected = ref<string | null>(null)
const hovered = ref<string | null>(null)
const docTaskA = (id: string) => props.doc.tasks.find(t => t.id === id)
const isProjectId = (id: string) => props.doc.projects.some(p => p.id === id)

function pick(id: string | null) {
  selected.value = selected.value === id ? null : id
}

type Link = 'before' | 'after'

/** Tasks that come before and after a task: the direct ones, or with {@code deep} the whole chain. */
function linksOf(id: string, deep: boolean): Map<string, Link> {
  const out = new Map<string, Link>()
  const walk = (next: (t: string) => string[], link: Link) => {
    const stack = [id]
    while (stack.length) {
      for (const n of next(stack.pop()!)) {
        if (n !== id && !out.has(n)) { out.set(n, link); if (deep) stack.push(n) }
      }
    }
  }
  walk(t => (docTaskA(t)?.dependsOn ?? []).filter(x => !docTaskA(x)?.done), 'before')
  walk(t => props.doc.tasks.filter(x => !x.done && x.dependsOn.includes(t)).map(x => x.id), 'after')
  return out
}

/** Clicked: the task and its whole chain, or a project and its tasks. Everything else fades. */
const traced = computed<Set<string> | null>(() => {
  const id = selected.value
  if (!id) return null
  if (isProjectId(id)) return new Set([id, ...props.doc.tasks.filter(t => t.projectId === id).map(t => t.id)])
  return new Set([id, ...linksOf(id, true).keys()])
})

/** Before/after marks: the hovered task's direct links, else the clicked task's chain. */
const anchorId = computed(() => hovered.value ?? (selected.value && !isProjectId(selected.value) ? selected.value : null))
const marks = computed(() => (anchorId.value ? linksOf(anchorId.value, !hovered.value) : null))

const rowTaskId = (row: Row) => (row.kind === 'task' ? row.id : row.kind === 'teamtask' ? A.value.taskByKey.get(row.key)?.taskId ?? null : null)
const markOf = (row: Row) => {
  const id = rowTaskId(row)
  return id ? marks.value?.get(id) ?? null : null
}
const markTitle = (link: Link) => `${link === 'before' ? 'Comes before' : 'Comes after'} ${docTaskA(anchorId.value ?? '')?.name ?? ''}`
const isLit = (taskId: string) => taskId === hovered.value || taskId === selected.value

function isDim(row: Row) {
  const t = traced.value
  if (!t) return false
  if (row.kind === 'task') return !t.has(row.id)
  if (row.kind === 'teamtask') {
    const id = rowTaskId(row)
    return !id || !t.has(id)
  }
  return false
}
const isFocus = (row: Row) => {
  if (row.kind === 'project') return row.id === selected.value
  const id = rowTaskId(row)
  return !!id && isLit(id)
}

function onBodyClick(e: MouseEvent) {
  if (dragMoved) return
  if (!(e.target as HTMLElement).closest('.hit')) selected.value = null
}

function zoomToRow(row: Row) {
  let from: string | null = null, to: string | null = null
  const see = (s?: string | null, e?: string | null) => {
    if (s && (!from || s < from)) from = s
    if (e && (!to || e > to)) to = e
  }
  if (row.kind === 'project') row.sides.forEach(p => see(p?.start, p?.finish))
  else if (row.kind === 'task' || row.kind === 'teamtask') row.tasks.forEach(t => see(t?.start, t?.end))
  if (from && to) zoomToSpan(from, to)
}

// ---- Tooltip ----

/** {@code notes}: quieter lines under the text. */
interface TipLine { label: string; text: string; notes?: string[]; icon?: string; strong?: boolean; bad?: boolean; warn?: boolean }
interface Tip {
  x: number; y: number; title: string; subtitle?: string; color?: string
  lines?: TipLine[]
  /** A/B table: a label, a cell per side and B's change, in working days unless {@code unit} says otherwise. */
  table?: { label: string; cells: string[]; change?: number | null; unit?: string }[]
  change?: number | null
}
const tip = ref<Tip | null>(null)

/** "Waits for" and "Holds up", with the icons of the row marks; in Compare "A → B" where the plans differ. */
function linkLines(taskKey: string): TipLine[] {
  const per = sides.value.map(s => {
    const t = s.docTaskByKey.get(taskKey)
    if (!t) return null
    const before = t.dependsOn.map(id => s.doc.tasks.find(x => x.id === id)).filter(x => !x?.done)
    return {
      before: names(before.map(x => x?.name || '?')),
      after: names(s.doc.tasks.filter(x => !x.done && x.dependsOn.includes(t.id)).map(x => x.name || '?')),
    }
  })
  const line = (label: string, icon: string, of: (p: { before: string; after: string }) => string): TipLine[] => {
    const v = per.map(p => (p ? of(p) : ''))
    if (!v.some(Boolean)) return []
    return [{ label, icon, text: v.every(x => x === v[0]) ? v[0] : v.map(x => x || '—').join(' → ') }]
  }
  return [...line('Waits for', 'pi-arrow-left', p => p.before), ...line('Holds up', 'pi-arrow-right', p => p.after)]
}

/** People on a task: each team's most at once, added up; and per team, in the fixed team order. */
function assignedOf(t: TaskResult, groups: Group[]) {
  const most = new Map<string, number>()
  t.allocations.forEach(a => most.set(a.groupId, Math.max(most.get(a.groupId) ?? 0, a.people)))
  const teams = groups.filter(g => most.has(g.id)).map(g => ({ name: g.name || 'Team', people: most.get(g.id)! }))
  return { total: teams.reduce((n, x) => n + x.people, 0), teams }
}

/** Team time a task uses: people × working days, over all teams. */
const effortOf = (t: TaskResult) => t.allocations.reduce((n, a) => n + a.people * (a.toDay - a.fromDay + 1), 0)

/** Base: when, who, how much, and only when they apply: why it waited, its deadline, its links. */
function taskTip(e: MouseEvent, t: TaskResult): Tip {
  const side = A.value
  const lines: TipLine[] = []
  if (t.start && t.end && t.startDay !== null && t.endDay !== null) {
    const off = (props.result.holidays ?? []).filter(h => h.from <= t.end! && h.to >= t.start!).map(h => h.name.trim() || 'a holiday')
    lines.push({
      label: 'When', text: `${short(t.start)} – ${short(t.end)} · ${plural(t.endDay - t.startDay + 1, 'working day')}`,
      notes: off.length ? [`Paused for ${names(off)}`] : undefined, strong: true,
    })
    const who = assignedOf(t, props.doc.groups)
    lines.push({
      label: 'People',
      text: who.teams.length > 1 ? `${people(who.total)} · ${who.teams.map(x => `${x.name} ${formatNumber(x.people)}`).join(', ')}` : people(who.total),
    })
    lines.push({ label: 'Effort', text: `${formatNumber(effortOf(t))} person-days` })
  } else {
    lines.push({ label: 'When', text: "Can't be planned (a team has no people, or more than 5 years of work).", bad: true })
  }
  const r = side.ready.get(t.taskId)
  if (r?.waited) {
    lines.push({
      label: 'Waited', warn: true,
      text: `${plural(r.waited, 'working day')} · ${names(r.busyTeams)} busy` + (r.busyWith.length ? ` with ${names(r.busyWith, 2)}` : ''),
    })
  }
  if (t.deadline) {
    const late = t.lateDays ?? 0
    lines.push({ label: 'Deadline', text: `${short(t.deadline)} · ${late ? `${plural(late, 'working day')} late` : 'on time'}`, bad: late > 0 })
  }
  lines.push(...linkLines(t.taskKey))
  return { x: e.clientX, y: e.clientY, title: t.name, subtitle: projectNameOf(side, t.projectId), color: projectColor(side.result.projects.find(p => p.projectId === t.projectId)?.projectKey ?? ''), lines }
}

function gapTip(e: MouseEvent, t: TaskResult, groupId: string, gap: Gap): Tip {
  const side = A.value
  const group = props.doc.groups.find(g => g.id === groupId)
  const days = gap.toDay - gap.fromDay + 1
  const others = busyWith(side.result, [groupId], gap.fromDay, gap.toDay, t.taskId)
  const started = t.allocations.some(a => a.groupId === groupId && a.toDay < gap.fromDay)
  const r = side.ready.get(t.taskId)
  const lines: TipLine[] = [
    ...(!started && r ? [{ label: 'Can start', text: readyText(r) }] : []),
    { label: 'When', text: `${formatDate(side.cal.dateOf(gap.fromDay))} – ${formatDate(side.cal.dateOf(gap.toDay))} · ${plural(days, 'working day')}`, strong: true },
    { label: 'Why', text: `${group?.name || 'The team'} was fully booked`, warn: true },
  ]
  if (others.length) lines.push({ label: 'Busy with', text: names(others, 5) })
  return { x: e.clientX, y: e.clientY, title: `${t.name}: ${group?.name || 'team'} ${started ? 'paused' : 'not started yet'}`, lines }
}

/**
 * Compare: when the task starts and ends, how many working days it takes, how many people work on it and the team time
 * it uses (person-days), side by side with B's change; then why B starts or waits differently.
 */
function compareTaskTip(e: MouseEvent, row: Extract<Row, { kind: 'task' }>): Tip {
  const [ta, tb] = row.tasks
  const delta = (a: number | null | undefined, b: number | null | undefined) =>
    a === null || a === undefined || b === null || b === undefined ? null : b - a
  const span = (t: TaskResult | null) => (t && t.startDay !== null && t.endDay !== null ? t.endDay - t.startDay + 1 : null)
  const missing = (t: TaskResult | null, si: number) => (!t ? `not in ${si ? 'B' : 'A'}` : "can't be planned")
  const table: NonNullable<Tip['table']> = [
    { label: 'Starts', cells: row.tasks.map((t, si) => (t?.start ? short(t.start) : missing(t, si))), change: delta(ta?.startDay, tb?.startDay) },
    { label: 'Done', cells: row.tasks.map((t, si) => (t?.end ? short(t.end) : missing(t, si))), change: delta(ta?.endDay, tb?.endDay) },
    { label: 'Takes', cells: row.tasks.map(t => (span(t) === null ? '—' : plural(span(t)!, 'working day'))), change: delta(span(ta), span(tb)) },
  ]
  const assigned = row.tasks.map((t, si) => (t ? assignedOf(t, sides.value[si].doc.groups).total : null))
  table.push({
    label: 'People', unit: '',
    cells: assigned.map(v => (v === null ? '—' : people(v))),
    change: assigned[0] === null || assigned[1] === null ? null : assigned[1] - assigned[0],
  })
  const effort = row.tasks.map(t => (t ? effortOf(t) : null))
  table.push({
    label: 'Effort', unit: '',
    cells: effort.map(v => (v === null ? '—' : `${formatNumber(v)} person-days`)),
    change: effort[0] === null || effort[1] === null ? null : Math.round((effort[1] - effort[0]) * 10) / 10,
  })

  // Why B differs: a later "can start" (what it waits for finished later), or teams busy with other work.
  const lines: TipLine[] = []
  const [ra, rb] = sides.value.map((s, si) => (row.tasks[si] ? s.ready.get(row.tasks[si]!.taskId) : undefined))
  if (ra && rb && ra.readyDay !== rb.readyDay) {
    const why = rb.because.kind === 'after' ? `In B, when ${names(rb.because.names)} ${rb.because.names.length === 1 ? 'is' : 'are'} done`
      : rb.because.kind === 'notBefore' ? `In B, the ${rb.because.of}'s "not before" date` : 'In B, the plan start'
    lines.push({ label: 'Can start', text: `${short(ra.ready)} → ${short(rb.ready)}`, notes: [why] })
  }
  if (rb?.waited && rb.busyTeams.length) {
    lines.push({
      label: 'Waits in B', warn: true,
      text: `${names(rb.busyTeams)} fully booked`,
      notes: rb.busyWith.length ? [`with ${names(rb.busyWith)}`] : undefined,
    })
  }
  lines.push(...linkLines(row.key))
  return {
    x: e.clientX, y: e.clientY, title: (ta ?? tb)?.name ?? '', subtitle: ta ? projectNameOf(A.value, ta.projectId) : undefined,
    color: row.color, table, lines,
  }
}

function projectTip(e: MouseEvent, row: Extract<Row, { kind: 'project' }>): Tip {
  const [a, b] = row.sides
  if (!cmp.value) {
    const lines: TipLine[] = [{ label: 'Priority', text: `P${a!.priority}` }]
    if (a?.start && a.finish) lines.push({ label: 'When', text: `${formatDate(a.start)} – ${formatDate(a.finish)}`, strong: true })
    if (a?.deadline) {
      const late = a.lateDays ?? 0
      lines.push({ label: 'Deadline', text: `${formatDate(a.deadline)} · ${late ? `${plural(late, 'working day')} late` : 'on time'}`, bad: late > 0 })
    }
    return { x: e.clientX, y: e.clientY, title: a?.name ?? '', color: row.color, lines }
  }
  const cells = (f: (p: ProjectResult) => string) => [a, b].map(p => (p ? f(p) : 'not in B'))
  return {
    x: e.clientX, y: e.clientY, title: a?.name ?? b?.name ?? '', color: row.color, change: row.change,
    table: [
      { label: 'Priority', cells: cells(p => `P${p.priority}`) },
      { label: 'Deadline', cells: cells(p => (p.deadline ? short(p.deadline) : '—')) },
      { label: 'Done', cells: cells(p => (p.finish ? short(p.finish) : '—')) },
    ],
  }
}

/** Over a task row: the tooltip for the wait under the pointer, or for the task. */
function onTaskMove(e: MouseEvent, row: Extract<Row, { kind: 'task' }>) {
  if (cmp.value) { tip.value = compareTaskTip(e, row); return }
  const t = row.tasks[0]
  if (!t) return
  const target = (e.target as HTMLElement).closest<HTMLElement>('[data-group]')
  const groupId = target?.dataset.group
  const gi = target?.dataset.gap
  const lane = row.teams.map(l => l.subs[0]).find(s => s?.groupId === groupId)
  tip.value = lane && gi !== undefined ? gapTip(e, t, lane.groupId, lane.gaps[Number(gi)]) : taskTip(e, t)
}

/** Load on a date, and which tasks use the team then. */
function teamTip(e: MouseEvent, teamKey: string, focusTask?: string): Tip | null {
  const date = dateAt(e.clientX)
  if (!date) return null
  const off = dayOff(date)
  if (off) return { x: e.clientX, y: e.clientY, title: teamName(teamKey), lines: [{ label: formatDate(date), text: off }] }
  const busyOn = (s: Side) => {
    const load = s.loadByKey.get(teamKey)
    if (!load) return null
    return { load, busy: load.load.find(x => x.from <= date && date <= x.to)?.people ?? 0, size: sizeOnDate(load, date) }
  }
  if (cmp.value) {
    return {
      x: e.clientX, y: e.clientY, title: `${teamName(teamKey)} on ${formatDate(date)}`,
      table: [{
        label: 'Busy',
        cells: sides.value.map(s => {
          const b = busyOn(s)
          return b ? `${formatNumber(b.busy)} of ${formatNumber(b.size)}` : `not in ${s.key.toUpperCase()}`
        }),
      }],
    }
  }
  const b = busyOn(A.value)
  if (!b) return null
  const pct = b.size > 0 ? Math.round((b.busy / b.size) * 100) : 0
  const lines: TipLine[] = [{ label: formatDate(date), text: `${people(b.busy)} of ${formatNumber(b.size)} busy (${pct}%)`, strong: true }]
  for (const t of props.result.tasks) {
    const a = t.allocations.find(s => s.groupId === b.load.groupId && s.from <= date && date <= s.to)
    if (a) lines.push({ label: t.name, text: `${people(a.people)} · ${projectNameOf(A.value, t.projectId)}`, strong: t.taskId === focusTask })
  }
  if (b.busy < b.size - 1e-9) lines.push({ label: 'Free', text: people(+(b.size - b.busy).toFixed(2)) })
  return { x: e.clientX, y: e.clientY, title: b.load.name, subtitle: `Team of ${people(b.size)} on this day`, lines }
}

function onTeamMove(e: MouseEvent, teamKey: string) {
  const taskId = (e.target as Element).getAttribute('data-task') ?? undefined
  tip.value = teamTip(e, teamKey, taskId)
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

interface Rect { x: number; w: number; y: number; h: number; color: string; taskId: string }

/** Stacked load per team and side, one rectangle per task and stretch (0 at the top of the chart). */
const teamCharts = computed(() => {
  const out = new Map<string, { rects: Rect[]; grid: number[]; cap: number; size: string }[]>()
  if (view.value !== 'team') return out
  const ch = TEAM_CH.value
  for (const team of allTeams.value) {
    out.set(team.key, sides.value.map(s => {
      const load = s.loadByKey.get(team.key)
      const cap = load ? peakSize(load) : 0
      const rects: Rect[] = []
      if (load && cap > 0) {
        const slices = teamSlices(s.result, load.groupId)
        slices.forEach((sl, i) => {
          const x0 = x(s.cal.dateOf(sl.fromDay))
          const x1 = slices[i + 1]?.fromDay === sl.toDay + 1 ? x(s.cal.dateOf(sl.toDay + 1)) : xEnd(s.cal.dateOf(sl.toDay))
          const pieces = cut(x0, x1).pieces
          for (const part of sl.parts) {
            const h = (ch * part.people) / cap
            const pk = s.result.projects.find(p => p.projectId === part.projectId)?.projectKey ?? ''
            for (const pc of pieces) {
              rects.push({ x: pc.left, w: pc.width, y: ch - (ch * part.y0) / cap - h, h, color: projectColor(pk), taskId: part.taskId })
            }
          }
        })
      }
      const grid = cap > 1 && cap <= 24 ? Array.from({ length: Math.ceil(cap) - 1 }, (_, i) => ch - (ch * (i + 1)) / cap) : []
      return { rects, grid, cap, size: load && cap > 0 ? sizePath(load, s.result.startDate, n => ch - (ch * n) / cap) : '' }
    }))
  }
  return out
})
const chartTop = (si: number) => TEAM_PAD + si * (TEAM_CH.value + 12)

// ---- Team load footer ----

/** The team size over time as a step line: {@code yOf} maps people to a y. */
function sizePath(load: GroupLoad, startDate: string, yOf: (people: number) => number) {
  // Half a pixel in from the top, so a full team's line isn't cut off.
  const y = (n: number) => Math.max(0.5, yOf(n))
  return sizeSteps(load, startDate).map((st, i) => (i ? `H ${x(st.from)} V ${y(st.size)}` : `M 0 ${y(st.size)}`)).join(' ')
    + ` H ${width.value}`
}

/** Each side's load as a step path, scaled to the larger team size of the two. */
const footer = computed(() => allTeams.value.map(team => {
  const loads = sides.value.map(s => s.loadByKey.get(team.key) ?? null)
  const top = Math.max(0.0001, ...loads.map(l => (l ? peakSize(l) : 0))) * 1.12
  const yOf = (busy: number) => FOOT_CH * (1 - Math.min(1, busy / top))
  const paths = loads.map((load, si) => {
    if (!load || !(peakSize(load) > 0)) return null
    // One step path per run of back-to-back stretches, from the baseline and back down to it.
    const runs: string[] = []
    let run = '', end: number | null = null
    for (const seg of linkNext(load.load.map(s => ({ ...s, next: undefined as string | undefined })))) {
      for (const pc of cut(x(seg.from), segEnd(seg)).pieces) {
        if (end === null || Math.abs(end - pc.left) > 0.5) {
          if (run) runs.push(`${run} V ${FOOT_CH}`)
          run = `M ${pc.left} ${FOOT_CH}`
        }
        end = pc.left + pc.width
        run += ` V ${yOf(seg.people)} H ${end}`
      }
    }
    if (run) runs.push(`${run} V ${FOOT_CH}`)
    return { area: runs.map(r => `${r} Z`).join(' '), line: runs.join(' '), cap: sizePath(load, sides.value[si].result.startDate, yOf) }
  })
  const ranges = loads.map((l, si) => (l ? sizeRange(sizeSteps(l, sides.value[si].result.startDate).map(x => x.size)) : null))
  const sizes = ranges.map(r => r ?? '—')
  const busy = sides.value.map((s, i) => (loads[i] ? utilisation(s.result, loads[i]!.groupId) : null))
  const pct = (b: number | null) => (b === null ? '—' : `${Math.round(b * 100)}%`)
  const one = ranges[0] ?? ranges[1] ?? '0'
  return {
    key: team.key, name: team.name, paths, loads,
    size: cmp.value && sizes[0] !== sizes[1] ? `${sizes[0]} → ${sizes[1]} people` : `${one} ${one === '1' ? 'person' : 'people'}`,
    busy: cmp.value ? `${pct(busy[0])} → ${pct(busy[1])} busy` : `${pct(busy[0])} busy`,
  }
}))
const footerH = computed(() => (view.value === 'project' && footer.value.length ? 30 + (footerOpen.value ? footer.value.length * FOOT_ROW : 0) : 0))

function footerReadout(f: (typeof footer.value)[number]) {
  const d = hoverDate.value
  if (!d) return f.busy
  const off = dayOff(d)
  if (off) return off === 'Weekend' ? 'weekend' : off
  return f.loads.map(l => (l ? `${formatNumber(l.load.find(s => s.from <= d && d <= s.to)?.people ?? 0)} of ${formatNumber(sizeOnDate(l, d))}` : '—'))
    .join(' → ') + ' busy'
}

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
const hoverLabel = computed(() => {
  const d = hoverDate.value
  if (!d) return ''
  const h = holidayOn.value.get(d)
  return `${pillFmt.format(new Date(utc(d)))} · W${isoWeek(d)}${h === undefined ? '' : ` · ${h.trim() || 'Holiday'}`}`
})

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
const clampPx = (p: number) => Math.min(MAX_PX, Math.max(fitPx.value, p))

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
const searchOpen = ref(false)
const searchInput = ref<HTMLInputElement>()
watch(full, f => {
  document.body.style.overflow = f ? 'hidden' : ''
  nextTick(() => scroller.value?.focus({ preventScroll: true }))
})

function openSearch() {
  searchOpen.value = true
  nextTick(() => searchInput.value?.focus())
}
function closeSearch() {
  ownQuery.value = ''
  searchOpen.value = false
  scroller.value?.focus({ preventScroll: true })
}

function scrollToItem(id: string) {
  const el = scroller.value
  if (!el) return
  const t = A.value.result.tasks.find(x => x.taskId === id)
  const top = tops.value.map.get(id)
  el.scrollTo({
    top: top === undefined ? el.scrollTop : Math.max(0, top - 80),
    left: t?.start ? Math.max(0, x(t.start) - 80) : el.scrollLeft,
    behavior: 'smooth',
  })
}

function onSearchKey(e: KeyboardEvent) {
  if (e.key === 'Enter') {
    const first = A.value.result.tasks.find(t => q.value && matches(t))
    if (first) {
      selected.value = first.taskId
      nextTick(() => scrollToItem(first.taskId))
    }
  } else if (e.key === 'Escape') {
    e.preventDefault()
    closeSearch()
  }
}

function isEditable(el: EventTarget | null) {
  return el instanceof HTMLElement && (el.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(el.tagName))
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
  else if (k === 'f' || k === 'F') full.value = !full.value
  else if (k === 'Home') el.scrollTo({ left: Math.max(0, startX.value - 40), behavior: 'smooth' })
  else if (k === 'Escape') {
    if (selected.value) selected.value = null
    else if (full.value) full.value = false
    else return
  } else return
  e.preventDefault()
}

/** "/" opens the search from anywhere on the page; Esc leaves full screen. */
function onWindowKey(e: KeyboardEvent) {
  if (e.key === '/' && !isEditable(e.target) && !e.metaKey && !e.ctrlKey) {
    e.preventDefault()
    openSearch()
  } else if (full.value && e.key === 'Escape' && !(e.target instanceof HTMLElement && e.target.closest('.tl'))) {
    full.value = false
  }
}

const KEYS = 'Click a task to trace its chain · Drag to move · Ctrl/⌘ + scroll, or scroll on the dates, to zoom · ← → move · + − zoom · 0 fit · F full screen · / search'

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
  fit()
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
watch([view, layout], () => { tip.value = null })

const root = ref<HTMLElement>()
const footEl = ref<HTMLElement>()
/** Shows the team-load footer: project view, footer open, timeline scrolled into view. */
function showLoad() {
  view.value = 'project'
  footerOpen.value = true
  full.value = false
  nextTick(() => {
    root.value?.scrollIntoView({ behavior: 'smooth', block: 'end' })
    flash(footEl.value)
  })
}
defineExpose({ showLoad })
</script>

<template>
  <div ref="root" class="tl ui-card" :class="{ full }" :style="{ '--label-w': `${lw}px` }">
    <div class="tl-toolbar">
      <SelectButton v-model="view" :options="viewOptions" option-label="label" option-value="value" :allow-empty="false" size="small">
        <template #option="{ option }"><i :class="option.icon" /> {{ option.label }}</template>
      </SelectButton>
      <span v-if="searchOpen" class="tl-search">
        <i class="pi pi-search" />
        <input ref="searchInput" v-model="ownQuery" placeholder="Find a task" aria-label="Find a task" @keydown="onSearchKey" />
        <span v-if="noMatch" class="tl-nomatch">No match</span>
        <button type="button" class="tl-search-x" aria-label="Close search" @click="closeSearch"><i class="pi pi-times" /></button>
      </span>
      <Button v-else v-tooltip.bottom="'Find a task (/)'" icon="pi pi-search" text severity="secondary" size="small"
              aria-label="Find a task" @click="openSearch" />
      <Button v-tooltip.bottom="allCollapsed ? 'Show tasks' : view === 'project' ? 'Projects only' : 'Teams only'"
              :icon="allCollapsed ? 'pi pi-angle-double-down' : 'pi pi-angle-double-up'" text size="small" severity="secondary"
              :class="{ 'tl-on': allCollapsed }" :aria-pressed="allCollapsed"
              :aria-label="view === 'project' ? 'Projects only' : 'Teams only'" @click="toggleAll" />
      <Button v-if="cmp && view === 'project'" v-tooltip.bottom="'Only tasks that start or end on other days in B'"
              label="Moved only" size="small" severity="secondary" outlined class="tl-chip" :class="{ 'tl-on': onlyMoved }"
              :aria-pressed="onlyMoved" @click="onlyMoved = !onlyMoved" />
      <span class="tl-spacer" />
      <template v-if="cmp && view === 'project'">
        <SelectButton v-model="draw" :options="drawOptions" option-label="label" option-value="value" :allow-empty="false"
                      size="small" aria-label="How A and B are drawn">
          <template #option="{ option }"><span v-tooltip.bottom="option.tip">{{ option.label }}</span></template>
        </SelectButton>
        <span class="tl-sep" />
      </template>
      <SelectButton :model-value="preset" :options="presetOptions" option-label="label" option-value="value" size="small"
                    :allow-empty="false" aria-label="Zoom" @update:model-value="choosePreset" />
      <i v-tooltip.bottom="KEYS" class="pi pi-question-circle ui-info tl-keys" aria-label="Keyboard and mouse" />
      <Button v-tooltip.bottom="full ? 'Exit full screen (F or Esc)' : 'Full screen (F)'" :icon="full ? 'pi pi-window-minimize' : 'pi pi-window-maximize'"
              text severity="secondary" size="small" :aria-label="full ? 'Exit full screen' : 'Full screen'" @click="full = !full" />
    </div>

    <div class="tl-legend">
      <template v-if="view === 'project' && cmp && !paired">
        <span><i class="lg-ghost" /><span class="ab ab-a">A</span> outline</span>
        <span><i class="lg-bar" /><span class="ab ab-b">B</span> bar</span>
        <span><i class="lg-diamond" /> deadline</span>
      </template>
      <template v-else>
        <span><i class="lg-bar" /> people on it (number when 2+)</span>
        <span v-if="view === 'project'"><i class="lg-wait" /> waiting or paused</span>
        <span v-else><i class="lg-cap" /> team size</span>
        <span v-if="view === 'project'"><i class="lg-diamond" /> deadline</span>
        <template v-if="cmp">
          <span class="lg-sep" />
          <template v-if="shown.length === 1">
            <span><span class="ab" :class="shown[0] ? 'ab-b' : 'ab-a'">{{ shown[0] ? 'B' : 'A' }}</span> only</span>
          </template>
          <template v-else>
            <span><i class="lg-bar side-a" /><span class="ab ab-a">A</span> {{ view === 'project' ? 'upper line' : 'upper chart' }}</span>
            <span><i class="lg-bar side-b" /><span class="ab ab-b">B</span> {{ view === 'project' ? 'lower line' : 'lower chart' }}</span>
          </template>
        </template>
      </template>
    </div>

    <div ref="scroller" class="tl-scroll" tabindex="0" :style="{ maxHeight: full ? undefined : maxHeight }" @pointerdown="onPointerDown" @pointermove="onPointerMove"
         @pointerup="onPointerUp" @pointercancel="onPointerUp" @mousemove="onHover" @mouseleave="onLeave"
         @scroll.passive="onScroll" @keydown="onKey">
      <div class="tl-canvas" :style="{ width: `${lw + width}px` }">
        <div class="tl-axis-row">
          <div class="tl-corner">
            {{ view === 'project' ? 'Project and task' : 'Team and task' }}
            <span class="tl-resize" title="Drag to resize" @pointerdown.stop="onResizeDown" @pointermove="onResizeMove"
                  @pointerup="onResizeUp" @pointercancel="onResizeUp" />
          </div>
          <div class="tl-axis" :style="{ width: `${width}px` }" title="Scroll here to zoom">
            <div v-for="(m, i) in axis.top" :key="`a${i}`" class="tl-tick top" :class="{ strong: m.strong }"
                 :style="{ left: `${m.left}px`, width: `${m.width}px` }"><span>{{ m.label }}</span></div>
            <div v-for="(t, i) in axis.bottom" :key="`b${i}`" class="tl-tick bottom" :style="{ left: `${t.left}px`, width: `${t.width}px` }">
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
            <rect v-for="(h, i) in holidays" :key="`h${i}`" :x="h.left" y="0" :width="h.width" :height="tops.total" class="holiday" />
            <line v-for="(m, i) in axis.top" :key="`ml${i}`" :x1="m.left" :x2="m.left" y1="0" :y2="tops.total" class="month-line" />
            <line :x1="startX" :x2="startX" y1="0" :y2="tops.total" class="start-line" />
            <line v-if="todayX !== null" :x1="todayX" :x2="todayX" y1="0" :y2="tops.total" class="today-line" />
          </svg>

          <div v-for="row in rows" :key="row.id" class="tl-row" :class="[`tl-${row.kind}`, {
                 dim: isDim(row), focus: isFocus(row), band: row.kind === 'task' && row.band,
               }]" :style="{ height: `${row.height}px` }">
            <!-- Project heading -->
            <template v-if="row.kind === 'project'">
              <div class="tl-label tl-label-group">
                <button type="button" class="chev" :aria-label="`${collapsed.has(row.id) && !q ? 'Expand' : 'Collapse'} ${row.sides[0]?.name}`"
                        @click="toggle(row.id)">
                  <i class="pi" :class="collapsed.has(row.id) && !q ? 'pi-chevron-right' : 'pi-chevron-down'" />
                </button>
                <span class="dot" :style="{ background: row.color }" />
                <span class="name hit" @click="pick(row.id)">{{ row.sides[0]?.name }}</span>
                <span v-if="outOfB(row)" class="ui-tag same">not in B</span>
                <ChangeTag v-else-if="cmp" :days="row.change" hide-same />
                <span class="meta">
                  <template v-if="cmp && row.sides[1] && row.sides[1].priority !== row.sides[0]?.priority">
                    P{{ row.sides[0]?.priority }} → <b class="prio-b">P{{ row.sides[1].priority }}</b>
                  </template>
                  <template v-else>P{{ row.sides[0]?.priority }}</template>
                </span>
              </div>
              <div class="tl-track" @mousemove="tip = projectTip($event, row)" @mouseleave="tip = null" @dblclick="zoomToRow(row)">
                <template v-if="paired">
                  <template v-for="(p, si) in row.sides" :key="si">
                    <div v-if="shown.includes(si) && spanOf(p?.start, p?.finish)" class="sum span hit"
                         :class="{ soft: shown.length > 1 && si === 0 }" @click="pick(row.id)"
                         :style="{ left: `${spanOf(p?.start, p?.finish)!.left}px`, width: `${spanOf(p?.start, p?.finish)!.width}px`,
                                   top: `${shown.length > 1 ? 12 + si * 8 : 16}px`, background: row.color }" />
                  </template>
                </template>
                <template v-else>
                  <div v-if="spanOf(row.sides[0]?.start, row.sides[0]?.finish)" class="ghost span"
                       :style="{ left: `${spanOf(row.sides[0]?.start, row.sides[0]?.finish)!.left}px`, width: `${spanOf(row.sides[0]?.start, row.sides[0]?.finish)!.width}px` }" />
                  <div v-if="spanOf(row.sides[1]?.start, row.sides[1]?.finish)" class="sum span hit" @click="pick(row.id)"
                       :style="{ left: `${spanOf(row.sides[1]?.start, row.sides[1]?.finish)!.left}px`, width: `${spanOf(row.sides[1]?.start, row.sides[1]?.finish)!.width}px`,
                                 top: '16px', background: row.color }" />
                </template>
                <span v-if="row.sides.some(p => p?.finish)" class="done"
                      :style="{ left: `${Math.max(...row.sides.map(p => (p?.finish ? xEnd(p.finish) : 0))) + 8}px` }">
                  done {{ short(row.sides[row.sides.length - 1]?.finish ?? row.sides[0]!.finish!) }}
                </span>
                <span v-for="d in projectDeadlines(row)" :key="d.date" class="diamond" :class="{ late: d.late, soft: d.soft }"
                      :style="{ left: `${xEnd(d.date)}px` }" />
              </div>
            </template>

            <!-- Task, by project -->
            <template v-else-if="row.kind === 'task'">
              <div class="tl-label tl-label-task hit" :style="{ '--team-w': `${paired ? teamLabelW(row) : 0}px` }"
                   @click="pick(row.id)" @mouseenter="hovered = row.id" @mouseleave="hovered = null">
                <i v-if="markOf(row)" class="pi dep-mark" :class="markOf(row) === 'before' ? 'pi-arrow-left' : 'pi-arrow-right'"
                   :title="markTitle(markOf(row)!)" />
                <span class="head">
                  <span class="name" :class="{ bad: row.tasks.some(t => t && !t.finished), out: outOfB(row) }">{{ row.tasks[0]?.name }}</span>
                  <span v-if="outOfB(row)" class="ui-tag same">not in B</span>
                  <ChangeTag v-else-if="cmp" :days="row.change" hide-same />
                </span>
                <template v-if="paired">
                  <template v-for="(team, ti) in row.teams" :key="team.key">
                    <span class="lane-name" :style="{ top: `${blockTop(ti)}px`, height: `${blockH}px` }">{{ team.name }}</span>
                    <template v-if="cmp">
                      <template v-for="(_, si) in team.subs" :key="si">
                        <i v-if="shown.includes(si)" class="tick" :class="si ? 'b' : 'a'"
                           :style="{ top: `${subTop(ti, si)}px`, height: `${LH}px` }" />
                      </template>
                    </template>
                  </template>
                </template>
              </div>
              <div class="tl-track" @mouseenter="hovered = row.id" @mousemove="onTaskMove($event, row)"
                   @mouseleave="hovered = null; tip = null" @dblclick="zoomToRow(row)">
                <template v-if="paired">
                  <template v-for="(team, ti) in row.teams" :key="team.key">
                    <i v-if="ti" class="tsep" :style="{ top: `${blockTop(ti) - TEAM_GAP / 2}px` }" />
                    <template v-for="(s, si) in team.subs" :key="si">
                    <div v-if="shown.includes(si)" class="lane" :data-group="s?.groupId"
                         :class="{ a: cmp && si === 0, b: cmp && si === 1, solo: shown.length === 1, none: !s }"
                         :style="{ top: `${subTop(ti, si)}px`, height: `${LH}px` }">
                      <template v-if="s">
                        <template v-for="(g, gi) in s.gaps" :key="`g${gi}`">
                          <i v-for="(p, pi) in g.pieces" :key="pi" class="wait" :data-gap="gi"
                             :style="{ left: `${p.left}px`, width: `${p.width}px`, '--c': row.color }" />
                        </template>
                        <template v-for="(sg, gi) in s.segs" :key="gi">
                          <template v-for="pt in [segParts(sg)]" :key="0">
                            <i v-for="(b, bi) in pt.breaks" :key="`b${bi}`" class="seg-break"
                               :style="{ left: `${b.left}px`, width: `${b.width}px`, '--c': row.color }" />
                            <i v-for="(p, pi) in pt.pieces" :key="pi" class="seg hit" @click="pick(row.id)"
                               :style="{ left: `${p.left}px`, width: `${p.width}px`, background: row.color, lineHeight: `${LH}px` }">{{ p.label }}</i>
                          </template>
                        </template>
                      </template>
                    </div>
                    </template>
                  </template>
                </template>
                <template v-else>
                  <div v-if="spanOf(row.tasks[0]?.start, row.tasks[0]?.end)" class="ghost"
                       :style="{ left: `${spanOf(row.tasks[0]?.start, row.tasks[0]?.end)!.left}px`, width: `${spanOf(row.tasks[0]?.start, row.tasks[0]?.end)!.width}px` }" />
                  <div v-if="row.tasks[1]" class="lane" style="top: 10px; height: 10px">
                    <template v-for="bar in [overlayBar(sides[1], row.tasks[1])]" :key="0">
                      <i v-for="(p, pi) in bar.waits" :key="`w${pi}`" class="wait"
                         :style="{ left: `${p.left}px`, width: `${p.width}px`, '--c': row.color }" />
                      <i v-for="(b, bi) in bar.breaks" :key="`b${bi}`" class="seg-break"
                         :style="{ left: `${b.left}px`, width: `${b.width}px`, '--c': row.color }" />
                      <i v-for="(p, pi) in bar.pieces" :key="pi" class="seg hit" @click="pick(row.id)"
                         :style="{ left: `${p.left}px`, width: `${p.width}px`, background: row.color }" />
                    </template>
                  </div>
                </template>
                <span v-for="d in taskDeadlines(row)" :key="d.date" class="diamond small" :class="{ late: d.late, soft: d.soft }"
                      :style="{ left: `${xEnd(d.date)}px` }" />
              </div>
            </template>

            <!-- Team heading with its load, stacked by task; in Compare A's chart above B's -->
            <template v-else-if="row.kind === 'team'">
              <div class="tl-label tl-label-group tl-label-team">
                <button type="button" class="chev" :aria-label="collapsed.has(row.id) && !q ? 'Expand' : 'Collapse'" @click="toggle(row.id)">
                  <i class="pi" :class="collapsed.has(row.id) && !q ? 'pi-chevron-right' : 'pi-chevron-down'" />
                </button>
                <span class="team-text">
                  <span class="name">{{ teamName(row.key) }}</span>
                  <span class="meta">{{ footer.find(f => f.key === row.key)?.size }} · {{ plural(row.count, 'task') }}</span>
                  <span class="meta">{{ footer.find(f => f.key === row.key)?.busy }} until all is done</span>
                </span>
                <template v-for="(c, si) in teamCharts.get(row.key)" :key="si">
                  <span class="y-axis" :style="{ top: `${chartTop(si)}px`, height: `${TEAM_CH}px` }">
                    <span v-if="cmp" class="ab" :class="si ? 'ab-b' : 'ab-a'">{{ si ? 'B' : 'A' }}</span>
                    <span class="y-tick cap">{{ formatNumber(c.cap) }}</span>
                    <span class="y-tick zero">0</span>
                  </span>
                </template>
              </div>
              <div class="tl-track" @mousemove="onTeamMove($event, row.key)" @mouseleave="tip = null; hovered = null">
                <svg v-for="(c, si) in teamCharts.get(row.key)" :key="si" class="tl-load" :width="width" :height="TEAM_CH"
                     :style="{ top: `${chartTop(si)}px` }">
                  <line v-for="(y, i) in c.grid" :key="`g${i}`" x1="0" :x2="width" :y1="y" :y2="y" class="grid-line" />
                  <rect v-for="(r, i) in c.rects" :key="i" class="stack-part hit" :class="{ faded: traced && !traced.has(r.taskId), on: isLit(r.taskId) }"
                        :data-task="r.taskId" :x="r.x" :y="r.y" :width="Math.max(0.5, r.w)" :height="r.h" :fill="r.color"
                        @click.stop="pick(r.taskId)" />
                  <path :d="c.size" class="cap-line" />
                  <line x1="0" :x2="width" :y1="TEAM_CH" :y2="TEAM_CH" class="base-line" />
                </svg>
              </div>
            </template>

            <!-- Task, by team -->
            <template v-else>
              <div class="tl-label tl-label-teamtask hit" @click="pick(rowTaskId(row))"
                   @mouseenter="hovered = rowTaskId(row)" @mouseleave="hovered = null">
                <i v-if="markOf(row)" class="pi dep-mark" :class="markOf(row) === 'before' ? 'pi-arrow-left' : 'pi-arrow-right'"
                   :title="markTitle(markOf(row)!)" />
                <span class="dot" :style="{ background: row.color }" />
                <span class="name">{{ row.tasks.find(Boolean)?.name }}</span>
                <span class="meta">{{ projectNameOf(A, row.tasks.find(Boolean)!.projectId) }}</span>
              </div>
              <div class="tl-track" @mouseenter="hovered = rowTaskId(row)" @mouseleave="hovered = null; tip = null"
                   @mousemove="cmp ? (tip = null) : row.tasks[0] && (tip = taskTip($event, row.tasks[0]))"
                   @dblclick="zoomToRow(row)">
                <div v-for="(s, si) in row.subs" :key="si" class="lane" :class="{ a: cmp && si === 0, b: cmp && si === 1, none: !s }"
                     :style="cmp ? { top: `${PAD + si * (LH + PAIR_GAP)}px`, height: `${LH}px` } : { top: '7px', height: '20px' }">
                  <template v-if="s">
                    <template v-for="(sg, gi) in s.segs" :key="gi">
                      <template v-for="pt in [segParts(sg)]" :key="0">
                        <i v-for="(b, bi) in pt.breaks" :key="`b${bi}`" class="seg-break"
                           :style="{ left: `${b.left}px`, width: `${b.width}px`, '--c': row.color }" />
                        <i v-for="(p, pi) in pt.pieces" :key="pi" class="seg hit" @click="pick(rowTaskId(row))"
                           :style="{ left: `${p.left}px`, width: `${p.width}px`, background: row.color, lineHeight: cmp ? `${LH}px` : '20px' }">{{ p.label }}</i>
                      </template>
                    </template>
                  </template>
                </div>
              </div>
            </template>
          </div>

          <svg class="tl-fg" :width="width" :height="tops.total" :style="{ left: `${lw}px` }">
            <line v-for="(d, i) in deadlineLines" :key="`d${i}`" :x1="d.x" :x2="d.x" :y1="d.top" :y2="d.bottom"
                  class="deadline-line" :class="{ late: d.late, soft: d.soft }" />
            <template v-if="hoverDay !== null">
              <rect v-if="px >= 6" :x="hoverDay * px" y="0" :width="px" :height="tops.total" class="cross" />
              <line :x1="hoverDay * px + px / 2" :x2="hoverDay * px + px / 2" y1="0" :y2="tops.total" class="cross-line" />
            </template>
          </svg>
        </div>

        <!-- Team load, always in view at the bottom of the project view -->
        <div v-if="footerH" ref="footEl" class="tl-foot" :style="{ height: `${footerH}px` }">
          <div class="tl-foot-head">
            <button class="tl-label tl-foot-toggle" type="button" @click="footerOpen = !footerOpen">
              <i class="pi" :class="footerOpen ? 'pi-chevron-down' : 'pi-chevron-up'" />
              Team load
              <span class="meta">{{ hoverDate ? formatDate(hoverDate) : '' }}</span>
            </button>
          </div>
          <template v-if="footerOpen">
            <div v-for="f in footer" :key="f.key" class="tl-foot-row">
              <div class="tl-label">
                <span class="name">{{ f.name }}</span>
                <span class="meta foot-meta">{{ f.size }}<br>{{ footerReadout(f) }}</span>
              </div>
              <div class="tl-track" @mousemove="tip = teamTip($event, f.key)" @mouseleave="tip = null">
                <svg :width="width" :height="FOOT_CH" class="tl-foot-chart">
                  <template v-for="(p, si) in f.paths" :key="si">
                    <template v-if="p">
                      <path v-if="!cmp || si === 1" :d="p.area" class="load-area" :class="{ b: cmp }" />
                      <path :d="p.line" class="load-line" :class="cmp ? (si ? 'b' : 'a') : ''" />
                      <path :d="p.cap" class="cap-line" :class="cmp ? (si ? 'b' : 'a') : ''" />
                    </template>
                  </template>
                  <rect v-if="hoverDay !== null" :x="hoverDay * px" y="0" :width="Math.max(1, px)" :height="FOOT_CH" class="cross strong" />
                </svg>
              </div>
            </div>
          </template>
        </div>
      </div>
    </div>

    <div v-if="tip" class="tl-tip" :style="tipStyle">
      <div class="tip-title">
        <span v-if="tip.color" class="dot" :style="{ background: tip.color }" />
        <strong>{{ tip.title }}</strong>
        <span v-if="tip.subtitle" class="tip-sub">{{ tip.subtitle }}</span>
      </div>
      <table v-if="tip.table" class="ab-table">
        <tr>
          <th />
          <th v-for="s in sides" :key="s.key"><span class="ab" :class="`ab-${s.key}`">{{ s.key.toUpperCase() }}</span></th>
          <th v-if="tip.table.some(r => r.change !== undefined)" />
        </tr>
        <tr v-for="(r, i) in tip.table" :key="i">
          <th>{{ r.label }}</th>
          <td v-for="(c, ci) in r.cells" :key="ci">{{ c }}</td>
          <td v-if="r.change !== undefined" class="ab-change"><ChangeTag :days="r.change" :unit="r.unit" hide-same /></td>
        </tr>
      </table>
      <table v-if="tip.lines?.length" :class="{ 'tip-after': tip.table }">
        <tr v-for="(l, i) in tip.lines" :key="i" :class="{ strong: l.strong, bad: l.bad, warn: l.warn }">
          <th><i v-if="l.icon" class="pi tip-icon" :class="l.icon" />{{ l.label }}</th>
          <td>{{ l.text }}<span v-for="(n, ni) in l.notes" :key="ni" class="tip-note">{{ n }}</span></td>
        </tr>
      </table>
      <div v-if="tip.change !== undefined && tip.change !== null" class="tip-change"><ChangeTag :days="tip.change" long /></div>
    </div>
  </div>
</template>

<style scoped>
.tl { display: flex; flex-direction: column; overflow: hidden; }
.tl.full { position: fixed; inset: 0; z-index: 1000; border-radius: 0; border: none; }
.tl-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 8px 12px;
  border-bottom: 1px solid var(--p-content-border-color);
}
.tl-toolbar :deep(.p-togglebutton-content) { gap: 6px; }
.tl-spacer { flex: 1; }
.tl-sep { width: 1px; height: 20px; background: var(--p-content-border-color); }
.tl-chip { border-radius: var(--radius); padding-block: 2px; font-size: 0.8rem; }
.tl-on { background: var(--p-highlight-background); color: var(--p-highlight-color); border-color: var(--p-primary-color); }
.tl-search {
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
.tl-search .pi { font-size: 0.8rem; }
.tl-search input { flex: 1; min-width: 0; font: inherit; color: var(--p-text-color); background: transparent; border: 0; outline: 0; }
.tl-nomatch { font-size: 0.75rem; white-space: nowrap; }
.tl-search-x { display: grid; place-items: center; padding: 4px; color: inherit; background: transparent; border: 0; border-radius: var(--radius); cursor: pointer; }
.tl-search-x:hover { color: var(--p-text-color); }
.tl-keys { margin: 0 2px; }

.tl-legend {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 16px;
  padding: 6px 12px;
  font-size: 0.75rem;
  color: var(--p-text-muted-color);
  border-bottom: 1px solid var(--p-content-border-color);
}
.tl-legend > span { display: inline-flex; align-items: center; gap: 6px; }

.tl-legend i { display: inline-block; flex: none; }
.lg-bar { width: 18px; height: 8px; border-radius: var(--radius); background: var(--p-text-muted-color); }
.lg-bar.side-a { background: var(--side-a); opacity: 0.5; }
.lg-bar.side-b { background: var(--side-b); }
.lg-wait { width: 18px; height: 8px; background: repeating-linear-gradient(135deg, var(--p-text-muted-color) 0 1.5px, transparent 1.5px 4px); }
.lg-diamond { width: 8px; height: 8px; margin: 0 2px; transform: rotate(45deg); background: var(--p-text-color); }
.lg-cap { width: 18px; height: 0; border-top: 2px dashed var(--p-text-color); opacity: 0.6; }
.lg-ghost { width: 18px; height: 10px; border: 1.5px dashed var(--side-a); border-radius: var(--radius); }
.lg-sep { width: 1px; height: 14px; background: var(--p-content-border-color); }

.tl-scroll {
  overflow: auto;
  /* Room for the vertical scrollbar even when it isn't needed, so its coming and going doesn't refit "All". */
  scrollbar-gutter: stable;
  max-height: 72vh;
  cursor: grab;
  position: relative;
  overscroll-behavior: contain;
  outline: none;
  font-size: 0.8rem;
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
  height: 44px;
  background: var(--p-content-background);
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
  padding: 0 12px 7px;
  font-size: 0.7rem;
  font-weight: 600;
  letter-spacing: 0.05em;
  text-transform: uppercase;
  color: var(--p-text-muted-color);
  background: var(--p-content-background);
  border-right: 1px solid var(--p-content-border-color);
  cursor: default;
}
.tl-resize { position: absolute; top: 0; right: -4px; width: 8px; height: 100%; cursor: col-resize; }
.tl-resize:hover { background: color-mix(in srgb, var(--p-primary-color) 30%, transparent); }
.tl-axis { position: relative; flex: none; cursor: zoom-in; }
.tl-tick { position: absolute; white-space: nowrap; border-left: 1px solid var(--p-content-border-color); }
.tl-tick.top { top: 0; height: 22px; padding: 3px 0; font-weight: 600; color: var(--p-text-muted-color); }
.tl-tick.top span { position: sticky; left: calc(var(--label-w) + 6px); padding: 0 6px; }
.tl-tick.top.strong { border-left-color: var(--p-text-muted-color); }
.tl-tick.bottom {
  top: 22px;
  height: 22px;
  padding: 3px 5px;
  font-size: 0.72rem;
  color: var(--p-text-muted-color);
  border-left-color: color-mix(in srgb, var(--p-content-border-color) 70%, transparent);
  overflow: hidden;
}
.tl-flag {
  position: absolute;
  bottom: 2px;
  padding: 0 7px 0 5px;
  border-radius: 0 var(--radius) var(--radius) 0;
  font-size: 0.7rem;
  font-weight: 600;
  line-height: 15px;
  pointer-events: none;
}
.tl-flag.start { background: var(--p-primary-color); color: var(--p-primary-contrast-color); }
.tl-flag.today { top: 3px; bottom: auto; background: var(--today); color: #fff; }
.tl-pill {
  position: absolute;
  top: 11px;
  transform: translateX(-50%);
  padding: 1px 8px;
  border-radius: var(--radius);
  background: var(--p-primary-color);
  color: var(--p-primary-contrast-color);
  font-size: 0.75rem;
  font-weight: 600;
  white-space: nowrap;
  pointer-events: none;
  z-index: 2;
}

.tl-body { position: relative; }
.tl-bg, .tl-fg { position: absolute; top: 0; pointer-events: none; }
.tl-fg { z-index: 3; overflow: visible; }
.weekend { fill: color-mix(in srgb, var(--p-text-color) 3%, transparent); }
.holiday { fill: color-mix(in srgb, var(--p-text-color) 7%, transparent); }
.month-line { stroke: color-mix(in srgb, var(--p-content-border-color) 80%, transparent); }
.start-line { stroke: var(--p-primary-color); stroke-dasharray: 4 3; }
.today-line { stroke: var(--today); stroke-width: 2; }
.deadline-line { stroke: color-mix(in srgb, var(--p-text-color) 45%, transparent); stroke-dasharray: 3 3; stroke-width: 1.5; }
.deadline-line.late { stroke: var(--bad); }
.deadline-line.soft { opacity: 0.3; }
.cross { fill: color-mix(in srgb, var(--p-primary-color) 10%, transparent); }
.cross-line { stroke: var(--p-primary-color); stroke-width: 1.5; opacity: 0.7; }
.cross.strong { fill: color-mix(in srgb, var(--p-text-color) 40%, transparent); }

.tl-row { display: flex; position: relative; border-bottom: 1px solid color-mix(in srgb, var(--p-content-border-color) 60%, transparent); }
.tl-row.band > .tl-label, .tl-row.band > .tl-track { background-color: color-mix(in srgb, var(--p-content-hover-background) 70%, var(--p-content-background)); }
.tl-row > .tl-label, .tl-row > .tl-track > * { transition: opacity 0.15s; }
.tl-row.dim > .tl-label { opacity: 0.45; }
.tl-row.dim > .tl-track > * { opacity: 0.35; }
.tl-row.focus > .tl-label, .tl-row.focus > .tl-track { background-color: color-mix(in srgb, var(--p-primary-color) 9%, var(--p-content-background)); }
.tl-label {
  position: sticky;
  left: 0;
  z-index: 4;
  width: var(--label-w);
  flex: none;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 0 12px;
  background: var(--p-content-background);
  border-right: 1px solid var(--p-content-border-color);
  cursor: default;
  overflow: hidden;
}
.tl-label .name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.tl-label .name.bad { color: var(--bad); }
.tl-label .name.out { color: var(--p-text-muted-color); text-decoration: line-through; }
.tl-label .meta { margin-left: auto; color: var(--p-text-muted-color); font-size: 0.72rem; font-weight: 400; white-space: nowrap; }
.prio-b { color: var(--side-b-ink); }
.tl-label-group { font-weight: 600; background: var(--p-content-hover-background); }
.tl-project .tl-track, .tl-team .tl-track { background: color-mix(in srgb, var(--p-content-hover-background) 60%, transparent); }
.tl-label-group .name { flex: 0 1 auto; cursor: pointer; }
.chev {
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 18px;
  height: 18px;
  margin-left: -4px;
  padding: 0;
  color: var(--p-text-muted-color);
  background: transparent;
  border: 0;
  border-radius: var(--radius);
  cursor: pointer;
}
.chev:hover { color: var(--p-text-color); background: var(--p-content-background); }
.chev .pi { font-size: 0.7rem; }
.tl-label-team { align-items: flex-start; padding-top: 12px; }
.team-text { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.team-text .name { font-size: 0.875rem; }
.team-text .meta { margin-left: 0; }
.y-axis { position: absolute; right: 8px; width: 40px; pointer-events: none; }
.y-axis .ab { position: absolute; right: 22px; top: 50%; transform: translateY(-50%); }
.y-tick { position: absolute; right: 0; font-size: 0.7rem; font-weight: 500; color: var(--p-text-muted-color); }
.y-tick.cap { top: 0; transform: translateY(-50%); }
.y-tick.zero { bottom: 0; transform: translateY(50%); }

.tl-label-task { align-items: flex-start; padding: 7px 12px 0 30px; cursor: pointer; }
.tl-label-task .head { display: flex; align-items: center; gap: 6px; min-width: 0; width: 100%; padding-right: var(--team-w); }
.lane-name {
  position: absolute;
  right: 12px;
  display: flex;
  align-items: center;
  max-width: calc(var(--team-w) - 8px);
  overflow: hidden;
  font-size: 0.72rem;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--p-text-muted-color);
}
.tick { position: absolute; right: 4px; width: 3px; border-radius: var(--radius); }
.tick.a { background: var(--side-a); }
.tick.b { background: var(--side-b); }
.tl-label-teamtask { padding-left: 30px; cursor: pointer; }
.tl-label-teamtask .meta { max-width: 40%; overflow: hidden; text-overflow: ellipsis; }
.dep-mark { position: absolute; left: 12px; top: 10px; font-size: 0.65rem; color: var(--p-primary-color); }
.tl-label-teamtask .dep-mark { top: 50%; transform: translateY(-50%); }
.dot { width: 9px; height: 9px; border-radius: calc(var(--radius) / 2); flex: none; }

.tl-track { position: relative; flex: 1; }
.lane { position: absolute; left: 0; right: 0; }
.lane.b { background: color-mix(in srgb, var(--side-b) 9%, transparent); }
.lane.none { background: repeating-linear-gradient(90deg, color-mix(in srgb, var(--p-text-muted-color) 25%, transparent) 0 3px, transparent 3px 7px) center / 100% 1px no-repeat; }
.seg {
  position: absolute;
  top: 0;
  bottom: 0;
  border-radius: var(--radius);
  color: #fff;
  font-size: 9px;
  font-weight: 700;
  font-style: normal;
  text-align: center;
  overflow: hidden;
  cursor: pointer;
}
.lane.a .seg { opacity: 0.45; }
/* A holiday inside a bar: the work pauses, so only a thin line carries the bar across. */
.seg-break { position: absolute; top: 50%; height: 0; border-top: 1.5px dotted var(--c); opacity: 0.7; }
.lane.a .seg-break { opacity: 0.35; }
.wait {
  position: absolute;
  top: 2px;
  bottom: 2px;
  border-radius: var(--radius);
  background: repeating-linear-gradient(135deg, var(--c) 0 1.5px, transparent 1.5px 4px);
  opacity: 0.55;
}
.lane.a .wait { opacity: 0.3; }
.tsep { position: absolute; left: 0; right: 0; height: 0; border-top: 1px dotted var(--p-content-border-color); }
.sum { position: absolute; border-radius: var(--radius); cursor: pointer; }
.sum.soft { opacity: 0.45; }
.ghost { position: absolute; top: 6px; height: 18px; border: 1.5px dashed var(--side-a); border-radius: var(--radius); }
/* A project's span: a thin line with end caps, so it doesn't read as one more task bar. `top` is its centre line. */
.sum.span { height: 3px; margin-top: -1.5px; border-radius: 0; }
.sum.span::before, .sum.span::after { content: ''; position: absolute; top: -3px; width: 2px; height: 9px; background: inherit; }
.sum.span::before { left: 0; }
.sum.span::after { right: 0; }
.ghost.span { top: 15px; height: 0; border-width: 2px 0 0; border-radius: 0; }
.done { position: absolute; top: 9px; font-size: 0.72rem; color: var(--p-text-muted-color); white-space: nowrap; pointer-events: none; }
.diamond {
  position: absolute;
  top: 11px;
  width: 10px;
  height: 10px;
  transform: translateX(-5px) rotate(45deg);
  background: var(--p-text-color);
  z-index: 1;
}
.diamond.small { top: 3px; width: 8px; height: 8px; transform: translateX(-4px) rotate(45deg); }
.diamond.late { background: var(--bad); }
.diamond.soft { opacity: 0.3; }
.tl-load { position: absolute; left: 0; overflow: visible; }
.stack-part { stroke: var(--p-content-background); stroke-width: 0.75; cursor: pointer; transition: opacity 0.12s; }
.stack-part.on { stroke: var(--p-text-color); stroke-width: 1; }
.stack-part.faded { opacity: 0.35; }
.grid-line { stroke: color-mix(in srgb, var(--p-content-border-color) 70%, transparent); }
.cap-line { fill: none; stroke: var(--p-text-muted-color); stroke-dasharray: 2 3; }
.cap-line.b { stroke: var(--side-b); }
.base-line { stroke: var(--p-content-border-color); }

.tl-foot {
  position: sticky;
  bottom: 0;
  z-index: 6;
  background: var(--p-content-background);
  border-top: 1px solid var(--p-content-border-color);
  box-shadow: 0 -4px 12px rgb(0 0 0 / 0.05);
}
.tl-foot-head { display: flex; height: 30px; }
.tl-foot-toggle {
  height: 30px;
  white-space: nowrap;
  border: none;
  border-right: 1px solid var(--p-content-border-color);
  font: inherit;
  font-weight: 600;
  color: var(--p-text-color);
  cursor: pointer;
  text-align: left;
}
.tl-foot-toggle .pi { font-size: 0.7rem; color: var(--p-text-muted-color); }
.tl-foot-row { display: flex; height: 44px; border-top: 1px solid color-mix(in srgb, var(--p-content-border-color) 60%, transparent); }
.tl-foot-row .tl-label { align-items: flex-start; padding-top: 6px; }
.tl-foot-row .name { font-weight: 600; }
.foot-meta { text-align: right; line-height: 1.35; }
.tl-foot-chart { position: absolute; top: 6px; left: 0; }
.load-area { fill: color-mix(in srgb, var(--p-primary-color) 25%, transparent); }
.load-area.b { fill: color-mix(in srgb, var(--side-b) 28%, transparent); }
.load-line { fill: none; stroke: var(--p-primary-color); stroke-width: 1.25; }
.load-line.a { stroke: var(--side-a); stroke-dasharray: 3 2; }
.load-line.b { stroke: var(--side-b); }

.tl-tip {
  position: fixed;
  z-index: 1100;
  max-width: 400px;
  min-width: 210px;
  padding: 8px 10px;
  border-radius: var(--radius);
  background: var(--p-content-background);
  color: var(--p-text-color);
  border: 1px solid var(--p-content-border-color);
  box-shadow: var(--p-overlay-popover-shadow);
  pointer-events: none;
  font-size: 0.78rem;
  line-height: 1.45;
}
.tip-title { display: flex; align-items: center; gap: 6px; margin-bottom: 4px; flex-wrap: wrap; font-size: 0.85rem; }
.tip-sub { color: var(--p-text-muted-color); font-size: 0.78rem; }
.tl-tip table { border-collapse: collapse; }
.tl-tip th { text-align: left; vertical-align: top; padding: 2px 10px 2px 0; color: var(--p-text-muted-color); font-weight: 400; white-space: nowrap; }
.tl-tip td { padding: 2px 10px 2px 0; }
.ab-table td { white-space: nowrap; font-variant-numeric: tabular-nums; }
.ab-table .ab-change { padding-right: 0; text-align: right; }
.tl-tip tr.strong th, .tl-tip tr.strong td { color: var(--p-text-color); font-weight: 600; }
.tl-tip tr.bad td { color: var(--bad); }
.tl-tip tr.warn td { color: var(--warn); }
.tip-change { margin-top: 6px; }
.tip-after { margin-top: 4px; }
.tl-tip .tip-note { display: block; color: var(--p-text-muted-color); font-weight: 400; }
.tip-icon { margin-right: 5px; font-size: 0.65rem; color: var(--p-primary-color); }
/* Only one plan shown: nothing to stand back from. */
.lane.solo { background: none; }
.lane.a.solo .seg { opacity: 1; }
.lane.a.solo .seg-break { opacity: 0.7; }
.lane.a.solo .wait { opacity: 0.55; }
</style>
