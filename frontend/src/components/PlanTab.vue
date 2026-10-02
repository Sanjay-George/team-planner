<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { api, sleep, type RunDetail } from '../api'
import { useScenario } from '../store'
import GanttChart from './GanttChart.vue'
import LoadChart from './LoadChart.vue'

const store = useScenario()
const run = ref<RunDetail | null>(null)
const error = ref('')
let alive = true

async function poll(runId: string) {
  while (alive) {
    run.value = await api.getRun(runId)
    if (run.value.run.status !== 'SOLVING') break
    await sleep(1000)
  }
}

async function solve() {
  if (store.dirty) {
    error.value = 'Save your changes on the Inputs tab first.'
    return
  }
  error.value = ''
  const previous = run.value?.run.status === 'DONE' ? run.value.run.id : undefined
  try {
    const { runId } = await api.solve(store.doc!.id, undefined, previous)
    await poll(runId)
  } catch (e) {
    error.value = (e as Error).message
  }
}

onMounted(async () => {
  const runs = await api.listRuns(store.doc!.id)
  const latest = runs.find(r => !r.batchId && !r.overrides)
  if (latest) await poll(latest.id)
})

onBeforeUnmount(() => (alive = false))
</script>

<template>
  <section>
    <p>
      <button :disabled="run?.run.status === 'SOLVING'" @click="solve">Plan it</button>
      <button v-if="run?.run.status === 'SOLVING'" @click="api.stopRun(run.run.id)">Stop (keep best so far)</button>
      <span v-if="run"> Status: {{ run.run.status }}</span>
      <span v-if="run?.result" class="muted"> · score {{ run.result.score }}</span>
    </p>
    <p v-if="error" class="errors">{{ error }}</p>
    <p v-if="run?.run.stale" class="bad">The inputs changed after this plan was made. Plan again to update it.</p>
    <p v-if="run?.error" class="errors">{{ run.error }}</p>
    <p v-if="!run" class="muted">No plan yet. Click "Plan it".</p>

    <template v-if="run?.result">
      <p>
        <strong>Everything done by {{ run.result.endDate ?? '—' }}</strong>
        <span v-if="run.result.unfinishedTasks" class="bad"> · {{ run.result.unfinishedTasks }} tasks cannot finish (a team has no capacity, or more than 5 years of work)</span>
      </p>
      <table>
        <thead><tr><th>Project</th><th>Priority</th><th>Starts</th><th>Finishes</th><th>Deadline</th></tr></thead>
        <tbody>
          <tr v-for="p in run.result.projects" :key="p.projectId">
            <td>{{ p.name }}</td>
            <td>P{{ p.priority }}</td>
            <td>{{ p.start ?? '—' }}</td>
            <td>{{ p.finish ?? '—' }}</td>
            <td>
              <template v-if="p.deadline">
                {{ p.deadline }}
                <span v-if="p.lateDays" class="bad">({{ p.lateDays }} working days late)</span>
                <span v-else class="good">(on time)</span>
              </template>
            </td>
          </tr>
        </tbody>
      </table>
      <h3>Timeline</h3>
      <GanttChart :result="run.result" :doc="store.doc!" />
      <h3>Team load (% of team busy)</h3>
      <LoadChart :result="run.result" />
    </template>
  </section>
</template>
