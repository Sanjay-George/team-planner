<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import Button from 'primevue/button'
import SelectButton from 'primevue/selectbutton'
import ToggleSwitch from 'primevue/toggleswitch'
import { workingDaysBetween, type PlanResult, type RunDetail, type ScenarioDoc, type TaskResult } from '../../api'
import type { Change } from '../../lib/diff'
import { formatDate, formatNumber } from '../../lib/format'
import { readiness, utilisation, type TimelineLink, type TimelineMark } from '../plan/insights'
import PlanTimeline from '../plan/PlanTimeline.vue'

/**
 * Two plans, one above the other (or side by side), on the same time scale and scrolled together, with a properties
 * pane that compares whatever is selected — the whole plan, a project or a task. Modelled on comparing query plans
 * in Azure Data Studio. Rows are matched by key, since the what-if is a copy with new ids.
 */
const props = defineProps<{
  original: ScenarioDoc
  whatIf: ScenarioDoc
  a: RunDetail | null
  b: RunDetail | null
  changes: Change[]
}>()

function stored<T extends string | boolean>(key: string, fallback: T): T {
  try {
    const v = localStorage.getItem(`team-planner.compare.${key}`)
    if (v !== null) return JSON.parse(v) as T
  } catch { /* storage blocked */ }
  return fallback
}
function remember(key: string, v: unknown) {
  try { localStorage.setItem(`team-planner.compare.${key}`, JSON.stringify(v)) } catch { /* storage blocked */ }
}

const layout = ref<'stack' | 'side'>(stored('layout', 'stack'))
const highlight = ref(stored('highlight', true))
const onlyDiffs = ref(stored('only-differences', false))
const showChanges = ref(false)
watch(layout, v => remember('layout', v))
watch(highlight, v => remember('highlight', v))
watch(onlyDiffs, v => remember('only-differences', v))
const layoutOptions = [
  { value: 'stack', icon: 'pi pi-pause rotate', label: 'Top and bottom' },
  { value: 'side', icon: 'pi pi-pause', label: 'Side by side' },
]

const ra = computed(() => props.a?.result ?? null)
const rb = computed(() => props.b?.result ?? null)
const both = computed(() => !!ra.value && !!rb.value)

// ---- Matching by key ----

const taskA = computed(() => new Map((ra.value?.tasks ?? []).map(t => [t.taskKey, t])))
const taskB = computed(() => new Map((rb.value?.tasks ?? []).map(t => [t.taskKey, t])))
const projA = computed(() => new Map((ra.value?.projects ?? []).map(p => [p.projectKey, p])))
const projB = computed(() => new Map((rb.value?.projects ?? []).map(p => [p.projectKey, p])))
const keyOfId = (doc: ScenarioDoc, id: string) => doc.tasks.find(t => t.id === id)?.key ?? doc.projects.find(p => p.id === id)?.key
const idOfKey = (doc: ScenarioDoc, key: string) => doc.tasks.find(t => t.key === key)?.id ?? doc.projects.find(p => p.key === key)?.id ?? null

/** The selected task or project, by key, shared by both timelines. */
const selKey = ref<string | null>(null)
const selA = computed({
  get: () => (selKey.value ? idOfKey(props.original, selKey.value) : null),
  set: id => (selKey.value = id ? keyOfId(props.original, id) ?? null : null),
})
const selB = computed({
  get: () => (selKey.value ? idOfKey(props.whatIf, selKey.value) : null),
  set: id => (selKey.value = id ? keyOfId(props.whatIf, id) ?? null : null),
})

// ---- Text ----

const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`
const FRACTIONS: Record<string, string> = { '0.25': '¼', '0.5': '½', '0.75': '¾' }
const fte = (n: number) => FRACTIONS[String(n)] ?? formatNumber(n)
function delta(a: string | null | undefined, b: string | null | undefined) {
  return a && b ? workingDaysBetween(a, b) : null
}
const deltaText = (d: number) => `${d > 0 ? '+' : '−'}${Math.abs(d)} d`

// ---- Badges on the timelines ----

const marks = computed(() => {
  const ma = new Map<string, TimelineMark>(), mb = new Map<string, TimelineMark>()
  if (!highlight.value || !ra.value || !rb.value) return { a: ma, b: mb }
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
    const tone = d > 0 ? 'worse' : 'better'
    mb.set(idB, { text: deltaText(d), tone })
    ma.set(idA, { text: '', tone })
  }
  for (const [key, t] of taskB.value) {
    const o = taskA.value.get(key)
    if (!o) mb.set(t.taskId, { text: 'new', tone: 'new' })
    else mark(o, t, o.taskId, t.taskId)
  }
  for (const [key, t] of taskA.value) if (!taskB.value.has(key)) ma.set(t.taskId, { text: 'not in what-if', tone: 'gone' })
  for (const [key, p] of projB.value) {
    const o = projA.value.get(key)
    if (!o) mb.set(p.projectId, { text: 'new', tone: 'new' })
    else mark({ end: o.finish }, { end: p.finish }, o.projectId, p.projectId)
  }
  for (const [key, p] of projA.value) if (!projB.value.has(key)) ma.set(p.projectId, { text: 'not in what-if', tone: 'gone' })
  return { a: ma, b: mb }
})

// ---- Shared time scale ----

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
const link = reactive<TimelineLink>({ px: 8, left: 0, preset: 'all', from: null })
const paneHeight = computed(() => (layout.value === 'stack' ? 'max(320px, calc((100vh - 300px) / 2))' : 'max(420px, calc(100vh - 300px))'))

// ---- Properties ----

interface Prop { label: string; a: string; b: string; note?: string; tone?: 'better' | 'worse'; section?: boolean }

function dateRow(label: string, a: string | null | undefined, b: string | null | undefined, missing = '—'): Prop {
  const d = delta(a, b)
  return {
    label, a: a ? formatDate(a) : missing, b: b ? formatDate(b) : missing,
    note: d ? deltaText(d) : undefined, tone: d ? (d > 0 ? 'worse' : 'better') : undefined,
  }
}

function deadlinesMissed(r: PlanResult) {
  const all = [...r.projects.filter(p => p.deadline), ...r.tasks.filter(t => t.deadline)]
  const late = all.filter(x => (x.lateDays ?? 0) > 0 || ('finished' in x && !x.finished)).length
  return { all: all.length, late }
}

function planProps(a: PlanResult, b: PlanResult): Prop[] {
  const da = deadlinesMissed(a), db = deadlinesMissed(b)
  const out: Prop[] = [
    dateRow('Everything done by', a.endDate, b.endDate),
    {
      label: 'Deadlines missed', a: da.all ? `${da.late} of ${da.all}` : 'none set', b: db.all ? `${db.late} of ${db.all}` : 'none set',
      tone: db.late === da.late ? undefined : db.late > da.late ? 'worse' : 'better',
    },
    {
      label: "Can't be planned", a: plural(a.unfinishedTasks, 'task'), b: plural(b.unfinishedTasks, 'task'),
      tone: b.unfinishedTasks === a.unfinishedTasks ? undefined : b.unfinishedTasks > a.unfinishedTasks ? 'worse' : 'better',
    },
    { label: 'Projects', a: '', b: '', section: true },
  ]
  const keys = [...new Set([...a.projects.map(p => p.projectKey), ...b.projects.map(p => p.projectKey)])]
  for (const key of keys) {
    const pa = projA.value.get(key), pb = projB.value.get(key)
    out.push(dateRow(pb?.name ?? pa?.name ?? '?', pa?.finish, pb?.finish, pa && pb ? '—' : 'not there'))
  }
  out.push({ label: 'Teams', a: '', b: '', section: true })
  const groupKeys = [...new Set([...a.groups.map(g => g.groupKey), ...b.groups.map(g => g.groupKey)])]
  for (const key of groupKeys) {
    const ga = a.groups.find(g => g.groupKey === key), gb = b.groups.find(g => g.groupKey === key)
    const busy = (r: PlanResult, id?: string) => {
      const u = id ? utilisation(r, id) : null
      return u === null ? '—' : `${Math.round(u * 100)}%`
    }
    const name = gb?.name ?? ga?.name ?? '?'
    out.push({
      label: `${name}: people`,
      a: ga ? formatNumber(ga.capacity) : 'not there',
      b: gb ? formatNumber(gb.capacity) : 'not there',
    })
    if (ga && gb) out.push({ label: `${name}: busy`, a: busy(a, ga.groupId), b: busy(b, gb.groupId) })
  }
  return out
}

const readyA = computed(() => (ra.value ? readiness(ra.value, props.original) : new Map()))
const readyB = computed(() => (rb.value ? readiness(rb.value, props.whatIf) : new Map()))

/** A task's work for one team: person-days, and how many people work on it at a time (a range when it varies). */
function teamWork(doc: ScenarioDoc, t: TaskResult | undefined, groupKey: string) {
  if (!t) return null
  const g = doc.groups.find(x => x.key === groupKey)
  const d = g && doc.tasks.find(x => x.id === t.taskId)?.demands.find(x => x.groupId === g.id)
  if (!g || !d) return { days: 'none', people: 'none' }
  const ftes = t.allocations.filter(s => s.groupId === g.id).map(s => s.fte)
  const lo = Math.min(...ftes), hi = Math.max(...ftes)
  return { days: formatNumber(d.effort), people: !ftes.length ? '—' : lo === hi ? fte(lo) : `${fte(lo)}–${fte(hi)}` }
}

const parallel = (doc: ScenarioDoc, t: TaskResult) => doc.tasks.find(x => x.id === t.taskId)?.parallelPct ?? doc.parallelPct

function taskProps(key: string): Prop[] {
  const a = taskA.value.get(key), b = taskB.value.get(key)
  const missing = 'not there'
  const project = (doc: ScenarioDoc, t?: TaskResult) => (t ? doc.projects.find(p => p.id === t.projectId)?.name ?? '?' : missing)
  const days = (t?: TaskResult) => (t?.startDay != null && t.endDay != null ? plural(t.endDay - t.startDay + 1, 'working day') : t ? '—' : missing)
  const waited = (m: Map<string, { waited: number }>, t?: TaskResult) => {
    const w = t ? m.get(t.taskId)?.waited ?? 0 : null
    return w === null ? missing : w ? plural(w, 'working day') : 'none'
  }
  const late = (t?: TaskResult) => (!t ? missing : !t.deadline ? 'no deadline' : t.lateDays ? `${plural(t.lateDays, 'working day')} late` : 'on time')
  const out: Prop[] = [
    { label: 'Project', a: project(props.original, a), b: project(props.whatIf, b) },
    dateRow('Starts', a?.start, b?.start, a && b ? '—' : missing),
    dateRow('Done', a?.end, b?.end, a && b ? '—' : missing),
    { label: 'Takes', a: days(a), b: days(b) },
    { label: 'Parallel', a: a ? `${parallel(props.original, a)}%` : missing, b: b ? `${parallel(props.whatIf, b)}%` : missing },
    { label: 'Waits for its crew', a: waited(readyA.value, a), b: waited(readyB.value, b) },
    { label: 'Deadline', a: late(a), b: late(b) },
    { label: 'Teams', a: '', b: '', section: true },
  ]
  const groupKeys = [...new Set([...props.original.groups.map(g => g.key), ...props.whatIf.groups.map(g => g.key)])]
  for (const gk of groupKeys) {
    const name = props.whatIf.groups.find(g => g.key === gk)?.name ?? props.original.groups.find(g => g.key === gk)?.name ?? '?'
    const wa = teamWork(props.original, a, gk), wb = teamWork(props.whatIf, b, gk)
    if ((!wa || wa.days === 'none') && (!wb || wb.days === 'none')) continue
    out.push({ label: `${name}: person-days`, a: wa?.days ?? missing, b: wb?.days ?? missing })
    out.push({ label: `${name}: people`, a: wa?.people ?? missing, b: wb?.people ?? missing })
  }
  return out
}

function projectProps(key: string): Prop[] {
  const a = projA.value.get(key), b = projB.value.get(key)
  const missing = 'not there'
  const count = (r: PlanResult | null, id?: string) => (r && id ? plural(r.tasks.filter(t => t.projectId === id).length, 'task') : missing)
  const late = (p?: typeof a) => (!p ? missing : !p.deadline ? 'no deadline' : p.lateDays ? `${plural(p.lateDays, 'working day')} late` : 'on time')
  return [
    { label: 'Priority', a: a ? `P${a.priority}` : missing, b: b ? `P${b.priority}` : missing },
    { label: 'Tasks', a: count(ra.value, a?.projectId), b: count(rb.value, b?.projectId) },
    dateRow('Starts', a?.start, b?.start, a && b ? '—' : missing),
    dateRow('Done', a?.finish, b?.finish, a && b ? '—' : missing),
    dateRow('Deadline', a?.deadline, b?.deadline, a && b ? 'none' : missing),
    { label: 'Deadline met', a: late(a), b: late(b) },
  ]
}

const selection = computed(() => {
  const key = selKey.value
  if (!key) return null
  const t = taskB.value.get(key) ?? taskA.value.get(key)
  if (t) return { kind: 'Task', name: t.name, rows: taskProps(key) }
  const p = projB.value.get(key) ?? projA.value.get(key)
  if (p) return { kind: 'Project', name: p.name, rows: projectProps(key) }
  return null
})

const properties = computed(() => {
  if (!ra.value || !rb.value) return []
  const rows = selection.value?.rows ?? planProps(ra.value, rb.value)
  const differs = (p: Prop) => !p.section && p.a !== p.b
  const marked = rows.map(p => ({ ...p, differs: differs(p) }))
  if (!onlyDiffs.value) return marked
  // Keep a section heading only when something under it differs.
  const out: typeof marked = []
  marked.forEach((p, i) => {
    if (!p.section) { if (p.differs) out.push(p); return }
    for (let j = i + 1; j < marked.length && !marked[j].section; j++) {
      if (marked[j].differs) { out.push(p); return }
    }
  })
  return out
})
const diffCount = computed(() => properties.value.filter(p => p.differs).length)

function status(r: RunDetail | null) {
  if (!r) return { text: 'Not planned yet', tone: 'warn' }
  if (r.run.status === 'SOLVING') return { text: 'Planning…', tone: 'info' }
  if (r.run.status === 'FAILED') return { text: 'Planning failed', tone: 'bad' }
  if (r.run.stale) return { text: 'Inputs changed since — plan again', tone: 'warn' }
  return { text: r.result?.endDate ? `Done by ${formatDate(r.result.endDate)}` : 'Planned', tone: 'ok' }
}

const changeIcon: Record<Change['what'], string> = { added: 'pi pi-plus', removed: 'pi pi-minus', changed: 'pi pi-pencil' }
</script>

<template>
  <section class="cmp">
    <div class="cmp-changes" :class="{ none: !changes.length }">
      <button v-if="changes.length" type="button" class="cmp-changes-head" @click="showChanges = !showChanges">
        <i class="pi" :class="showChanges ? 'pi-chevron-down' : 'pi-chevron-right'" />
        <strong>The what-if differs from the original in {{ plural(changes.length, 'place') }}</strong>
        <span class="muted">{{ changes.slice(0, 3).map(c => c.name).join(', ') }}{{ changes.length > 3 ? '…' : '' }}</span>
      </button>
      <span v-else class="muted">
        <i class="pi pi-info-circle" /> The what-if has the same inputs as the original. Change something under "What-if inputs" first.
      </span>
      <ul v-if="showChanges && changes.length" class="cmp-change-list">
        <li v-for="(c, i) in changes" :key="i" :class="`is-${c.what}`">
          <i :class="changeIcon[c.what]" />
          <span class="kind">{{ c.kind === 'scenario' ? '' : c.kind }}</span>
          <strong>{{ c.name }}</strong> {{ c.text }}
        </li>
      </ul>
    </div>

    <div class="cmp-bar">
      <SelectButton v-model="layout" :options="layoutOptions" option-value="value" option-label="label" :allow-empty="false" size="small">
        <template #option="{ option }"><i :class="option.icon" /> {{ option.label }}</template>
      </SelectButton>
      <label class="cmp-toggle"><ToggleSwitch v-model="highlight" /> Highlight differences</label>
      <span class="spacer" />
      <span class="muted">Both plans use the same time scale and scroll together. Select a task or project to compare it.</span>
    </div>

    <div class="cmp-body">
      <div class="cmp-panes" :class="layout">
        <div v-for="side in (['a', 'b'] as const)" :key="side" class="cmp-pane">
          <header class="cmp-pane-head">
            <span class="cmp-label" :class="side">{{ side === 'a' ? 'Original' : 'What-if' }}</span>
            <span class="cmp-status" :class="`is-${status(side === 'a' ? a : b).tone}`">
              <i v-if="(side === 'a' ? a : b)?.run.status === 'SOLVING'" class="pi pi-spin pi-spinner" />
              {{ status(side === 'a' ? a : b).text }}
            </span>
          </header>
          <PlanTimeline v-if="side === 'a' && ra" v-model:selected="selA" :result="ra" :doc="original" :range="range"
                        :link="link" :marks="marks.a" :max-height="paneHeight" compact />
          <PlanTimeline v-else-if="side === 'b' && rb" v-model:selected="selB" :result="rb" :doc="whatIf" :range="range"
                        :link="link" :marks="marks.b" :max-height="paneHeight" compact />
          <div v-else class="cmp-empty">No plan yet. Use "Plan both" above.</div>
        </div>
      </div>

      <aside class="cmp-props">
        <header class="cmp-props-head">
          <div>
            <div class="muted small">{{ selection ? selection.kind : 'Whole plan' }}</div>
            <strong>{{ selection ? selection.name : 'Properties' }}</strong>
          </div>
          <Button v-if="selKey" icon="pi pi-times" text rounded size="small" aria-label="Back to the whole plan"
                  v-tooltip.left="'Back to the whole plan'" @click="selKey = null" />
        </header>
        <template v-if="both">
          <label class="cmp-toggle small"><ToggleSwitch v-model="onlyDiffs" /> Only differences ({{ diffCount }})</label>
          <table class="cmp-table">
            <thead><tr><th /><th>Original</th><th>What-if</th></tr></thead>
            <tbody>
              <tr v-for="(p, i) in properties" :key="i" :class="{ section: p.section, differs: p.differs }">
                <template v-if="p.section"><th colspan="3">{{ p.label }}</th></template>
                <template v-else>
                  <th>
                    <span class="ne" :title="p.differs ? 'Different' : undefined">{{ p.differs ? '≠' : '' }}</span>
                    {{ p.label }}
                  </th>
                  <td>{{ p.a }}</td>
                  <td>
                    {{ p.b }}
                    <span v-if="p.note" class="tag" :class="p.tone">{{ p.note }}</span>
                  </td>
                </template>
              </tr>
            </tbody>
          </table>
          <p v-if="!properties.length" class="muted small">No differences.</p>
        </template>
        <p v-else class="muted small">Plan both to compare them here.</p>
      </aside>
    </div>
  </section>
</template>

<style scoped>
.cmp { display: flex; flex-direction: column; gap: 12px; }
.muted { color: var(--p-text-muted-color); }
.small { font-size: 0.85rem; }
.spacer { flex: 1; }
.cmp-changes {
  border: 1px solid color-mix(in srgb, var(--p-amber-500) 45%, var(--p-content-border-color));
  background: color-mix(in srgb, var(--p-amber-400) 10%, var(--p-content-background));
  border-radius: 10px;
  padding: 8px 12px;
}
.cmp-changes.none { border-color: var(--p-content-border-color); background: var(--p-content-background); }
.cmp-changes-head {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  border: none;
  background: transparent;
  font: inherit;
  color: var(--p-text-color);
  cursor: pointer;
  text-align: left;
  padding: 2px 0;
}
.cmp-changes-head .muted { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; min-width: 0; }
.cmp-change-list { list-style: none; margin: 8px 0 2px; padding: 0; display: grid; gap: 4px; }
.cmp-change-list li { display: flex; align-items: baseline; gap: 8px; }
.cmp-change-list .pi { font-size: 0.75rem; width: 14px; }
.cmp-change-list .is-added .pi { color: var(--p-green-600); }
.cmp-change-list .is-removed .pi { color: var(--p-red-500); }
.cmp-change-list .is-changed .pi { color: var(--p-amber-600); }
.cmp-change-list .kind { color: var(--p-text-muted-color); font-size: 0.8rem; text-transform: uppercase; letter-spacing: 0.04em; min-width: 4.5rem; }
.cmp-bar { display: flex; align-items: center; gap: 16px; flex-wrap: wrap; }
.cmp-bar :deep(.p-togglebutton-content) { gap: 6px; }
.cmp-bar :deep(.rotate) { transform: rotate(90deg); }
.cmp-toggle { display: inline-flex; align-items: center; gap: 8px; cursor: pointer; }
.cmp-body { display: grid; grid-template-columns: minmax(0, 1fr) 400px; gap: 12px; align-items: start; }
@media (max-width: 1280px) { .cmp-body { grid-template-columns: minmax(0, 1fr); } }
.cmp-panes { display: grid; gap: 12px; min-width: 0; }
.cmp-panes.side { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); }
.cmp-pane { min-width: 0; display: flex; flex-direction: column; gap: 6px; }
.cmp-pane-head { display: flex; align-items: center; gap: 12px; }
.cmp-label { padding: 2px 10px; border-radius: 6px; font-weight: 700; font-size: 0.85rem; letter-spacing: 0.02em; }
.cmp-label.a { background: var(--p-content-hover-background); color: var(--p-text-color); border: 1px solid var(--p-content-border-color); }
.cmp-label.b { background: color-mix(in srgb, var(--p-amber-400) 30%, transparent); color: var(--p-text-color); border: 1px solid var(--p-amber-500); }
.cmp-status { font-size: 0.9rem; color: var(--p-text-muted-color); display: inline-flex; align-items: center; gap: 6px; }
.cmp-status.is-warn { color: var(--p-orange-600); }
.cmp-status.is-bad { color: var(--p-red-500); }
.cmp-empty { padding: 40px; text-align: center; color: var(--p-text-muted-color); border: 1px dashed var(--p-content-border-color); border-radius: 12px; }

.cmp-props {
  position: sticky;
  top: 12px;
  border: 1px solid var(--p-content-border-color);
  border-radius: 12px;
  background: var(--p-content-background);
  padding: 12px 14px;
  max-height: calc(100vh - 24px);
  overflow: auto;
}
.cmp-props-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 8px; margin-bottom: 8px; }
.cmp-props-head strong { font-size: 1.05rem; }
.cmp-props .cmp-toggle { margin-bottom: 8px; }
.cmp-table { width: 100%; border-collapse: collapse; font-size: 0.9rem; }
.cmp-table thead th { text-align: left; font-size: 0.8rem; color: var(--p-text-muted-color); font-weight: 600; padding: 4px 6px; border-bottom: 1px solid var(--p-content-border-color); }
.cmp-table tbody th { text-align: left; font-weight: 500; color: var(--p-text-muted-color); padding: 5px 6px; vertical-align: top; }
.cmp-table td { padding: 5px 6px; vertical-align: top; white-space: nowrap; border-left: 1px solid color-mix(in srgb, var(--p-content-border-color) 60%, transparent); }
.cmp-table tr { border-bottom: 1px solid color-mix(in srgb, var(--p-content-border-color) 50%, transparent); }
.cmp-table tr.differs { background: color-mix(in srgb, var(--p-amber-400) 12%, transparent); }
.cmp-table tr.differs th { color: var(--p-text-color); }
.cmp-table tr.section th { padding-top: 12px; font-size: 0.75rem; text-transform: uppercase; letter-spacing: 0.05em; color: var(--p-text-muted-color); font-weight: 700; }
.ne { display: inline-block; width: 12px; color: var(--p-amber-600); font-weight: 700; }
.tag { display: inline-block; margin-left: 4px; padding: 0 6px; border-radius: 8px; font-size: 0.75rem; font-weight: 600; }
.tag.better { color: var(--p-green-700); background: color-mix(in srgb, var(--p-green-500) 18%, transparent); }
.tag.worse { color: var(--p-red-600); background: color-mix(in srgb, var(--p-red-500) 15%, transparent); }
:global(.app-dark) .tag.better { color: var(--p-green-300); background: color-mix(in srgb, var(--p-green-500) 28%, transparent); }
:global(.app-dark) .tag.worse { color: var(--p-red-300); background: color-mix(in srgb, var(--p-red-500) 28%, transparent); }
:global(.app-dark) .ne { color: var(--p-amber-400); }
</style>
