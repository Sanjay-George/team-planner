<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import Button from 'primevue/button'
import Drawer from 'primevue/drawer'
import { workingDaysBetween, type PlanResult, type RunDetail, type ScenarioDoc, type TaskResult } from '../../api'
import { formatDate, formatNumber } from '../../lib/format'
import { readiness, utilisation, type TimelineLink, type TimelineMark } from '../plan/insights'
import PlanTimeline from '../plan/PlanTimeline.vue'

/**
 * The current plan above its scenario, on one time scale and scrolled together. Selecting a task or project selects
 * it in both; the details drawer compares the selection, or the whole plan. Rows match by key: the alternative is a
 * copy with new ids.
 */
const props = defineProps<{
  current: ScenarioDoc
  alternative: ScenarioDoc
  a: RunDetail | null
  b: RunDetail | null
  /** Full screen: the panes share the whole window. */
  full?: boolean
}>()
const details = defineModel<boolean>('details', { default: false })

const ra = computed(() => props.a?.result ?? null)
const rb = computed(() => props.b?.result ?? null)

const taskA = computed(() => new Map((ra.value?.tasks ?? []).map(t => [t.taskKey, t])))
const taskB = computed(() => new Map((rb.value?.tasks ?? []).map(t => [t.taskKey, t])))
const projA = computed(() => new Map((ra.value?.projects ?? []).map(p => [p.projectKey, p])))
const projB = computed(() => new Map((rb.value?.projects ?? []).map(p => [p.projectKey, p])))
const keyOfId = (doc: ScenarioDoc, id: string) => doc.tasks.find(t => t.id === id)?.key ?? doc.projects.find(p => p.id === id)?.key
const idOfKey = (doc: ScenarioDoc, key: string) => doc.tasks.find(t => t.key === key)?.id ?? doc.projects.find(p => p.key === key)?.id ?? null

/** The selected task or project, by key, shared by both timelines. */
const selKey = ref<string | null>(null)
const selA = computed({
  get: () => (selKey.value ? idOfKey(props.current, selKey.value) : null),
  set: id => (selKey.value = id ? keyOfId(props.current, id) ?? null : null),
})
const selB = computed({
  get: () => (selKey.value ? idOfKey(props.alternative, selKey.value) : null),
  set: id => (selKey.value = id ? keyOfId(props.alternative, id) ?? null : null),
})

const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`
const delta = (a: string | null | undefined, b: string | null | undefined) => (a && b ? workingDaysBetween(a, b) : null)
const deltaText = (d: number) => `${d > 0 ? '+' : '−'}${Math.abs(d)} d`
const toneOf = (d: number) => (d > 0 ? 'worse' : 'better')

/** Badges where the alternative finishes earlier or later. */
const marks = computed(() => {
  const ma = new Map<string, TimelineMark>(), mb = new Map<string, TimelineMark>()
  const mark = (x: { end?: string | null; finished?: boolean }, y: { end?: string | null; finished?: boolean },
                idA: string, idB: string) => {
    if (x.finished === false || y.finished === false) {
      if (x.finished !== y.finished) {
        const worse = y.finished === false
        mb.set(idB, { text: worse ? "can't be planned" : 'planned now', tone: worse ? 'worse' : 'better' })
        ma.set(idA, { text: '', tone: worse ? 'worse' : 'better' })
      }
      return
    }
    const d = delta(x.end, y.end)
    if (!d) return
    mb.set(idB, { text: deltaText(d), tone: toneOf(d) })
    ma.set(idA, { text: '', tone: toneOf(d) })
  }
  for (const [key, t] of taskB.value) {
    const o = taskA.value.get(key)
    if (o) mark(o, t, o.taskId, t.taskId)
  }
  for (const [key, p] of projB.value) {
    const o = projA.value.get(key)
    if (o) mark({ end: o.finish }, { end: p.finish }, o.projectId, p.projectId)
  }
  return { a: ma, b: mb }
})

const range = computed(() => {
  const dates: string[] = []
  for (const r of [ra.value, rb.value]) {
    if (!r) continue
    dates.push(r.startDate)
    r.tasks.forEach(t => { if (t.end) dates.push(t.end); if (t.deadline) dates.push(t.deadline) })
    r.projects.forEach(p => { if (p.finish) dates.push(p.finish); if (p.deadline) dates.push(p.deadline) })
  }
  dates.sort()
  return dates.length ? { from: dates[0], to: dates[dates.length - 1] } : undefined
})
// Projects and teams start collapsed: two scenarios are compared project by project, not task by task.
const link = reactive<TimelineLink>({
  px: 8, left: 0, preset: 'all', from: null,
  collapsed: new Set([...props.current.projects.map(p => p.key),
    ...[...props.current.groups, ...props.alternative.groups].map(g => `team:${g.key}`)]),
})
/** Share of the height for the current plan; 1 or 0 shows only one of the two. */
const split = ref(0.5)
const chrome = computed(() => (props.full ? 280 : 350))
const shown = (side: 'a' | 'b') => (side === 'a' ? split.value > 0 : split.value < 1)
const only = (side: 'a' | 'b') => split.value === (side === 'a' ? 1 : 0)
const paneHeight = (side: 'a' | 'b') =>
  `max(120px, calc((100vh - ${chrome.value}px) * ${side === 'a' ? split.value : 1 - split.value}))`
function showOnly(side: 'a' | 'b') {
  split.value = only(side) ? 0.5 : side === 'a' ? 1 : 0
}

let drag: { y: number; split: number; px: number } | null = null
function onSplitDown(e: PointerEvent) {
  ;(e.currentTarget as HTMLElement).setPointerCapture(e.pointerId)
  drag = { y: e.clientY, split: split.value, px: window.innerHeight - chrome.value }
}
function onSplitMove(e: PointerEvent) {
  if (drag) split.value = Math.min(0.85, Math.max(0.15, drag.split + (e.clientY - drag.y) / drag.px))
}

function status(r: RunDetail | null) {
  if (!r) return { text: 'Not planned', tone: 'warn' }
  if (r.run.status === 'SOLVING') return { text: 'Planning…', tone: 'info' }
  if (r.run.status === 'FAILED') return { text: 'Failed', tone: 'bad' }
  if (r.run.stale) return { text: 'Out of date', tone: 'warn' }
  if (r.result?.unfinishedTasks) return { text: `${plural(r.result.unfinishedTasks, 'task')} can't be planned`, tone: 'bad' }
  return { text: r.result?.endDate ? `Done by ${formatDate(r.result.endDate)}` : 'Planned', tone: 'ok' }
}
const endDelta = computed(() => (props.a?.run.status === 'DONE' && props.b?.run.status === 'DONE'
  && !ra.value?.unfinishedTasks && !rb.value?.unfinishedTasks ? delta(ra.value?.endDate, rb.value?.endDate) : null))

// ---- Details ----

interface Row { label: string; a: string; b: string; note?: string; tone?: 'better' | 'worse'; section?: boolean }

function dateRow(label: string, a: string | null | undefined, b: string | null | undefined): Row {
  const d = delta(a, b)
  return { label, a: a ? formatDate(a) : '—', b: b ? formatDate(b) : '—', note: d ? deltaText(d) : undefined, tone: d ? toneOf(d) : undefined }
}
const countRow = (label: string, a: number, b: number, text: (n: number) => string): Row =>
  ({ label, a: text(a), b: text(b), tone: a === b ? undefined : b > a ? 'worse' : 'better' })
const section = (label: string): Row => ({ label, a: '', b: '', section: true })

function lateCount(r: PlanResult) {
  return [...r.projects, ...r.tasks].filter(x => x.deadline && ((x.lateDays ?? 0) > 0 || ('finished' in x && !x.finished))).length
}

function planRows(a: PlanResult, b: PlanResult): Row[] {
  const out = [
    dateRow('Done by', a.endDate, b.endDate),
    countRow('Deadlines missed', lateCount(a), lateCount(b), String),
    countRow("Can't be planned", a.unfinishedTasks, b.unfinishedTasks, n => plural(n, 'task')),
    section('Projects done'),
    ...a.projects.map(p => dateRow(p.name, p.finish, projB.value.get(p.projectKey)?.finish)),
    section('Teams'),
  ]
  const team = (r: PlanResult, g?: PlanResult['groups'][number]) => {
    const u = g ? utilisation(r, g.groupId) : null
    return g ? `${formatNumber(g.capacity)} ${g.capacity === 1 ? 'person' : 'people'}${u === null ? '' : `, ${Math.round(u * 100)}% busy`}` : '—'
  }
  for (const key of new Set([...a.groups, ...b.groups].map(g => g.groupKey))) {
    const ga = a.groups.find(g => g.groupKey === key), gb = b.groups.find(g => g.groupKey === key)
    out.push({ label: (gb ?? ga)!.name, a: team(a, ga), b: team(b, gb) })
  }
  return out
}

const readyA = computed(() => (ra.value ? readiness(ra.value, props.current) : new Map()))
const readyB = computed(() => (rb.value ? readiness(rb.value, props.alternative) : new Map()))

/** How many people of a team work on the task at a time (a range when it varies), and the most allowed. */
function teamPeople(doc: ScenarioDoc, t: TaskResult | undefined, groupKey: string) {
  const g = doc.groups.find(x => x.key === groupKey)
  const d = t && g && doc.tasks.find(x => x.id === t.taskId)?.demands.find(x => x.groupId === g.id)
  if (!t || !g || !d) return null
  const counts = t.allocations.filter(s => s.groupId === g.id).map(s => s.people)
  const lo = Math.min(...counts), hi = Math.max(...counts)
  const used = !counts.length ? '—' : lo === hi ? formatNumber(lo) : `${formatNumber(lo)}–${formatNumber(hi)}`
  return `${used} of max ${formatNumber(d.people)}`
}

function taskRows(key: string): Row[] {
  const a = taskA.value.get(key), b = taskB.value.get(key)
  const days = (t?: TaskResult) => (t?.startDay != null && t.endDay != null ? plural(t.endDay - t.startDay + 1, 'day') : '—')
  const waited = (m: Map<string, { waited: number }>, t?: TaskResult) => {
    const w = t ? m.get(t.taskId)?.waited ?? 0 : 0
    return w ? plural(w, 'day') : '—'
  }
  const late = (t?: TaskResult) => (!t?.deadline ? '—' : t.lateDays ? `${plural(t.lateDays, 'day')} late` : 'on time')
  const out = [
    dateRow('Starts', a?.start, b?.start),
    dateRow('Done', a?.end, b?.end),
    { label: 'Takes', a: days(a), b: days(b) },
    { label: 'Waits', a: waited(readyA.value, a), b: waited(readyB.value, b) },
    { label: 'Deadline', a: late(a), b: late(b) },
  ]
  const groups = [...props.alternative.groups, ...props.current.groups.filter(g => !props.alternative.groups.some(x => x.key === g.key))]
  const teams = groups.map(g => ({ g, a: teamPeople(props.current, a, g.key), b: teamPeople(props.alternative, b, g.key) }))
  if (teams.some(x => x.a || x.b)) out.push(section('People'))
  for (const x of teams) if (x.a || x.b) out.push({ label: x.g.name, a: x.a ?? '—', b: x.b ?? '—' })
  return out
}

function projectRows(key: string): Row[] {
  const a = projA.value.get(key), b = projB.value.get(key)
  const late = (p?: typeof a) => (!p?.deadline ? '—' : p.lateDays ? `${plural(p.lateDays, 'day')} late` : 'on time')
  return [
    dateRow('Starts', a?.start, b?.start),
    dateRow('Done', a?.finish, b?.finish),
    { label: 'Deadline', a: late(a), b: late(b) },
  ]
}

const selection = computed(() => {
  const key = selKey.value
  if (!key) return null
  const t = taskA.value.get(key) ?? taskB.value.get(key)
  if (t) return { name: t.name, rows: taskRows(key) }
  const p = projA.value.get(key) ?? projB.value.get(key)
  return p ? { name: p.name, rows: projectRows(key) } : null
})

const rows = computed(() => {
  if (!ra.value || !rb.value) return []
  return (selection.value?.rows ?? planRows(ra.value, rb.value)).map(r => ({ ...r, differs: !r.section && r.a !== r.b }))
})
</script>

<template>
  <section class="cmp">
    <template v-for="side in (['a', 'b'] as const)" :key="side">
    <div v-if="side === 'b' && shown('a') && shown('b')" class="cmp-split" title="Drag to resize · double-click to share evenly"
         @pointerdown="onSplitDown" @pointermove="onSplitMove" @pointerup="drag = null" @pointercancel="drag = null"
         @dblclick="split = 0.5" />
    <div class="cmp-pane">
      <header class="cmp-pane-head">
        <span class="cmp-label" :class="side">{{ side === 'a' ? 'Current' : 'Scenario' }}</span>
        <span class="cmp-status" :class="`is-${status(side === 'a' ? a : b).tone}`">
          <i v-if="(side === 'a' ? a : b)?.run.status === 'SOLVING'" class="pi pi-spin pi-spinner" />
          {{ status(side === 'a' ? a : b).text }}
        </span>
        <span v-if="side === 'b' && endDelta" class="tag" :class="toneOf(endDelta)">{{ deltaText(endDelta) }}</span>
        <span class="spacer" />
        <Button v-tooltip.left="only(side) ? 'Show both' : 'Show only this one'" text rounded size="small" severity="secondary"
                :icon="only(side) ? 'pi pi-arrow-down-left-and-arrow-up-right-to-center' : 'pi pi-arrow-up-right-and-arrow-down-left-from-center'"
                :aria-label="only(side) ? 'Show both' : 'Show only this one'" @click="showOnly(side)" />
      </header>
      <template v-if="shown(side)">
        <PlanTimeline v-if="side === 'a' && ra" v-model:selected="selA" :result="ra" :doc="current" :range="range"
                      :link="link" :marks="marks.a" :max-height="paneHeight('a')" compact />
        <PlanTimeline v-else-if="side === 'b' && rb" v-model:selected="selB" :result="rb" :doc="alternative" :range="range"
                      :link="link" :marks="marks.b" :max-height="paneHeight('b')" compact :bare="shown('a')" />
        <div v-else class="cmp-empty" :style="{ height: paneHeight(side) }" />
      </template>
    </div>
    </template>

    <Drawer v-model:visible="details" position="right" :modal="false" style="width: min(460px, 100vw)">
      <template #header>
        <div class="cmp-details-head">
          <Button v-if="selKey" v-tooltip.bottom="'Whole plan'" icon="pi pi-arrow-left" text rounded size="small"
                  aria-label="Whole plan" @click="selKey = null" />
          <strong>{{ selection?.name ?? 'Whole plan' }}</strong>
        </div>
      </template>
      <table v-if="rows.length" class="cmp-table">
        <thead><tr><th /><th>Current</th><th>Scenario</th></tr></thead>
        <tbody>
          <tr v-for="(r, i) in rows" :key="i" :class="{ section: r.section, differs: r.differs }">
            <th v-if="r.section" colspan="3">{{ r.label }}</th>
            <template v-else>
              <th>{{ r.label }}</th>
              <td>{{ r.a }}</td>
              <td>{{ r.b }} <span v-if="r.note" class="tag" :class="r.tone">{{ r.note }}</span></td>
            </template>
          </tr>
        </tbody>
      </table>
      <p v-else class="muted">Plan both first.</p>
    </Drawer>
  </section>
</template>

<style scoped>
.cmp { display: flex; flex-direction: column; gap: 6px; }
.spacer { flex: 1; }
.cmp-split { height: 8px; margin: -2px 0; cursor: row-resize; touch-action: none; display: grid; place-items: center; }
.cmp-split::after { content: ''; width: 48px; height: 4px; border-radius: 2px; background: var(--p-content-border-color); }
.cmp-split:hover::after { background: var(--p-primary-color); }
.muted { color: var(--p-text-muted-color); }
.cmp-pane { min-width: 0; display: flex; flex-direction: column; gap: 6px; }
.cmp-pane-head { display: flex; align-items: center; gap: 10px; }
.cmp-label { padding: 1px 10px; border-radius: 6px; font-weight: 700; font-size: 0.85rem; }
.cmp-label.a { background: var(--p-content-hover-background); border: 1px solid var(--p-content-border-color); }
.cmp-label.b { background: color-mix(in srgb, var(--p-amber-400) 30%, transparent); border: 1px solid var(--p-amber-500); }
.cmp-status { font-size: 0.9rem; color: var(--p-text-muted-color); display: inline-flex; align-items: center; gap: 6px; }
.cmp-status.is-warn { color: var(--p-orange-600); }
.cmp-status.is-bad { color: var(--p-red-500); }
.cmp-empty { border: 1px dashed var(--p-content-border-color); border-radius: 12px; }

.cmp-details-head { display: flex; align-items: center; gap: 6px; min-width: 0; }
.cmp-details-head strong { font-size: 1.05rem; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cmp-table { width: 100%; border-collapse: collapse; font-size: 0.9rem; }
.cmp-table thead th { text-align: left; font-size: 0.8rem; color: var(--p-text-muted-color); font-weight: 600; padding: 4px 6px; border-bottom: 1px solid var(--p-content-border-color); }
.cmp-table tbody th { text-align: left; font-weight: 500; color: var(--p-text-muted-color); padding: 5px 6px; vertical-align: top; }
.cmp-table td { padding: 5px 6px; vertical-align: top; white-space: nowrap; }
.cmp-table tr { border-bottom: 1px solid color-mix(in srgb, var(--p-content-border-color) 50%, transparent); }
.cmp-table tr.differs { background: color-mix(in srgb, var(--p-amber-400) 12%, transparent); }
.cmp-table tr.differs th { color: var(--p-text-color); }
.cmp-table tr.section th { padding-top: 14px; font-size: 0.75rem; text-transform: uppercase; letter-spacing: 0.05em; font-weight: 700; }
.tag { display: inline-block; margin-left: 4px; padding: 0 6px; border-radius: 8px; font-size: 0.75rem; font-weight: 600; }
.tag.better { color: var(--p-green-700); background: color-mix(in srgb, var(--p-green-500) 18%, transparent); }
.tag.worse { color: var(--p-red-600); background: color-mix(in srgb, var(--p-red-500) 15%, transparent); }
:global(.app-dark) .tag.better { color: var(--p-green-300); background: color-mix(in srgb, var(--p-green-500) 28%, transparent); }
:global(.app-dark) .tag.worse { color: var(--p-red-300); background: color-mix(in srgb, var(--p-red-500) 28%, transparent); }
</style>
