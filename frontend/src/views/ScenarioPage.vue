<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import Button from 'primevue/button'
import Message from 'primevue/message'
import { useConfirm } from 'primevue/useconfirm'
import { api, ApiError, type ScenarioDoc } from '../api'
import { changeCount } from '../lib/alternative'
import { usePlan } from '../lib/plans'
import { planPath, type Section, type View } from '../lib/routes'
import type { Issue } from '../lib/validate'
import { useAlternative, useScenario, useScenarioList, type ScenarioStore } from '../store'
import InputsTab from '../components/InputsTab.vue'
import SaveStatus from '../components/shell/SaveStatus.vue'
import ScenarioTabs from '../components/shell/ScenarioTabs.vue'
import StepBar, { type PlanStatus } from '../components/shell/StepBar.vue'

// The Schedule step and the Overview pull in the chart code; load them only when opened.
const PlanSection = defineAsyncComponent(() => import('../components/PlanSection.vue'))
const ScenarioOverview = defineAsyncComponent(() => import('../components/plan/ScenarioOverview.vue'))

/**
 * One plan: Base (A alone), up to five scenarios, each shown as B against A, and from two scenarios on the Overview of
 * all of them against Base. Base and each scenario have a Setup and a Schedule step. The page owns every plan's runs, so
 * planning carries on while the user moves between them.
 */
const props = defineProps<{ id: string; view: View; section: Section }>()
const store = useScenario()
const alt = useAlternative()
const route = useRoute()
const router = useRouter()
const confirmDialog = useConfirm()
const nameInput = ref<HTMLInputElement>()
const loadError = ref('')

/** The open scenario's number; null on Base and the Overview. */
const slot = computed(() => (typeof props.view === 'number' ? props.view : null))
const compare = computed(() => slot.value !== null)
const overview = computed(() => props.view === 'overview')

/** The plan's scenarios by number, as last read from the server, which first brings each in line with the plan. */
const alts = ref<ScenarioDoc[]>([])
const altsLoaded = ref(false)
const altOf = (n: number) => alts.value.find(a => a.slot === n)
/** The scenarios with the open one as it is being edited. */
const scenarios = computed(() => alts.value.map(a => (compare.value && alt.doc?.id === a.id ? alt.doc : a)))
const tabs = computed(() => scenarios.value.map(a => ({ slot: a.slot!, name: a.name })))

const planA = usePlan(() => store.doc?.id)
/** Each scenario's runs, by number. */
const scenarioPlans: Record<number, ReturnType<typeof usePlan>> = {
  1: usePlan(() => altOf(1)?.id),
  2: usePlan(() => altOf(2)?.id),
  3: usePlan(() => altOf(3)?.id),
  4: usePlan(() => altOf(4)?.id),
  5: usePlan(() => altOf(5)?.id),
}
const planB = computed(() => (slot.value ? scenarioPlans[slot.value] : null))

watch(() => props.id, async id => {
  loadError.value = ''
  alt.clear()
  alts.value = []
  altsLoaded.value = false
  try {
    await store.load(id)
    void planA.refresh()
    await loadAlternatives()
    if (route.query.new) nextTick(() => nameInput.value?.select())
  } catch (e) {
    loadError.value = e instanceof ApiError && e.status === 404 ? 'This plan no longer exists.' : (e as Error).message
  }
}, { immediate: true })

const ready = computed(() => store.doc?.id === props.id)
const nameError = computed(() => store.issues.find(i => i.table === 'scenario' && i.col === 'name')?.message)

/** Re-reads the scenarios and their latest runs. */
async function loadAlternatives() {
  alts.value = await api.listAlternatives(props.id)
  altsLoaded.value = true
  await Promise.all(Object.values(scenarioPlans).map(p => p.refresh()))
}

// ---- Opening a scenario or the Overview: read fresh, since the server keeps scenarios in line with the plan ----

const altLoading = ref(false)
const altError = ref('')
let opening = 0

async function openScenario(n: number) {
  const mine = ++opening
  altLoading.value = true
  altError.value = ''
  try {
    await Promise.all([store.flush(), alt.flush()])
    const docs = await api.listAlternatives(props.id)
    if (mine !== opening) return
    alts.value = docs
    const doc = altOf(n)
    if (!doc) {
      alt.clear()
      await router.replace(planPath(props.id, 'base', props.section))
      return
    }
    alt.set(doc)
    await scenarioPlans[n].refresh()
  } catch (e) {
    alt.clear()
    altError.value = (e as Error).message
  } finally {
    if (mine === opening) altLoading.value = false
  }
}

async function openOverview() {
  const mine = ++opening
  await Promise.all([store.flush(), alt.flush()])
  try {
    await loadAlternatives()
    void planA.recheck()
  } catch (e) {
    altError.value = (e as Error).message
  }
  if (mine === opening && alts.value.length < 2) await router.replace(planPath(props.id, 'base', lastSection.value))
}

watch(() => (ready.value && altsLoaded.value ? props.view : null), v => {
  if (v === null) return
  if (typeof v === 'number') void openScenario(v)
  else {
    opening++
    void alt.flush()
    if (v === 'overview') void openOverview()
  }
}, { immediate: true })

const changes = computed(() => (store.doc && alt.doc ? changeCount(store.doc, alt.doc) : 0))

/** Which side a scenario's Setup shows: B to edit, or A read-only. Holding Alt alone peeks at A. */
const side = ref<'a' | 'b'>('b')
const peek = ref(false)
const shown = computed(() => (peek.value ? 'a' : side.value))
function onPeekKey(e: KeyboardEvent) {
  if (!compare.value || props.section !== 'input' || side.value !== 'b') return
  if (e.type === 'keyup') {
    if (e.key === 'Alt') peek.value = false
  } else if (e.key === 'Alt') {
    if (!e.repeat) peek.value = true
  } else {
    peek.value = false // Alt with another key is a shortcut, such as moving a row, not a peek
  }
}
const endPeek = () => (peek.value = false)

function resetB() {
  confirmDialog.require({
    header: 'Reset B?',
    message: "B's teams, their work and its dates go back to A's.",
    acceptProps: { label: 'Reset', severity: 'danger' },
    rejectProps: { label: 'Cancel', severity: 'secondary', outlined: true },
    accept: async () => {
      const doc = alt.doc
      if (!doc) return
      try {
        await alt.flush()
        const fresh = await api.resetAlternative(props.id, doc.id)
        alts.value = alts.value.map(a => (a.id === fresh.id ? fresh : a))
        alt.set(fresh)
        await planB.value?.recheck()
      } catch (e) {
        planError.value = `Couldn't reset B: ${(e as Error).message}`
      }
    },
  })
}

/** The open scenario becomes a plan of its own, the base for the next round; this plan and its scenarios stay. */
const copying = ref(false)
async function saveAsPlan() {
  planError.value = ''
  const doc = alt.doc
  if (!doc) return
  if (!(await store.flush()) || !(await alt.flush())) {
    planError.value = 'Fix the problems first.'
    return
  }
  copying.value = true
  try {
    const id = await useScenarioList().copyAlternative(props.id, doc.id)
    const planned = (await api.listRuns(id)).some(r => r.status === 'DONE')
    await router.push({ path: planPath(id, 'base', planned ? 'plan' : 'input'), query: { new: '1' } })
  } catch (e) {
    planError.value = `Couldn't save ${doc.name} as a new plan: ${(e as Error).message}`
  } finally {
    copying.value = false
  }
}

// ---- Tabs: switching, adding, duplicating, renaming and deleting scenarios ----

/** The step to show when coming back from the Overview, which has none. */
const lastSection = ref<Section>(props.section)
watch(() => [props.view, props.section] as const, ([v, s]) => { if (v !== 'overview') lastSection.value = s })

const selectView = (v: View) => router.push(planPath(props.id, v, lastSection.value))
const go = (section: Section) => router.push(planPath(props.id, props.view, section))

const tabBusy = ref(false)
/** A new scenario: a copy of the plan, or a duplicate of scenario {@code from} with its plan when that is up to date. */
async function addScenario(from?: number) {
  if (tabBusy.value) return
  tabBusy.value = true
  planError.value = ''
  try {
    await Promise.all([store.flush(), alt.flush()])
    const doc = await api.createAlternative(props.id, from ? altOf(from)?.id : undefined)
    alts.value = [...alts.value, doc].sort((x, y) => x.slot! - y.slot!)
    const p = scenarioPlans[doc.slot!]
    await p.refresh()
    await router.push(planPath(props.id, doc.slot!, p.run.value ? 'plan' : 'input'))
  } catch (e) {
    planError.value = `Couldn't add a scenario: ${(e as Error).message}`
  } finally {
    tabBusy.value = false
  }
}

async function renameScenario(n: number, name: string) {
  if (alt.doc?.slot === n) {
    alt.doc.name = name
    return
  }
  const doc = altOf(n)
  if (!doc) return
  try {
    const saved = await api.saveScenario({ ...doc, name })
    alts.value = alts.value.map(a => (a.id === saved.id ? saved : a))
  } catch (e) {
    planError.value = `Couldn't rename ${doc.name}: ${(e as Error).message}`
  }
}

function removeScenario(n: number) {
  const doc = scenarios.value.find(a => a.slot === n)
  if (!doc) return
  confirmDialog.require({
    header: 'Delete scenario',
    message: `Delete "${doc.name}"? This can't be undone.`,
    icon: 'pi pi-exclamation-triangle',
    rejectProps: { label: 'Cancel', severity: 'secondary', outlined: true },
    acceptProps: { label: 'Delete', severity: 'danger' },
    accept: async () => {
      scenarioPlans[n].stop()
      if (alt.doc?.id === doc.id) alt.clear()
      try {
        await api.deleteScenario(doc.id)
      } catch (e) {
        planError.value = `Couldn't delete ${doc.name}: ${(e as Error).message}`
        return
      }
      alts.value = alts.value.filter(a => a.id !== doc.id)
      void scenarioPlans[n].refresh()
      if (props.view === n || (overview.value && alts.value.length < 2)) await router.replace(planPath(props.id, 'base', lastSection.value))
    },
  })
}

/** What the save status and undo act on: the open scenario in its tab, the plan anywhere else. */
const active = computed<ScenarioStore>(() => (compare.value && alt.doc ? alt : store))

// ---- Planning ----

/** From the click until the server reports the run solving, so the button can't be pressed twice. */
const starting = ref(false)
const solving = computed(() => starting.value || planA.solving.value || !!planB.value?.solving.value)
watch(() => planA.solving.value || !!planB.value?.solving.value, on => { if (on) starting.value = false })
const elapsed = computed(() => Math.max(0, ...[planA, planB.value].filter(p => p?.solving.value).map(p => p!.elapsed.value)))
const planError = ref('')
const error = computed(() => planError.value || planA.error.value || planB.value?.error.value || '')

type Plan = ReturnType<typeof usePlan>
const upToDate = (p: Plan) => p.run.value?.run.status === 'DONE' && !p.run.value.run.stale

/**
 * Plans A (and B in a scenario), skipping a side that is already up to date unless both are. Moves to the Schedule step
 * straight away, so the plan can be watched while it improves.
 */
async function plan() {
  if (solving.value) return
  planError.value = ''
  starting.value = true
  const okA = await store.flush()
  const okB = !compare.value || (await alt.flush())
  if (!okA || !okB) {
    starting.value = false
    const s = okA ? alt : store
    const where = compare.value ? (okA ? ' in B' : ' in Base') : ''
    planError.value = s.issues.length ? `Fix the problems${where} first.` : `Couldn't save your changes: ${s.message}`
    if (compare.value && okA) void go('input')
    return
  }
  const b = planB.value
  const sides = b ? [planA, b] : [planA]
  await Promise.all(sides.map(p => p.recheck()))
  const todo = sides.every(upToDate) ? sides : sides.filter(p => !upToDate(p))
  const warm = planA.doneRunId.value
  if (props.section === 'input') void go('plan')
  try {
    await Promise.all(todo.map(p => p.solve(p === b ? warm ?? b.doneRunId.value : warm)))
  } finally {
    starting.value = false
  }
}

function stop() {
  planA.stop()
  planB.value?.stop()
}

// The server marks a plan out of date once its inputs are saved after it started.
watch(() => [store.doc?.id, store.doc?.version] as const, ([id, v], [oldId, oldV]) => {
  if (id && id === oldId && v !== oldV) {
    void planA.recheck()
    Object.values(scenarioPlans).forEach(p => void p.recheck())
  }
})
watch(() => [alt.doc?.id, alt.doc?.version] as const, ([id, v], [oldId, oldV]) => {
  const n = alt.doc?.slot
  if (id && id === oldId && v !== oldV && n) void scenarioPlans[n].recheck()
})

function runStatus(p: Plan, dirty: boolean): PlanStatus {
  const r = p.run.value
  if (!r) return 'none'
  if (r.run.status === 'SOLVING') return 'solving'
  if (r.run.status === 'FAILED' || r.error) return 'failed'
  return r.run.stale || dirty ? 'stale' : 'ok'
}

const STALE = 'Setup changed after this schedule was made'
const status = computed<{ status: PlanStatus; text: string }>(() => {
  const a = runStatus(planA, store.dirty)
  const pb = planB.value
  if (!pb) {
    return {
      status: a,
      text: { none: '', ok: 'Up to date', stale: STALE, solving: 'Planning…', failed: `Planning failed: ${planA.run.value?.error ?? ''}` }[a],
    }
  }
  const b = runStatus(pb, alt.dirty)
  const both = [a, b]
  if (both.includes('solving')) return { status: 'solving', text: 'Planning…' }
  if (both.includes('failed')) {
    const err = (a === 'failed' ? planA : pb).run.value?.error ?? ''
    return { status: 'failed', text: `${a === 'failed' ? 'A' : 'B'}: planning failed. ${err}` }
  }
  if (a === 'none' && b === 'none') return { status: 'none', text: '' }
  if (a === 'ok' && b === 'ok') return { status: 'ok', text: 'A and B are up to date' }
  const why = (side: string, st: PlanStatus) => (st === 'none' ? `${side}: not planned yet` : st === 'stale' ? `${side}: ${STALE.toLowerCase()}` : '')
  return { status: 'stale', text: [why('A', a), why('B', b)].filter(Boolean).join(' · ') }
})

/** Base and every scenario with their latest runs, for the Overview. */
const overviewPlans = computed(() => (store.doc ? {
  base: { slot: 0, doc: store.doc, run: planA.run.value, status: runStatus(planA, store.dirty) },
  scenarios: scenarios.value.map(d => ({ slot: d.slot!, doc: d, run: scenarioPlans[d.slot!].run.value, status: runStatus(scenarioPlans[d.slot!], false) })),
} : null))
const openFromOverview = (n: number) => router.push(planPath(props.id, n || 'base', 'plan'))

// ---- Input problems ----

const inputs = ref<InstanceType<typeof InputsTab>>()

async function showIssue(i: Issue) {
  if (i.table === 'scenario' && i.col === 'name') { nameInput.value?.focus(); return }
  side.value = 'b'
  if (props.section !== 'input') await go('input')
  await nextTick()
  inputs.value?.showIssue(i)
}

// ---- Keys, leaving ----

function isEditable(el: EventTarget | null) {
  return el instanceof HTMLElement && (el.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(el.tagName))
}

function onKey(e: KeyboardEvent) {
  if (!(e.metaKey || e.ctrlKey) || isEditable(e.target) || !ready.value) return
  const k = e.key.toLowerCase()
  if (k === 'z' && !e.shiftKey) { e.preventDefault(); active.value.undo() }
  else if ((k === 'z' && e.shiftKey) || k === 'y') { e.preventDefault(); active.value.redo() }
}

function onBeforeUnload(e: BeforeUnloadEvent) {
  if (store.dirty || alt.dirty) {
    void store.flush()
    void alt.flush()
    e.preventDefault()
  }
}

window.addEventListener('keydown', onKey)
window.addEventListener('keydown', onPeekKey)
window.addEventListener('keyup', onPeekKey)
window.addEventListener('blur', endPeek)
window.addEventListener('beforeunload', onBeforeUnload)
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey)
  window.removeEventListener('keydown', onPeekKey)
  window.removeEventListener('keyup', onPeekKey)
  window.removeEventListener('blur', endPeek)
  window.removeEventListener('beforeunload', onBeforeUnload)
})

async function canLeave() {
  const [a, b] = await Promise.all([store.flush(), alt.flush()])
  if (a && b) return true
  return window.confirm('Some changes could not be saved. Leave anyway and lose them?')
}

onBeforeRouteLeave(canLeave)
onBeforeRouteUpdate((to, from) => (to.params.id !== from.params.id ? canLeave() : true))
</script>

<template>
  <div v-if="loadError" class="page-message">
    <p>{{ loadError }}</p>
    <router-link to="/">Back to the start page</router-link>
  </div>
  <div v-else-if="ready && store.doc" class="scenario" :class="slot ? `slot-${slot}` : undefined">
    <header class="title-row">
      <input ref="nameInput" v-model="store.doc.name" class="title" :class="{ invalid: nameError }"
             :style="{ width: `${Math.min(40, Math.max(12, store.doc.name.length + 2))}ch` }"
             :title="nameError" aria-label="Plan name" placeholder="Plan name" />
      <ScenarioTabs :view="view" :scenarios="tabs" :busy="tabBusy" @select="selectView" @add="addScenario()"
                    @rename="renameScenario" @duplicate="addScenario" @remove="removeScenario" />
      <span class="spacer" />
      <Button v-if="compare" v-tooltip.bottom="`Start a new plan from ${alt.doc?.name ?? 'this scenario'}. This plan and its scenarios stay as they are.`"
              label="Save as new plan" icon="pi pi-clone" severity="secondary" outlined size="small" :loading="copying"
              :disabled="!alt.doc || altLoading || solving || !changes" @click="saveAsPlan" />
      <SaveStatus :store="active" />
      <Button v-tooltip.bottom="'Undo (Ctrl/⌘+Z)'" icon="pi pi-undo" text severity="secondary" aria-label="Undo"
              :disabled="!active.canUndo" @click="active.undo()" />
      <Button v-tooltip.bottom="'Redo (Ctrl/⌘+Shift+Z)'" icon="pi pi-refresh" text severity="secondary" aria-label="Redo"
              :disabled="!active.canRedo" @click="active.redo()" />
    </header>

    <StepBar v-if="!overview" :section="section" :compare="compare" :solving="solving" :elapsed="elapsed"
             :status="status.status" :status-text="status.text" :loading="planA.loading.value || !!planB?.loading.value"
             :issues="active.issues" :server-errors="active.serverErrors"
             @select="go" @plan="plan" @stop="stop" @issue="showIssue" />

    <Message v-if="error" severity="error" class="page-error">{{ error }}</Message>

    <template v-if="overview">
      <Message v-if="altError" severity="error">{{ altError }}</Message>
      <ScenarioOverview v-if="overviewPlans && alts.length >= 2" v-bind="overviewPlans" class="overview" @open="openFromOverview" />
    </template>

    <template v-else-if="!compare">
      <InputsTab v-if="section === 'input'" ref="inputs" />
      <PlanSection v-else :key="`plan-${id}`" :doc="store.doc" :run="planA.run.value" :loading="planA.loading.value" :solving="solving" />
    </template>

    <template v-else>
      <Message v-if="altError" severity="error">{{ altError }}</Message>
      <p v-else-if="altLoading || !alt.doc" class="muted">Loading…</p>
      <template v-else-if="section === 'input'">
        <div class="ab-bar">
          <div class="ab-seg" role="group" aria-label="Side">
            <button v-tooltip.bottom="'Read-only. Hold Alt to peek while editing B.'" type="button" class="a"
                    :class="{ on: shown === 'a' }" :aria-pressed="shown === 'a'" @click="side = 'a'">
              <span class="ab ab-a">A</span> Base <i class="pi pi-lock" />
            </button>
            <button type="button" class="b" :class="{ on: shown === 'b' }" :aria-pressed="shown === 'b'" @click="side = 'b'">
              <span class="ab ab-b">B</span> <span class="b-name">{{ alt.doc.name }}</span>
              <span v-if="changes" v-tooltip.bottom="`${changes} ${changes === 1 ? 'change' : 'changes'} from A`" class="count">{{ changes }}</span>
            </button>
          </div>
          <span class="spacer" />
          <Button label="Reset B" icon="pi pi-replay" severity="secondary" outlined size="small" :disabled="!changes" @click="resetB" />
        </div>
        <div class="spine" :class="shown">
          <InputsTab v-show="shown === 'b'" ref="inputs" :key="alt.doc.id" mode="b" />
          <InputsTab v-show="shown === 'a'" :key="`a-${id}`" mode="a-view" />
        </div>
      </template>
      <PlanSection v-else :key="`compare-${id}-${slot}`" :doc="store.doc" :run="planA.run.value" :doc-b="alt.doc"
                   :run-b="planB?.run.value ?? null" compare :loading="planA.loading.value || !!planB?.loading.value" :solving="solving" />
    </template>
  </div>
  <p v-else class="page-message muted">Loading…</p>
</template>

<style scoped>
.title-row { display: flex; align-items: center; gap: 12px; min-height: 44px; }
/* With five scenarios the row is full: the plan name gives way first, then the scenario names; never the buttons. */
.title-row > :not(.title, .tabs, .spacer) { flex: none; }
.title {
  font: inherit;
  font-size: 1.25rem;
  font-weight: 650;
  letter-spacing: -0.01em;
  color: var(--p-text-color);
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius);
  padding: 2px 6px;
  margin-left: -7px;
  max-width: 40vw;
  min-width: 10ch;
  flex: 0 100 auto;
  text-overflow: ellipsis;
}
.title:hover { border-color: var(--p-content-border-color); }
.title:focus { outline: none; border-color: var(--p-primary-color); background: var(--p-content-background); }
.title.invalid { border-color: var(--bad); }
.spacer { flex: 1; }
.page-error { margin-bottom: 12px; }
.muted { color: var(--p-text-muted-color); }
.ab-bar { display: flex; flex-wrap: wrap; align-items: center; gap: 12px; margin-bottom: 14px; }
.ab-seg {
  display: inline-flex;
  overflow: hidden;
  background: var(--p-content-background);
  border: 1px solid var(--p-content-border-color);
  border-radius: var(--radius);
}
.ab-seg button {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 6px 14px;
  font: inherit;
  font-weight: 500;
  color: var(--p-text-muted-color);
  background: transparent;
  border: 0;
  cursor: pointer;
}
.ab-seg button + button { border-left: 1px solid var(--p-content-border-color); }
.ab-seg button:hover { color: var(--p-text-color); }
.ab-seg button:focus-visible { outline: var(--focus); outline-offset: -3px; }
.ab-seg button.on { color: var(--p-text-color); }
.ab-seg button.a.on { background: var(--side-a-soft); }
.ab-seg button.b.on { background: var(--side-b-soft); }
.ab-seg .pi-lock { font-size: 0.75rem; }
.b-name { max-width: 24ch; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.overview { margin-top: 14px; }
.count {
  display: inline-grid;
  place-items: center;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  font-size: 0.72rem;
  font-weight: 700;
  color: var(--side-b-ink);
  background: var(--side-b-soft);
  border: 1px solid var(--side-b);
  border-radius: var(--radius);
}
/* A coloured spine shows which side the inputs are: the A colour or the B colour. */
.spine { margin-left: -17px; padding-left: 14px; border-left: 3px solid transparent; }
.spine.a { border-left-color: var(--side-a); }
.spine.b { border-left-color: var(--side-b); }
.page-message { padding: 40px 0; }
</style>
