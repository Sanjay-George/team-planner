<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute } from 'vue-router'
import Button from 'primevue/button'
import DatePicker from 'primevue/datepicker'
import InputNumber from 'primevue/inputnumber'
import { ApiError } from '../api'
import { PARALLEL_HELP } from '../lib/crew'
import { useScenario, useWhatIf } from '../store'
import InputsTab from '../components/InputsTab.vue'
import SaveStatus from '../components/shell/SaveStatus.vue'

// The plan and what-if tabs pull in the chart libraries; load them only when opened.
const PlanTab = defineAsyncComponent(() => import('../components/PlanTab.vue'))
const WhatIfTab = defineAsyncComponent(() => import('../components/WhatIfTab.vue'))

const props = defineProps<{ id: string; tab?: string }>()
const store = useScenario()
const whatIf = useWhatIf()
const route = useRoute()
const nameInput = ref<HTMLInputElement>()
const loadError = ref('')

watch(() => props.id, async id => {
  loadError.value = ''
  try {
    await store.load(id)
    if (route.query.new) nextTick(() => nameInput.value?.select())
  } catch (e) {
    loadError.value = e instanceof ApiError && e.status === 404 ? 'This scenario no longer exists.' : (e as Error).message
  }
}, { immediate: true })

const ready = computed(() => store.doc?.id === props.id)
const nameError = computed(() => store.issues.find(i => i.table === 'scenario' && i.col === 'name')?.message)

const startDate = computed<Date | null>({
  get: () => {
    const s = store.doc?.startDate
    if (!s) return null
    const [y, m, d] = s.split('-').map(Number)
    return new Date(y, m - 1, d)
  },
  set: (d: Date | null) => {
    if (!store.doc) return
    store.doc.startDate = d
      ? `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
      : ''
  },
})

const tabs = [
  { key: undefined, label: 'Inputs', icon: 'pi pi-pencil' },
  { key: 'plan', label: 'Plan', icon: 'pi pi-calendar' },
  { key: 'whatif', label: 'What if', icon: 'pi pi-clone' },
]

function isEditable(el: EventTarget | null) {
  return el instanceof HTMLElement && (el.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(el.tagName))
}

function onKey(e: KeyboardEvent) {
  // The What-if tab handles undo for the what-if itself.
  if (!(e.metaKey || e.ctrlKey) || isEditable(e.target) || !ready.value || props.tab === 'whatif') return
  const k = e.key.toLowerCase()
  if (k === 'z' && !e.shiftKey) { e.preventDefault(); store.undo() }
  else if ((k === 'z' && e.shiftKey) || k === 'y') { e.preventDefault(); store.redo() }
}

function onBeforeUnload(e: BeforeUnloadEvent) {
  if (store.dirty || whatIf.dirty) {
    void store.flush()
    void whatIf.flush()
    e.preventDefault()
  }
}

window.addEventListener('keydown', onKey)
window.addEventListener('beforeunload', onBeforeUnload)
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey)
  window.removeEventListener('beforeunload', onBeforeUnload)
})

async function canLeave() {
  const [a, b] = await Promise.all([store.flush(), whatIf.flush()])
  if (a && b) return true
  return confirm('Some changes could not be saved. Leave anyway and lose them?')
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
    <header class="scenario-head">
      <div class="title-row">
        <input ref="nameInput" v-model="store.doc.name" class="title" :class="{ invalid: nameError }"
               :style="{ width: `${Math.min(40, Math.max(12, store.doc.name.length + 2))}ch` }"
               :title="nameError" aria-label="Scenario name" placeholder="Scenario name" />
        <nav class="tabs">
          <router-link v-for="t in tabs" :key="t.label" :to="`/scenarios/${id}${t.key ? `/${t.key}` : ''}`"
                       class="tab" :class="{ active: (tab || undefined) === t.key }">
            <i :class="t.icon" /> {{ t.label }}
          </router-link>
        </nav>
        <span class="spacer" />
        <SaveStatus />
        <template v-if="tab !== 'whatif'">
          <Button v-tooltip.bottom="'Undo (Ctrl/⌘+Z)'" icon="pi pi-undo" text rounded aria-label="Undo"
                  :disabled="!store.canUndo" @click="store.undo()" />
          <Button v-tooltip.bottom="'Redo (Ctrl/⌘+Shift+Z)'" icon="pi pi-refresh" text rounded aria-label="Redo"
                  :disabled="!store.canRedo" @click="store.redo()" />
        </template>
      </div>
      <!-- Scenario-wide inputs; the what-if has its own, and the plan doesn't need them. -->
      <div v-if="!tab" class="meta-row">
        <label class="start">
          Plan starts
          <DatePicker v-model="startDate" date-format="d M yy" show-icon icon-display="input" size="small"
                      :manual-input="false" class="start-picker" />
        </label>
        <label v-tooltip.bottom="PARALLEL_HELP" class="start">
          Parallel by default
          <InputNumber v-model="store.doc.parallelPct" :min="0" :max="100" suffix="%" :allow-empty="false" size="small"
                       input-class="parallel-input" aria-label="Default parallel share" />
        </label>
        <span v-if="store.doc.parentId" class="muted">Copy of another scenario</span>
      </div>
    </header>

    <InputsTab v-if="!tab" />
    <PlanTab v-else-if="tab === 'plan'" :key="`plan-${id}`" />
    <WhatIfTab v-else-if="tab === 'whatif'" :key="`whatif-${id}`" />
  </div>
  <p v-else class="page-message muted">Loading…</p>
</template>

<style scoped>
.scenario-head { margin-bottom: 14px; }
.title-row { display: flex; align-items: center; gap: 12px; border-bottom: 1px solid var(--p-content-border-color); }
.title {
  font: inherit;
  font-size: 1.3rem;
  font-weight: 650;
  color: var(--p-text-color);
  background: transparent;
  border: 1px solid transparent;
  border-radius: 6px;
  padding: 2px 6px;
  margin-left: -7px;
  max-width: 40vw;
}
.title:hover { border-color: var(--p-content-border-color); }
.title:focus { outline: none; border-color: var(--p-primary-color); background: var(--p-content-background); }
.title.invalid { border-color: var(--p-red-500); }
.spacer { flex: 1; }
.meta-row { display: flex; align-items: center; gap: 16px; margin-top: 12px; color: var(--p-text-muted-color); }
.start { display: inline-flex; align-items: center; gap: 8px; }
.start-picker { width: 11rem; }
.start :deep(.parallel-input) { width: 4.5rem; }
.muted { color: var(--p-text-muted-color); }
.tabs { display: flex; align-self: stretch; gap: 2px; margin-left: 8px; }
.tab {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 12px 12px;
  margin-bottom: -1px;
  border-bottom: 2px solid transparent;
  color: var(--p-text-muted-color);
  text-decoration: none;
  font-weight: 500;
}
.tab:hover { color: var(--p-text-color); }
.tab.active { color: var(--p-primary-color); border-bottom-color: var(--p-primary-color); }
.page-message { padding: 40px 0; }
</style>
