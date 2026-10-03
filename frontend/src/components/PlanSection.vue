<script setup lang="ts">
import { computed, ref } from 'vue'
import Message from 'primevue/message'
import type { RunDetail, ScenarioDoc } from '../api'
import PlanTables from './plan/PlanTables.vue'
import PlanTimeline from './plan/PlanTimeline.vue'
import SummaryCards from './plan/SummaryCards.vue'

/**
 * The Plan step: summary cards, the timeline and the tables. In Compare ({@code runB} given) every part shows A and B
 * together; the page loads and solves both runs.
 */
const props = defineProps<{
  doc: ScenarioDoc
  run: RunDetail | null
  docB?: ScenarioDoc | null
  runB?: RunDetail | null
  compare?: boolean
  loading: boolean
  /** A plan is being worked out; its best version so far shows as it improves. */
  solving?: boolean
}>()

const a = computed(() => props.run?.result ?? null)
const b = computed(() => (props.compare ? props.runB?.result ?? null : null))
const timeline = ref<InstanceType<typeof PlanTimeline>>()
const tables = ref<InstanceType<typeof PlanTables>>()
function show(which: 'projects' | 'deadlines' | 'load') {
  if (which === 'load') timeline.value?.showLoad()
  else tables.value?.show(which)
}

const bSide = computed(() => (b.value && props.docB ? { result: b.value, doc: props.docB } : null))
const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`
const unfinished = computed(() => Math.max(a.value?.unfinishedTasks ?? 0, b.value?.unfinishedTasks ?? 0))
</script>

<template>
  <section class="plan">
    <Message v-if="run?.error" severity="error">{{ compare ? 'A: ' : '' }}Planning failed: {{ run.error }}</Message>
    <Message v-if="compare && runB?.error" severity="error">B: Planning failed: {{ runB.error }}</Message>
    <Message v-if="unfinished" severity="warn">
      {{ plural(unfinished, 'task') }} can't be planned: a team has no people, or there's more than 5 years of work.
    </Message>

    <div v-if="!a && solving" class="empty">
      <i class="pi pi-spin pi-spinner" />
      <p>Planning…</p>
    </div>
    <div v-else-if="!a && !loading" class="empty">
      <i class="pi pi-calendar" />
      <p>No plan yet.</p>
    </div>

    <template v-if="a">
      <SummaryCards :a="a" :b="b" :doc="doc" @show="show" />
      <PlanTimeline ref="timeline" :result="a" :doc="doc" :compare="bSide" />
      <PlanTables ref="tables" :a="a" :b="b" :doc="doc" />
    </template>
  </section>
</template>

<style scoped>
.plan { display: flex; flex-direction: column; gap: 12px; }
.empty {
  padding: 48px;
  text-align: center;
  color: var(--p-text-muted-color);
  border: 1px dashed var(--p-content-border-color);
  border-radius: var(--p-border-radius-xl);
}
.empty .pi { font-size: 1.6rem; color: var(--accent); }
</style>
