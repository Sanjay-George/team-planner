<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import Button from 'primevue/button'
import Message from 'primevue/message'
import Tag from 'primevue/tag'
import { api, sleep, type RunDetail } from '../api'
import { formatDate } from '../lib/format'
import { useScenario } from '../store'
import LoadChart from './LoadChart.vue'
import PlanTimeline from './plan/PlanTimeline.vue'

const store = useScenario()
const run = ref<RunDetail | null>(null)
const error = ref('')
const loading = ref(true)
let alive = true

async function poll(runId: string) {
  while (alive) {
    run.value = await api.getRun(runId)
    if (run.value.run.status !== 'SOLVING') break
    await sleep(1000)
  }
}

async function solve() {
  if (!(await store.flush())) {
    error.value = store.issues.length ? 'Fix the problems on the Inputs tab first.' : `Couldn't save your changes: ${store.message}`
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
  try {
    const runs = await api.listRuns(store.doc!.id)
    const latest = runs.find(r => !r.batchId && !r.overrides)
    if (latest) await poll(latest.id)
  } finally {
    loading.value = false
  }
})

onBeforeUnmount(() => (alive = false))

const solving = computed(() => run.value?.run.status === 'SOLVING')
const result = computed(() => run.value?.result ?? null)
const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`
const colorOf = (projectId: string) => store.doc?.projects.find(p => p.id === projectId)?.color ?? '#64748b'

interface Due { kind: 'Project' | 'Task'; name: string; project?: string; deadline: string; finish: string | null; late: number }
const deadlines = computed<Due[]>(() => {
  const r = result.value
  if (!r) return []
  const projectName = (id: string) => r.projects.find(p => p.projectId === id)?.name
  return [
    ...r.projects.filter(p => p.deadline).map(p => ({
      kind: 'Project' as const, name: p.name, deadline: p.deadline!, finish: p.finish, late: p.lateDays ?? 0,
    })),
    ...r.tasks.filter(t => t.deadline).map(t => ({
      kind: 'Task' as const, name: t.name, project: projectName(t.projectId), deadline: t.deadline!, finish: t.end,
      late: t.lateDays ?? (t.finished ? 0 : 1),
    })),
  ].sort((a, b) => b.late - a.late || a.deadline.localeCompare(b.deadline))
})
const lateCount = computed(() => deadlines.value.filter(d => d.late > 0).length)

const finishedAgo = computed(() => {
  const at = run.value?.run.finishedAt
  if (!at) return ''
  const mins = Math.round((Date.now() - new Date(at).getTime()) / 60000)
  return mins < 1 ? 'just now' : mins < 60 ? `${plural(mins, 'minute')} ago` : new Date(at).toLocaleString()
})
</script>

<template>
  <section class="plan">
    <div class="plan-bar">
      <Button :label="result ? 'Plan again' : 'Plan it'" icon="pi pi-play" :loading="solving" :disabled="solving" @click="solve" />
      <Button v-if="solving" label="Stop, keep best so far" icon="pi pi-stop" severity="secondary" outlined
              @click="api.stopRun(run!.run.id)" />
      <span v-if="solving" class="muted">Looking for a better plan — takes up to 10 seconds.</span>
      <span v-else-if="run?.run.status === 'DONE'" class="muted">Planned {{ finishedAgo }}.</span>
    </div>

    <Message v-if="error" severity="error">{{ error }}</Message>
    <Message v-if="run?.error" severity="error">Planning failed: {{ run.error }}</Message>
    <Message v-if="run?.run.stale && !solving" severity="warn">
      The inputs changed after this plan was made. Click "Plan again" to update it.
    </Message>

    <div v-if="!run && !loading" class="empty">
      <i class="pi pi-calendar" />
      <p>No plan yet. "Plan it" works out when every task and project can be done.</p>
    </div>

    <template v-if="result">
      <div class="stats">
        <div class="stat">
          <span class="stat-label">Everything done by</span>
          <span class="stat-value">{{ result.endDate ? formatDate(result.endDate) : '—' }}</span>
        </div>
        <div class="stat">
          <span class="stat-label">Deadlines</span>
          <span class="stat-value" :class="{ bad: lateCount }">
            <template v-if="!deadlines.length">None set</template>
            <template v-else-if="!lateCount">All {{ deadlines.length }} met</template>
            <template v-else>{{ lateCount }} of {{ deadlines.length }} missed</template>
          </span>
        </div>
        <div v-if="result.unfinishedTasks" class="stat">
          <span class="stat-label">Can't be planned</span>
          <span class="stat-value bad">{{ plural(result.unfinishedTasks, 'task') }}</span>
          <span class="stat-note">A team has no people, or there's more than 5 years of work.</span>
        </div>
      </div>

      <PlanTimeline :result="result" :doc="store.doc!" />

      <div class="tables">
        <section class="card">
          <h3>Projects</h3>
          <table class="plain">
            <thead><tr><th>Project</th><th>Priority</th><th>Starts</th><th>Done</th><th>Deadline</th></tr></thead>
            <tbody>
              <tr v-for="p in result.projects" :key="p.projectId">
                <td><span class="dot" :style="{ background: colorOf(p.projectId) }" /> {{ p.name }}</td>
                <td>P{{ p.priority }}</td>
                <td>{{ p.start ? formatDate(p.start) : '—' }}</td>
                <td>{{ p.finish ? formatDate(p.finish) : '—' }}</td>
                <td>
                  <template v-if="p.deadline">
                    {{ formatDate(p.deadline) }}
                    <Tag v-if="p.lateDays" severity="danger" :value="`${p.lateDays} days late`" />
                    <Tag v-else severity="success" value="on time" />
                  </template>
                </td>
              </tr>
            </tbody>
          </table>
        </section>
        <section v-if="deadlines.length" class="card">
          <h3>Deadlines</h3>
          <table class="plain">
            <thead><tr><th>What</th><th>Due</th><th>Done</th><th /></tr></thead>
            <tbody>
              <tr v-for="(d, i) in deadlines" :key="i">
                <td>
                  {{ d.name }}
                  <span class="muted">{{ d.kind === 'Task' ? `task in ${d.project}` : 'project' }}</span>
                </td>
                <td>{{ formatDate(d.deadline) }}</td>
                <td>{{ d.finish ? formatDate(d.finish) : '—' }}</td>
                <td>
                  <Tag v-if="d.late" severity="danger" :value="d.finish ? `${d.late} working days late` : 'not planned'" />
                  <Tag v-else severity="success" value="on time" />
                </td>
              </tr>
            </tbody>
          </table>
        </section>
      </div>

      <section class="card load">
        <h3>Team load</h3>
        <p class="muted">Share of each team that is busy, per working day.</p>
        <LoadChart :result="result" />
      </section>
    </template>
  </section>
</template>

<style scoped>
.plan { display: flex; flex-direction: column; gap: 16px; }
.plan h3 { margin: 0 0 8px; font-size: 1.15rem; }
.plan-bar { display: flex; align-items: center; gap: 12px; }
.muted { color: var(--p-text-muted-color); }
.bad { color: var(--p-red-500); }
.empty { padding: 48px; text-align: center; color: var(--p-text-muted-color); border: 1px dashed var(--p-content-border-color); border-radius: 12px; }
.empty .pi { font-size: 1.6rem; }
.stats { display: flex; gap: 16px; flex-wrap: wrap; }
.stat {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 200px;
  padding: 14px 18px;
  border: 1px solid var(--p-content-border-color);
  border-radius: 10px;
  background: var(--p-content-background);
}
.stat-label { color: var(--p-text-muted-color); font-size: 0.9rem; }
.stat-value { font-size: 1.5rem; font-weight: 650; }
.stat-note { color: var(--p-text-muted-color); font-size: 0.85rem; max-width: 280px; }
.tables { display: grid; grid-template-columns: repeat(auto-fit, minmax(420px, 1fr)); gap: 16px; align-items: start; }
.card { padding: 14px 16px; border: 1px solid var(--p-content-border-color); border-radius: 10px; background: var(--p-content-background); }
.card .muted { margin: -4px 0 8px; font-size: 0.9rem; }
table.plain { width: 100%; border-collapse: collapse; }
table.plain th { text-align: left; font-size: 0.85rem; font-weight: 600; color: var(--p-text-muted-color); padding: 6px 8px; border-bottom: 1px solid var(--p-content-border-color); }
table.plain td { padding: 7px 8px; border-bottom: 1px solid color-mix(in srgb, var(--p-content-border-color) 60%, transparent); }
table.plain tr:last-child td { border-bottom: none; }
table.plain td .muted { font-size: 0.85rem; margin-left: 4px; }
.dot { display: inline-block; width: 10px; height: 10px; border-radius: 50%; margin-right: 6px; }
</style>
