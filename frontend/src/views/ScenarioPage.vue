<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import Button from 'primevue/button'
import Message from 'primevue/message'
import SelectButton from 'primevue/selectbutton'
import { useConfirm } from 'primevue/useconfirm'
import { api, ApiError } from '../api'
import { changeCount } from '../lib/alternative'
import { usePlan } from '../lib/plans'
import { planPath, type Mode, type Section } from '../lib/routes'
import type { Issue } from '../lib/validate'
import { useAlternative, useScenario, useScenarioList, type ScenarioStore } from '../store'
import InputsTab from '../components/InputsTab.vue'
import SaveStatus from '../components/shell/SaveStatus.vue'
import StepBar, { type PlanStatus } from '../components/shell/StepBar.vue'

// The Plan step pulls in the chart libraries; load it only when opened.
const PlanSection = defineAsyncComponent(() => import('../components/PlanSection.vue'))

/**
 * One plan in two modes, Base (A alone) and Compare (A and its alternative B), each with an Input and a Plan step.
 * The page owns both plans' runs, so planning carries on while the user moves between the four screens.
 */
const props = defineProps<{ id: string; mode: Mode; section: Section }>()
const store = useScenario()
const alt = useAlternative()
const route = useRoute()
const router = useRouter()
const confirmDialog = useConfirm()
const nameInput = ref<HTMLInputElement>()
const loadError = ref('')

const compare = computed(() => props.mode === 'compare')
const planA = usePlan(() => store.doc?.id)
const planB = usePlan(() => alt.doc?.id)

watch(() => props.id, async id => {
  loadError.value = ''
  alt.clear()
  void planB.refresh()
  try {
    await store.load(id)
    void planA.refresh()
    if (route.query.new) nextTick(() => nameInput.value?.select())
  } catch (e) {
    loadError.value = e instanceof ApiError && e.status === 404 ? 'This plan no longer exists.' : (e as Error).message
  }
}, { immediate: true })

const ready = computed(() => store.doc?.id === props.id)
const nameError = computed(() => store.issues.find(i => i.table === 'scenario' && i.col === 'name')?.message)

// ---- Compare: B is loaded fresh on every entry, since the server keeps its projects and tasks in line with A ----

const altLoading = ref(false)
const altError = ref('')

async function loadAlternative() {
  altLoading.value = true
  altError.value = ''
  try {
    await Promise.all([store.flush(), alt.flush()])
    alt.set((await api.getAlternative(props.id)) ?? (await api.createAlternative(props.id)))
    await planB.refresh()
  } catch (e) {
    alt.clear()
    altError.value = (e as Error).message
  } finally {
    altLoading.value = false
  }
}

watch(() => ready.value && compare.value, on => {
  if (on) void loadAlternative()
  else void alt.flush()
}, { immediate: true })

const changes = computed(() => (store.doc && alt.doc ? changeCount(store.doc, alt.doc) : 0))

/** Which side Compare · Input shows: B to edit, or A read-only. Holding Alt alone peeks at A. */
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
    message: "B's teams and their work go back to A's.",
    acceptProps: { label: 'Reset', severity: 'danger' },
    rejectProps: { label: 'Cancel', severity: 'secondary', outlined: true },
    accept: async () => {
      alt.set(await api.createAlternative(props.id))
      await planB.refresh()
    },
  })
}

/** B becomes a plan of its own, the base for the next round; this plan and its B stay as they are. */
const copying = ref(false)
async function saveBAsPlan() {
  planError.value = ''
  if (!(await store.flush()) || !(await alt.flush())) {
    planError.value = 'Fix the problems first.'
    return
  }
  copying.value = true
  try {
    const id = await useScenarioList().copyAlternative(props.id)
    const planned = (await api.listRuns(id)).some(r => r.status === 'DONE')
    await router.push({ path: planPath(id, 'base', planned ? 'plan' : 'input'), query: { new: '1' } })
  } catch (e) {
    planError.value = `Couldn't save B as a new plan: ${(e as Error).message}`
  } finally {
    copying.value = false
  }
}

// ---- Mode and step ----

const modeOptions = [{ value: 'base', label: 'Base' }, { value: 'compare', label: 'Compare' }]
const mode = computed<Mode>({
  get: () => props.mode,
  set: m => void router.push(planPath(props.id, m, props.section)),
})
const go = (section: Section) => router.push(planPath(props.id, props.mode, section))

/** What the save status and undo act on: B in Compare, A in Base. */
const active = computed<ScenarioStore>(() => (compare.value && alt.doc ? alt : store))

// ---- Planning ----

/** From the click until the server reports the run solving, so the button can't be pressed twice. */
const starting = ref(false)
const solving = computed(() => starting.value || planA.solving.value || planB.solving.value)
watch(() => planA.solving.value || planB.solving.value, on => { if (on) starting.value = false })
const elapsed = computed(() => Math.max(0, ...[planA, planB].filter(p => p.solving.value).map(p => p.elapsed.value)))
const planError = ref('')
const error = computed(() => planError.value || planA.error.value || planB.error.value)

const upToDate = (p: typeof planA) => p.run.value?.run.status === 'DONE' && !p.run.value.run.stale

/**
 * Plans A (and B in Compare), skipping a side that is already up to date unless both are. Moves to the Plan step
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
  const sides = compare.value ? [planA, planB] : [planA]
  await Promise.all(sides.map(p => p.recheck()))
  const todo = sides.every(upToDate) ? sides : sides.filter(p => !upToDate(p))
  const warm = planA.doneRunId.value
  if (props.section === 'input') void go('plan')
  try {
    await Promise.all(todo.map(p => p.solve(p === planB ? warm ?? planB.doneRunId.value : warm)))
  } finally {
    starting.value = false
  }
}

function stop() {
  planA.stop()
  planB.stop()
}

// The server marks a plan out of date once its inputs are saved after it started.
watch(() => [store.doc?.id, store.doc?.version] as const, ([id, v], [oldId, oldV]) => {
  if (id && id === oldId && v !== oldV) { void planA.recheck(); void planB.recheck() }
})
watch(() => [alt.doc?.id, alt.doc?.version] as const, ([id, v], [oldId, oldV]) => {
  if (id && id === oldId && v !== oldV) void planB.recheck()
})

function sideStatus(p: typeof planA, s: ScenarioStore): PlanStatus {
  const r = p.run.value
  if (!r) return 'none'
  if (r.run.status === 'SOLVING') return 'solving'
  if (r.run.status === 'FAILED' || r.error) return 'failed'
  return r.run.stale || s.dirty ? 'stale' : 'ok'
}

const STALE = 'Inputs changed after this plan was made'
const status = computed<{ status: PlanStatus; text: string }>(() => {
  const a = sideStatus(planA, store)
  if (!compare.value) {
    return {
      status: a,
      text: { none: '', ok: 'Up to date', stale: STALE, solving: 'Planning…', failed: `Planning failed: ${planA.run.value?.error ?? ''}` }[a],
    }
  }
  const b = sideStatus(planB, alt)
  const both = [a, b]
  if (both.includes('solving')) return { status: 'solving', text: 'Planning…' }
  if (both.includes('failed')) {
    const err = (a === 'failed' ? planA : planB).run.value?.error ?? ''
    return { status: 'failed', text: `${a === 'failed' ? 'A' : 'B'}: planning failed. ${err}` }
  }
  if (a === 'none' && b === 'none') return { status: 'none', text: '' }
  if (a === 'ok' && b === 'ok') return { status: 'ok', text: 'A and B are up to date' }
  const why = (side: string, st: PlanStatus) => (st === 'none' ? `${side}: not planned yet` : st === 'stale' ? `${side}: ${STALE.toLowerCase()}` : '')
  return { status: 'stale', text: [why('A', a), why('B', b)].filter(Boolean).join(' · ') }
})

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
  <div v-else-if="ready && store.doc" class="scenario">
    <header class="title-row">
      <input ref="nameInput" v-model="store.doc.name" class="title" :class="{ invalid: nameError }"
             :style="{ width: `${Math.min(40, Math.max(12, store.doc.name.length + 2))}ch` }"
             :title="nameError" aria-label="Plan name" placeholder="Plan name" />
      <SelectButton v-model="mode" :options="modeOptions" option-value="value" option-label="label" :allow-empty="false"
                    size="small" aria-label="Mode">
        <template #option="{ option }">
          {{ option.label }}
          <template v-if="option.value === 'compare'"><span class="ab ab-a">A</span><span class="ab ab-b">B</span></template>
        </template>
      </SelectButton>
      <span class="spacer" />
      <Button v-if="compare" v-tooltip.bottom="'Start a new plan from B. This plan and its B stay as they are.'"
              label="Save B as new plan" icon="pi pi-clone" severity="secondary" outlined size="small" :loading="copying"
              :disabled="!alt.doc || altLoading || solving || !changes" @click="saveBAsPlan" />
      <SaveStatus :store="active" />
      <Button v-tooltip.bottom="'Undo (Ctrl/⌘+Z)'" icon="pi pi-undo" text rounded severity="secondary" aria-label="Undo"
              :disabled="!active.canUndo" @click="active.undo()" />
      <Button v-tooltip.bottom="'Redo (Ctrl/⌘+Shift+Z)'" icon="pi pi-refresh" text rounded severity="secondary" aria-label="Redo"
              :disabled="!active.canRedo" @click="active.redo()" />
    </header>

    <StepBar :section="section" :compare="compare" :solving="solving" :elapsed="elapsed"
             :status="status.status" :status-text="status.text" :issues="active.issues" :server-errors="active.serverErrors"
             @select="go" @plan="plan" @stop="stop" @issue="showIssue" />

    <Message v-if="error" severity="error" class="page-error">{{ error }}</Message>

    <template v-if="!compare">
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
              <span class="ab ab-b">B</span> Alternative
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
      <PlanSection v-else :key="`compare-${id}`" :doc="store.doc" :run="planA.run.value" :doc-b="alt.doc"
                   :run-b="planB.run.value" compare :loading="planA.loading.value || planB.loading.value" :solving="solving" />
    </template>
  </div>
  <p v-else class="page-message muted">Loading…</p>
</template>

<style scoped>
.title-row { display: flex; align-items: center; gap: 12px; min-height: 44px; }
.title {
  font: inherit;
  font-size: 1.25rem;
  font-weight: 650;
  letter-spacing: -0.01em;
  color: var(--p-text-color);
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--p-border-radius-md);
  padding: 2px 6px;
  margin-left: -7px;
  max-width: 40vw;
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
  border-radius: var(--p-border-radius-lg);
  box-shadow: 0 1px 2px 0 rgb(0 0 0 / 0.05);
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
.ab-seg button:focus-visible { outline: 3px solid color-mix(in srgb, var(--p-primary-color) 50%, transparent); outline-offset: -3px; }
.ab-seg button.on { color: var(--p-text-color); }
.ab-seg button.a.on { background: var(--side-a-soft); }
.ab-seg button.b.on { background: var(--side-b-soft); }
.ab-seg .pi-lock { font-size: 0.75rem; }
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
  border-radius: 9px;
}
/* A coloured spine shows which side the inputs are: the A colour or the B colour. */
.spine { margin-left: -17px; padding-left: 14px; border-left: 3px solid transparent; }
.spine.a { border-left-color: var(--side-a); }
.spine.b { border-left-color: var(--side-b); }
.page-message { padding: 40px 0; }
</style>
