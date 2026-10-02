<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, provide, ref, watch } from 'vue'
import Button from 'primevue/button'
import DatePicker from 'primevue/datepicker'
import InputNumber from 'primevue/inputnumber'
import Menu from 'primevue/menu'
import Message from 'primevue/message'
import SelectButton from 'primevue/selectbutton'
import { useConfirm } from 'primevue/useconfirm'
import { api } from '../api'
import { PARALLEL_HELP } from '../lib/crew'
import { inputChanges } from '../lib/diff'
import { usePlan } from '../lib/plans'
import { scenarioStoreKey, useScenario, useWhatIf } from '../store'
import InputsTab from './InputsTab.vue'
import SaveStatus from './shell/SaveStatus.vue'
import PlanCompare from './whatif/PlanCompare.vue'

/**
 * The what-if: a separate copy of the scenario's inputs, changed freely, planned on its own and compared with the
 * original's plan. Edits to the original don't reach it; differences are always shown, and "Start over" re-copies.
 */
const original = useScenario()
const whatIf = useWhatIf()
const confirm = useConfirm()
provide(scenarioStoreKey, whatIf)

const loaded = ref(false)
const busy = ref(false)
const error = ref('')
const planA = usePlan(() => original.doc?.id)
const planB = usePlan(() => whatIf.doc?.id)

type Mode = 'inputs' | 'compare'
const mode = ref<Mode>('compare')
const modeOptions = [
  { value: 'inputs', label: 'What-if inputs', icon: 'pi pi-pencil' },
  { value: 'compare', label: 'Compare plans', icon: 'pi pi-clone' },
]

async function load() {
  loaded.value = false
  await whatIf.flush()
  const doc = await api.getWhatIf(original.doc!.id)
  if (doc) whatIf.set(doc)
  else whatIf.clear()
  await Promise.all([planA.refresh(), planB.refresh()])
  if (doc && !planB.run.value) mode.value = 'inputs'
  loaded.value = true
}

async function create() {
  if (!(await original.flush())) {
    error.value = 'Save the original first: fix the problems on the Inputs tab.'
    return
  }
  busy.value = true
  error.value = ''
  try {
    whatIf.set(await api.createWhatIf(original.doc!.id))
    await planB.refresh()
    mode.value = 'inputs'
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    busy.value = false
  }
}

function startOver() {
  confirm.require({
    header: 'Start over from the original?',
    message: 'The what-if becomes a fresh copy of the original inputs. Your what-if changes and its plan are lost.',
    acceptProps: { label: 'Start over', severity: 'danger' },
    rejectProps: { label: 'Cancel', severity: 'secondary', outlined: true },
    accept: () => void create(),
  })
}

function remove() {
  confirm.require({
    header: 'Delete the what-if?',
    message: 'Its inputs and plan are deleted. The original is not touched.',
    acceptProps: { label: 'Delete', severity: 'danger' },
    rejectProps: { label: 'Cancel', severity: 'secondary', outlined: true },
    accept: async () => {
      const id = whatIf.doc?.id
      whatIf.clear()
      if (id) await api.deleteScenario(id)
      await planB.refresh()
    },
  })
}

/** Plans both from the original's latest plan, so the what-if starts where the original left off. */
async function planBoth() {
  error.value = ''
  const savedA = await original.flush(), savedB = await whatIf.flush()
  if (!savedA || !savedB) {
    error.value = !savedA
      ? 'The original has unsaved problems: fix them on the Inputs tab first.'
      : 'The what-if has unsaved problems: fix them under "What-if inputs" first.'
    if (!savedB) mode.value = 'inputs'
    return
  }
  const warm = planA.doneRunId.value
  await Promise.all([planA.solve(warm), planB.solve(warm ?? planB.doneRunId.value)])
  mode.value = 'compare'
}

const solving = computed(() => planA.solving.value || planB.solving.value)
const changes = computed(() => (original.doc && whatIf.doc ? inputChanges(original.doc, whatIf.doc) : []))
const planError = computed(() => planA.error.value || planB.error.value
  || (planA.run.value?.error ? `Original: ${planA.run.value.error}` : '')
  || (planB.run.value?.error ? `What-if: ${planB.run.value.error}` : ''))

const menu = ref<InstanceType<typeof Menu>>()
const menuItems = [
  { label: 'Start over from the original', icon: 'pi pi-replay', command: startOver },
  { label: 'Delete the what-if', icon: 'pi pi-trash', class: 'danger', command: remove },
]

const startDate = computed<Date | null>({
  get: () => {
    const s = whatIf.doc?.startDate
    if (!s) return null
    const [y, m, d] = s.split('-').map(Number)
    return new Date(y, m - 1, d)
  },
  set: (d: Date | null) => {
    if (!whatIf.doc) return
    whatIf.doc.startDate = d
      ? `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
      : ''
  },
})

function isEditable(el: EventTarget | null) {
  return el instanceof HTMLElement && (el.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(el.tagName))
}

/** Undo and redo act on the what-if here (the page's own shortcut is off on this tab). */
function onKey(e: KeyboardEvent) {
  if (!(e.metaKey || e.ctrlKey) || isEditable(e.target) || mode.value !== 'inputs' || !whatIf.doc) return
  const k = e.key.toLowerCase()
  if (k === 'z' && !e.shiftKey) { e.preventDefault(); whatIf.undo() }
  else if ((k === 'z' && e.shiftKey) || k === 'y') { e.preventDefault(); whatIf.redo() }
}

onMounted(() => {
  window.addEventListener('keydown', onKey)
  void load()
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey)
  void whatIf.flush()
})
watch(mode, m => { if (m === 'compare') { void planA.refresh(); void planB.refresh() } })
</script>

<template>
  <section class="wi">
    <p v-if="!loaded" class="muted">Loading…</p>

    <div v-else-if="!whatIf.doc" class="wi-empty">
      <i class="pi pi-clone" />
      <h3>Try a change without touching your plan</h3>
      <p>
        A what-if starts as a copy of this scenario's inputs. Change anything in it: add or remove people, whole teams,
        projects or tasks, move deadlines. Then plan both and compare them side by side.
      </p>
      <Button label="Create a what-if" icon="pi pi-plus" :loading="busy" @click="create" />
      <Message v-if="error" severity="error">{{ error }}</Message>
    </div>

    <template v-else>
      <div class="wi-bar">
        <SelectButton v-model="mode" :options="modeOptions" option-value="value" option-label="label" :allow-empty="false">
          <template #option="{ option }"><i :class="option.icon" /> {{ option.label }}</template>
        </SelectButton>
        <span class="wi-count" :class="{ none: !changes.length }">
          {{ changes.length ? `${changes.length} ${changes.length === 1 ? 'change' : 'changes'} from the original` : 'Same as the original' }}
        </span>
        <span class="spacer" />
        <template v-if="mode === 'inputs'">
          <SaveStatus :store="whatIf" />
          <Button v-tooltip.bottom="'Undo (Ctrl/⌘+Z)'" icon="pi pi-undo" text rounded aria-label="Undo"
                  :disabled="!whatIf.canUndo" @click="whatIf.undo()" />
          <Button v-tooltip.bottom="'Redo (Ctrl/⌘+Shift+Z)'" icon="pi pi-refresh" text rounded aria-label="Redo"
                  :disabled="!whatIf.canRedo" @click="whatIf.redo()" />
        </template>
        <Button :label="solving ? 'Planning both…' : 'Plan both'" icon="pi pi-play" :loading="solving" :disabled="solving"
                @click="planBoth" />
        <Button v-if="solving" label="Stop" icon="pi pi-stop" severity="secondary" outlined
                @click="planA.stop(); planB.stop()" />
        <Button icon="pi pi-ellipsis-v" text rounded aria-label="More what-if actions" @click="menu?.toggle($event)" />
        <Menu ref="menu" :model="menuItems" popup />
      </div>

      <Message v-if="error" severity="error">{{ error }}</Message>
      <Message v-if="planError" severity="error">Planning failed: {{ planError }}</Message>

      <template v-if="mode === 'inputs'">
        <p class="wi-note">
          You are editing the <strong>what-if</strong>. Highlighted cells differ from the original; hover one to see the
          original value. Changes to the original (Inputs tab) don't reach the what-if.
        </p>
        <label class="wi-start">
          Plan starts
          <DatePicker v-model="startDate" date-format="d M yy" show-icon icon-display="input" size="small" :manual-input="false"
                      class="wi-start-picker" />
        </label>
        <label v-tooltip.bottom="PARALLEL_HELP" class="wi-start">
          Parallel by default
          <InputNumber v-model="whatIf.doc.parallelPct" :min="0" :max="100" suffix="%" :allow-empty="false" size="small"
                       input-class="parallel-input" aria-label="Default parallel share" />
        </label>
        <InputsTab :key="whatIf.doc.id" :baseline="original.doc" />
      </template>

      <PlanCompare v-else :original="original.doc!" :what-if="whatIf.doc" :a="planA.run.value" :b="planB.run.value"
                   :changes="changes" />
    </template>
  </section>
</template>

<style scoped>
.wi { display: flex; flex-direction: column; gap: 14px; }
.muted { color: var(--p-text-muted-color); }
.spacer { flex: 1; }
.wi-empty {
  max-width: 640px;
  margin: 24px auto;
  padding: 36px;
  text-align: center;
  border: 1px dashed var(--p-content-border-color);
  border-radius: 14px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
}
.wi-empty .pi-clone { font-size: 2rem; color: var(--p-primary-color); }
.wi-empty h3 { margin: 0; font-size: 1.25rem; }
.wi-empty p { margin: 0; color: var(--p-text-muted-color); line-height: 1.5; }
.wi-bar { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.wi-bar :deep(.p-togglebutton-content) { gap: 6px; }
.wi-count {
  padding: 3px 10px;
  border-radius: 12px;
  font-size: 0.9rem;
  font-weight: 600;
  background: color-mix(in srgb, var(--p-amber-400) 25%, transparent);
  color: var(--p-text-color);
}
.wi-count.none { background: var(--p-content-hover-background); color: var(--p-text-muted-color); font-weight: 500; }
.wi-note {
  margin: 0;
  padding: 10px 14px;
  border-radius: 10px;
  border-left: 4px solid var(--p-amber-500);
  background: color-mix(in srgb, var(--p-amber-400) 10%, var(--p-content-background));
}
.wi-start { display: inline-flex; align-items: center; gap: 8px; color: var(--p-text-muted-color); }
.wi-start-picker { width: 11rem; }
.wi-start :deep(.parallel-input) { width: 4.5rem; }
</style>
