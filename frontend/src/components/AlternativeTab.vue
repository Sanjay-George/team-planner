<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import Button from 'primevue/button'
import Message from 'primevue/message'
import SelectButton from 'primevue/selectbutton'
import { useConfirm } from 'primevue/useconfirm'
import { api } from '../api'
import { usePlan } from '../lib/plans'
import { changeCount } from '../lib/alternative'
import { useAlternative, useScenario } from '../store'
import PlanCompare from './alternative/PlanCompare.vue'
import InputsTab from './InputsTab.vue'

/**
 * The plan's scenario: a copy whose projects and tasks always follow the plan (the server keeps them in line); only
 * its teams and their work on each task are its own. Both are planned and compared, current against scenario.
 */
const current = useScenario()
const alt = useAlternative()
const confirm = useConfirm()

const loaded = ref(false)
const error = ref('')
const details = ref(false)
const full = ref(false)
const planA = usePlan(() => current.doc?.id)
const planB = usePlan(() => alt.doc?.id)

const mode = ref<'setup' | 'compare'>('setup')
const modeOptions = [{ value: 'setup', label: 'Setup' }, { value: 'compare', label: 'Compare' }]
const changes = computed(() => (current.doc && alt.doc ? changeCount(current.doc, alt.doc) : 0))

async function load() {
  loaded.value = false
  error.value = ''
  try {
    await Promise.all([current.flush(), alt.flush()])
    const id = current.doc!.id
    alt.set((await api.getAlternative(id)) ?? (await api.createAlternative(id)))
    await Promise.all([planA.refresh(), planB.refresh()])
    if (changes.value && planB.run.value) mode.value = 'compare'
  } catch (e) {
    alt.clear()
    error.value = (e as Error).message
  } finally {
    loaded.value = true
  }
}

function reset() {
  confirm.require({
    header: 'Reset the scenario?',
    message: 'Its teams and their work go back to the current ones.',
    acceptProps: { label: 'Reset', severity: 'danger' },
    rejectProps: { label: 'Cancel', severity: 'secondary', outlined: true },
    accept: async () => {
      alt.set(await api.createAlternative(current.doc!.id))
      await planB.refresh()
      mode.value = 'setup'
    },
  })
}

/** Plans both from the current plan's latest run, so the scenario starts where it left off. */
async function planBoth() {
  error.value = ''
  const savedA = await current.flush(), savedB = await alt.flush()
  if (!savedA || !savedB) {
    error.value = savedA ? 'Fix the problems in the scenario first.' : 'Fix the problems on the Setup tab first.'
    if (savedA) mode.value = 'setup'
    return
  }
  const warm = planA.doneRunId.value
  mode.value = 'compare'
  await Promise.all([planA.solve(warm), planB.solve(warm ?? planB.doneRunId.value)])
}

const solving = computed(() => planA.solving.value || planB.solving.value)
const planError = computed(() => planA.error.value || planB.error.value
  || (planA.run.value?.error ? `Current: ${planA.run.value.error}` : '')
  || (planB.run.value?.error ? `Scenario: ${planB.run.value.error}` : ''))

function isEditable(el: EventTarget | null) {
  return el instanceof HTMLElement && (el.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(el.tagName))
}

/** F toggles full screen while comparing, Esc leaves it. */
function onKey(e: KeyboardEvent) {
  if (mode.value !== 'compare' || e.metaKey || e.ctrlKey || e.altKey || isEditable(e.target)) return
  if (e.key === 'f' || e.key === 'F') full.value = !full.value
  else if (e.key === 'Escape' && full.value) full.value = false
}

onMounted(() => {
  window.addEventListener('keydown', onKey)
  void load()
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey)
  void alt.flush()
})
watch(mode, m => {
  if (m === 'compare') { void planA.refresh(); void planB.refresh() }
  else full.value = false
})
</script>

<template>
  <section class="st" :class="{ full }">
    <p v-if="!loaded" class="muted">Loading…</p>
    <Message v-else-if="!alt.doc" severity="error">{{ error }}</Message>

    <template v-else>
      <div class="st-bar">
        <SelectButton v-model="mode" :options="modeOptions" option-value="value" option-label="label" :allow-empty="false">
          <template #option="{ option }">
            {{ option.label }}
            <span v-if="option.value === 'setup' && changes" v-tooltip.bottom="`${changes} changed`" class="st-count">{{ changes }}</span>
          </template>
        </SelectButton>
        <span class="spacer" />
        <Button v-if="mode === 'setup'" label="Reset" icon="pi pi-replay" severity="secondary" text
                :disabled="!changes" @click="reset" />
        <template v-else>
          <Button label="Details" icon="pi pi-list" severity="secondary" :outlined="!details" @click="details = !details" />
          <Button v-tooltip.bottom="full ? 'Exit full screen (F or Esc)' : 'Full screen (F)'" :icon="full ? 'pi pi-window-minimize' : 'pi pi-window-maximize'"
                  severity="secondary" text rounded :aria-label="full ? 'Exit full screen' : 'Full screen'" @click="full = !full" />
        </template>
        <Button :label="solving ? 'Planning…' : 'Plan both'" icon="pi pi-play" :loading="solving" :disabled="solving"
                @click="planBoth" />
        <Button v-if="solving" label="Stop" icon="pi pi-stop" severity="secondary" outlined
                @click="planA.stop(); planB.stop()" />
      </div>

      <Message v-if="error || planError" severity="error">{{ error || planError }}</Message>

      <InputsTab v-if="mode === 'setup'" :key="alt.doc.id" :plan="current.doc" />
      <PlanCompare v-else v-model:details="details" :current="current.doc!" :alternative="alt.doc"
                   :a="planA.run.value" :b="planB.run.value" :full="full" />
    </template>
  </section>
</template>

<style scoped>
.st { display: flex; flex-direction: column; gap: 12px; }
.st.full {
  position: fixed;
  inset: 0;
  z-index: 1000;
  padding: 12px 16px;
  overflow: auto;
  background: var(--p-surface-50);
}
:global(.app-dark) .st.full { background: var(--p-surface-950); }
.muted { color: var(--p-text-muted-color); }
.spacer { flex: 1; }
.st-bar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.st-count {
  min-width: 1.4em;
  padding: 0 6px;
  border-radius: 10px;
  font-size: 0.75rem;
  font-weight: 700;
  text-align: center;
  background: color-mix(in srgb, var(--p-amber-400) 35%, transparent);
}
</style>
