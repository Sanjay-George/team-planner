<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api, type ScenarioSummary } from '../api'

const router = useRouter()
const scenarios = ref<ScenarioSummary[]>([])
const name = ref('')
const startDate = ref(new Date().toISOString().slice(0, 10))

async function refresh() {
  scenarios.value = await api.listScenarios()
}

async function create() {
  const doc = await api.createScenario(name.value || 'New scenario', startDate.value)
  router.push(`/scenarios/${doc.id}`)
}

async function sample() {
  const doc = await api.createSample()
  router.push(`/scenarios/${doc.id}`)
}

async function clone(s: ScenarioSummary) {
  const copyName = prompt('Name of the copy', `${s.name} (what-if)`)
  if (copyName === null) return
  const doc = await api.cloneScenario(s.id, copyName)
  router.push(`/scenarios/${doc.id}`)
}

async function remove(s: ScenarioSummary) {
  if (!confirm(`Delete "${s.name}" and all its plans?`)) return
  await api.deleteScenario(s.id)
  await refresh()
}

function parentName(id: string | null) {
  return scenarios.value.find(s => s.id === id)?.name ?? ''
}

onMounted(refresh)
</script>

<template>
  <h2>Scenarios</h2>
  <p v-if="scenarios.length === 0" class="muted">No scenarios yet. Start with the sample to see how it works.</p>
  <table v-else>
    <thead>
      <tr><th>Name</th><th>Copied from</th><th>Start</th><th>Projects</th><th>Tasks</th><th>Updated</th><th></th></tr>
    </thead>
    <tbody>
      <tr v-for="s in scenarios" :key="s.id">
        <td><router-link :to="`/scenarios/${s.id}`">{{ s.name }}</router-link></td>
        <td class="muted">{{ parentName(s.parentId) }}</td>
        <td>{{ s.startDate }}</td>
        <td>{{ s.projectCount }}</td>
        <td>{{ s.taskCount }}</td>
        <td>{{ new Date(s.updatedAt).toLocaleString() }}</td>
        <td>
          <button @click="clone(s)">Copy for what-if</button>
          <button @click="remove(s)">Delete</button>
        </td>
      </tr>
    </tbody>
  </table>

  <h3>New scenario</h3>
  <p>
    <input v-model="name" placeholder="Name" />
    <input v-model="startDate" type="date" />
    <button @click="create">Create</button>
    or <button @click="sample">Create sample scenario</button>
  </p>
</template>
