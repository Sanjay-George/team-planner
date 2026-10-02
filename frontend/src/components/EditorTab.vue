<script setup lang="ts">
import { computed } from 'vue'
import { uuid, type Group, type Project, type Task } from '../api'
import { useScenario } from '../store'

const store = useScenario()
const doc = computed(() => store.doc!)

function projectName(id: string) {
  return doc.value.projects.find(p => p.id === id)?.name ?? '?'
}

function tasksOf(p: Project) {
  return doc.value.tasks.filter(t => t.projectId === p.id)
}

function addGroup() {
  const id = uuid()
  doc.value.groups.push({ id, key: id, name: '', capacity: 1 })
}

function removeGroup(g: Group) {
  doc.value.groups = doc.value.groups.filter(x => x !== g)
  doc.value.tasks.forEach(t => (t.demands = t.demands.filter(d => d.groupId !== g.id)))
}

function addProject() {
  const id = uuid()
  doc.value.projects.push({ id, key: id, name: '', priority: 3, deadline: null, earliestStart: null, color: null })
}

function removeProject(p: Project) {
  const gone = new Set(tasksOf(p).map(t => t.id))
  doc.value.projects = doc.value.projects.filter(x => x !== p)
  doc.value.tasks = doc.value.tasks.filter(t => !gone.has(t.id))
  doc.value.tasks.forEach(t => (t.dependsOn = t.dependsOn.filter(id => !gone.has(id))))
}

function addTask(p: Project) {
  const id = uuid()
  doc.value.tasks.push({ id, key: id, projectId: p.id, name: '', demands: [], dependsOn: [] })
}

function removeTask(t: Task) {
  doc.value.tasks = doc.value.tasks.filter(x => x !== t)
  doc.value.tasks.forEach(x => (x.dependsOn = x.dependsOn.filter(id => id !== t.id)))
}

function demand(t: Task, g: Group) {
  return t.demands.find(d => d.groupId === g.id)
}

function setEffort(t: Task, g: Group, value: string) {
  const d = demand(t, g)
  if (value === '') {
    t.demands = t.demands.filter(x => x.groupId !== g.id)
  } else if (d) {
    d.effort = Number(value)
  } else {
    t.demands.push({ groupId: g.id, effort: Number(value), maxAlloc: Math.min(1, g.capacity) || 1 })
  }
}

function setMax(t: Task, g: Group, value: string) {
  const d = demand(t, g)
  if (value === '') return
  if (d) d.maxAlloc = Number(value)
  else t.demands.push({ groupId: g.id, effort: 0, maxAlloc: Number(value) })
}

function nullIfEmpty(v: string) {
  return v === '' ? null : v
}
</script>

<template>
  <section>
    <p>
      <label>Name <input v-model="doc.name" /></label>
      <label> Plan starts <input v-model="doc.startDate" type="date" /></label>
    </p>

    <h3>Teams</h3>
    <table>
      <thead><tr><th>Team</th><th>People (FTE)</th><th></th></tr></thead>
      <tbody>
        <tr v-for="g in doc.groups" :key="g.id">
          <td><input v-model="g.name" placeholder="e.g. Dev" /></td>
          <td><input v-model.number="g.capacity" type="number" min="0" step="0.5" /></td>
          <td><button @click="removeGroup(g)">Remove</button></td>
        </tr>
      </tbody>
    </table>
    <button @click="addGroup">Add team</button>

    <h3>Projects</h3>
    <table>
      <thead>
        <tr><th>Project</th><th>Priority (1 = highest)</th><th>Deadline</th><th>Not before</th><th>Color</th><th></th></tr>
      </thead>
      <tbody>
        <tr v-for="p in doc.projects" :key="p.id">
          <td><input v-model="p.name" placeholder="Project name" /></td>
          <td>
            <select v-model.number="p.priority">
              <option v-for="n in 5" :key="n" :value="n">P{{ n }}</option>
            </select>
          </td>
          <td><input :value="p.deadline ?? ''" type="date" @input="p.deadline = nullIfEmpty(($event.target as HTMLInputElement).value)" /></td>
          <td><input :value="p.earliestStart ?? ''" type="date" @input="p.earliestStart = nullIfEmpty(($event.target as HTMLInputElement).value)" /></td>
          <td><input :value="p.color ?? '#888888'" type="color" @input="p.color = ($event.target as HTMLInputElement).value" /></td>
          <td><button @click="removeProject(p)">Remove</button></td>
        </tr>
      </tbody>
    </table>
    <button @click="addProject">Add project</button>

    <h3>Tasks</h3>
    <p class="muted">Per team: people-days of work, and the max share of that team the task can use at once (e.g. 0.5 = half a person).</p>
    <div v-for="p in doc.projects" :key="p.id">
      <h4>{{ p.name || '(unnamed project)' }}</h4>
      <table>
        <thead>
          <tr>
            <th rowspan="2">Task</th>
            <th v-for="g in doc.groups" :key="g.id" colspan="2">{{ g.name || '?' }}</th>
            <th rowspan="2">Waits for</th>
            <th rowspan="2"></th>
          </tr>
          <tr>
            <template v-for="g in doc.groups" :key="g.id">
              <th>days</th><th>max</th>
            </template>
          </tr>
        </thead>
        <tbody>
          <tr v-for="t in tasksOf(p)" :key="t.id">
            <td><input v-model="t.name" placeholder="Task name" /></td>
            <template v-for="g in doc.groups" :key="g.id">
              <td><input type="number" min="0" step="1" :value="demand(t, g)?.effort ?? ''" @input="setEffort(t, g, ($event.target as HTMLInputElement).value)" /></td>
              <td><input type="number" min="0" step="0.25" :value="demand(t, g)?.maxAlloc ?? ''" @input="setMax(t, g, ($event.target as HTMLInputElement).value)" /></td>
            </template>
            <td>
              <select v-model="t.dependsOn" multiple size="3">
                <option v-for="o in doc.tasks.filter(o => o.id !== t.id)" :key="o.id" :value="o.id">
                  {{ projectName(o.projectId) }} › {{ o.name }}
                </option>
              </select>
            </td>
            <td><button @click="removeTask(t)">Remove</button></td>
          </tr>
        </tbody>
      </table>
      <button @click="addTask(p)">Add task</button>
    </div>

    <hr />
    <p>
      <button :disabled="!store.dirty || store.saving" @click="store.save()">Save</button>
      <span v-if="store.message"> {{ store.message }}</span>
      <button v-if="store.conflict" @click="store.load(doc.id)">Reload (discards my changes)</button>
    </p>
    <ul v-if="store.errors.length" class="errors">
      <li v-for="e in store.errors" :key="e">{{ e }}</li>
    </ul>
  </section>
</template>
