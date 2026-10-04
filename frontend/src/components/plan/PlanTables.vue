<script setup lang="ts">
import { computed, ref } from 'vue'
import type { PlanResult, ScenarioDoc } from '../../api'
import { formatDate } from '../../lib/format'
import { reveal } from '../../lib/reveal'
import ChangeTag from './ChangeTag.vue'
import { dayChange, deadlineRows, type DeadlineRow } from './summary'

/** Projects and deadlines of a plan. With {@code b}, B's columns sit next to A's. */
const props = defineProps<{ a: PlanResult; doc: ScenarioDoc; b?: PlanResult | null }>()

const cmp = computed(() => !!props.b)
const colorOf = (key: string) => props.doc.projects.find(p => p.key === key)?.color ?? 'var(--side-a)'

const projects = computed(() => {
  const byKey = new Map((props.b?.projects ?? []).map(p => [p.projectKey, p]))
  return props.a.projects.map(p => ({ a: p, b: byKey.get(p.projectKey) ?? null }))
})

/** Keys of the tasks and projects in B's plan; what A has and B doesn't, B leaves out. */
const inB = computed(() => (props.b ? new Set([...props.b.tasks.map(t => t.taskKey), ...props.b.projects.map(p => p.projectKey)]) : null))
const outOfB = (key: string) => !!inB.value && !inB.value.has(key)

const deadlines = computed(() => {
  const a = new Map(deadlineRows(props.a).map(d => [d.key, d]))
  const b = new Map(props.b ? deadlineRows(props.b).map(d => [d.key, d]) : [])
  const keys = [...new Set([...a.keys(), ...b.keys()])]
  return keys
    .map(key => ({ key, a: a.get(key) ?? null, b: b.get(key) ?? null, row: (a.get(key) ?? b.get(key))! }))
    .sort((x, y) => Math.max(y.a?.late ?? 0, y.b?.late ?? 0) - Math.max(x.a?.late ?? 0, x.b?.late ?? 0)
      || (x.a ?? x.b)!.deadline.localeCompare((y.a ?? y.b)!.deadline))
})

const projectsEl = ref<HTMLElement>()
const deadlinesEl = ref<HTMLElement>()
defineExpose({ show: (which: 'projects' | 'deadlines') => reveal(which === 'projects' ? projectsEl.value : deadlinesEl.value) })

const lateText = (d: DeadlineRow) => (d.finish ? `${d.late} ${d.late === 1 ? 'day' : 'days'} late` : 'not planned')
</script>

<template>
  <div class="tables">
    <section ref="projectsEl" class="ui-card">
      <header class="ui-card-head"><h3>Projects</h3></header>
      <div class="scroll">
        <table class="ui-table">
          <thead>
            <tr>
              <th>Project</th><th>Priority</th><th>Starts</th>
              <th>Done<span v-if="cmp" class="ab ab-a">A</span></th>
              <template v-if="cmp"><th>Done<span class="ab ab-b">B</span></th><th>Change</th></template>
            </tr>
          </thead>
          <tbody>
            <tr v-for="p in projects" :key="p.a.projectKey">
              <td class="name"><span class="ui-dot" :style="{ background: colorOf(p.a.projectKey) }" />{{ p.a.name }}</td>
              <td>
                <template v-if="cmp && p.b && p.b.priority !== p.a.priority">P{{ p.a.priority }} → <b class="changed">P{{ p.b.priority }}</b></template>
                <template v-else>P{{ p.a.priority }}</template>
              </td>
              <td>{{ formatDate(p.a.start) || '—' }}</td>
              <td>{{ formatDate(p.a.finish) || '—' }}</td>
              <template v-if="cmp">
                <td v-if="!p.b" colspan="2"><span class="ui-tag same">not in B</span></td>
                <template v-else>
                  <td>{{ formatDate(p.b.finish) || '—' }}</td>
                  <td><ChangeTag :days="dayChange(p.a.finish, p.b.finish, a.holidays)" /></td>
                </template>
              </template>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <section v-if="deadlines.length" ref="deadlinesEl" class="ui-card">
      <header class="ui-card-head"><h3>Deadlines</h3></header>
      <div class="scroll">
        <table class="ui-table">
          <thead>
            <tr>
              <th>What</th>
              <th>Due<span v-if="cmp" class="ab ab-a">A</span></th>
              <th v-if="cmp">Due<span class="ab ab-b">B</span></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="d in deadlines" :key="d.key">
              <td class="name">
                <span class="ui-dot" :style="{ background: colorOf(d.row.projectKey) }" />{{ d.row.name }}
                <span class="muted">{{ d.row.kind === 'Task' ? `task in ${d.row.project}` : 'project' }}</span>
              </td>
              <td v-for="(side, i) in cmp ? [d.a, d.b] : [d.a]" :key="i">
                <template v-if="side">
                  {{ formatDate(side.deadline) }}
                  <span class="ui-tag" :class="side.late ? 'bad' : 'good'">{{ side.late ? lateText(side) : 'on time' }}</span>
                </template>
                <span v-else-if="i && outOfB(d.key)" class="ui-tag same">not in B</span>
                <span v-else class="muted">—</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>

<style scoped>
.tables { display: grid; grid-template-columns: minmax(0, 1fr); gap: 12px; }
.scroll { overflow-x: auto; }
.name { display: flex; align-items: center; }
.muted { margin-left: 6px; font-size: 0.8rem; color: var(--p-text-muted-color); }
.ab { margin-left: 6px; vertical-align: 1px; }
.changed { color: var(--side-b-ink); }
td .ui-tag { margin-left: 6px; }
</style>
