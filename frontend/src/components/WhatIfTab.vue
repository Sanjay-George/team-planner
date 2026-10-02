<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { api, sleep, workingDaysBetween, type RunDetail, type ScenarioSummary } from '../api'
import { useScenario } from '../store'

const store = useScenario()
const batch = ref<RunDetail[]>([])
const busy = ref(false)
const others = ref<ScenarioSummary[]>([])
const compareId = ref('')
const mine = ref<RunDetail | null>(null)
const theirs = ref<RunDetail | null>(null)
const compareNote = ref('')
let alive = true

async function loadBatch(batchId: string) {
  const id = store.doc!.id
  while (alive) {
    const runs = await api.listRuns(id, batchId)
    batch.value = await Promise.all(runs.map(r => api.getRun(r.id)))
    if (runs.every(r => r.status !== 'SOLVING')) break
    await sleep(1500)
  }
}

async function runMarginal() {
  if (!(await store.flush())) {
    alert('Fix the problems on the Inputs tab first.')
    return
  }
  busy.value = true
  try {
    const b = await api.marginal(store.doc!.id)
    await loadBatch(b.batchId)
  } finally {
    busy.value = false
  }
}

const control = computed(() => batch.value.find(r => !r.run.overrides)?.result ?? null)

function delta(a: string | null | undefined, b: string | null | undefined) {
  if (!a || !b) return null
  return workingDaysBetween(a, b)
}

function deltaText(d: number | null) {
  if (d === null) return '—'
  if (d === 0) return '±0'
  return d > 0 ? `+${d}` : `${d}`
}

async function latestPlan(scenarioId: string) {
  const runs = await api.listRuns(scenarioId)
  const r = runs.find(x => !x.batchId && !x.overrides && x.status === 'DONE')
  return r ? api.getRun(r.id) : null
}

async function compare() {
  compareNote.value = ''
  mine.value = await latestPlan(store.doc!.id)
  theirs.value = compareId.value ? await latestPlan(compareId.value) : null
  if (!mine.value || !theirs.value) compareNote.value = 'Both scenarios need a finished plan (Plan tab).'
}

const compareRows = computed(() => {
  if (!mine.value?.result || !theirs.value?.result) return []
  const other = new Map(theirs.value.result.projects.map(p => [p.projectKey, p]))
  return mine.value.result.projects.map(p => {
    const o = other.get(p.projectKey)
    return { name: p.name, a: p.finish, b: o?.finish ?? null, d: delta(p.finish, o?.finish) }
  })
})

onMounted(async () => {
  const id = store.doc!.id
  const runs = await api.listRuns(id)
  const latestBatch = runs.find(r => r.batchId)?.batchId
  if (latestBatch) loadBatch(latestBatch)
  await loadOthers()
})

async function loadOthers() {
  others.value = (await api.listScenarios()).filter(s => s.id !== store.doc!.id)
}

onBeforeUnmount(() => (alive = false))
</script>

<template>
  <section>
    <h3>What would one more person buy us?</h3>
    <p class="muted">Plans the current team and each team with +1 person, all from the same starting point.</p>
    <button :disabled="busy" @click="runMarginal">{{ busy ? 'Planning…' : 'Try +1 person per team' }}</button>

    <table v-if="batch.length">
      <thead>
        <tr>
          <th>Team</th><th>Status</th><th>All done by</th><th>Change</th>
          <th v-for="p in control?.projects ?? []" :key="p.projectKey">{{ p.name }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="r in batch" :key="r.run.id">
          <td>{{ r.run.label }}</td>
          <td>{{ r.run.status }}</td>
          <td>{{ r.result?.endDate ?? '—' }}</td>
          <td :class="{ good: (delta(control?.endDate, r.result?.endDate) ?? 0) < 0 }">
            {{ r.run.overrides ? deltaText(delta(control?.endDate, r.result?.endDate)) : '' }}
          </td>
          <td v-for="p in control?.projects ?? []" :key="p.projectKey">
            {{ r.result?.projects.find(x => x.projectKey === p.projectKey)?.finish ?? '—' }}
            <span v-if="r.run.overrides" class="muted">
              ({{ deltaText(delta(p.finish, r.result?.projects.find(x => x.projectKey === p.projectKey)?.finish)) }})
            </span>
          </td>
        </tr>
      </tbody>
    </table>
    <p v-if="batch.length" class="muted">Changes are in working days compared with the current team. Negative = earlier.</p>

    <h3>Compare with another scenario</h3>
    <p>
      <select v-model="compareId" @focus="loadOthers">
        <option value="">Choose a scenario…</option>
        <option v-for="s in others" :key="s.id" :value="s.id">{{ s.name }}</option>
      </select>
      <button :disabled="!compareId" @click="compare">Compare latest plans</button>
      <span v-if="compareNote" class="errors"> {{ compareNote }}</span>
    </p>
    <table v-if="compareRows.length">
      <thead><tr><th>Project</th><th>This scenario</th><th>Other scenario</th><th>Change</th></tr></thead>
      <tbody>
        <tr v-for="row in compareRows" :key="row.name">
          <td>{{ row.name }}</td><td>{{ row.a ?? '—' }}</td><td>{{ row.b ?? '—' }}</td>
          <td :class="{ good: (row.d ?? 0) < 0, bad: (row.d ?? 0) > 0 }">{{ deltaText(row.d) }}</td>
        </tr>
      </tbody>
    </table>
  </section>
</template>
