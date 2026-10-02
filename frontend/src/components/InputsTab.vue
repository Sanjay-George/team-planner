<script setup lang="ts">
import { computed, inject, nextTick, ref } from 'vue'
import Listbox from 'primevue/listbox'
import type { MenuItem } from 'primevue/menuitem'
import Message from 'primevue/message'
import Popover from 'primevue/popover'
import { useToast } from 'primevue/usetoast'
import { uuid, type Group, type ScenarioDoc, type Task } from '../api'
import { baseline as baselineOf } from '../lib/diff'
import { formatDate, formatNumber, PROJECT_COLORS } from '../lib/format'
import { crewDays, DEFAULT_PARALLEL_PCT } from '../lib/crew'
import { daysCol, dependentsOf, issueKey, PARALLEL_COL, peopleCol, type Issue, type Table } from '../lib/validate'
import { scenarioStoreKey, useScenario } from '../store'
import DataGrid from './grid/DataGrid.vue'
import type { GridApi, GridColumn, GridRow, MoveTarget } from './grid/types'

/** {@code baseline}: the original of a what-if; cells that differ from it are marked. */
const props = defineProps<{ baseline?: ScenarioDoc | null }>()

const store = inject(scenarioStoreKey, null) ?? useScenario()
const toast = useToast()
const doc = computed(() => store.doc!)

const issueMap = computed(() => new Map(store.issues.map(i => [issueKey(i.rowId, i.col), i.message])))
const errorOf = (row: GridRow, col: GridColumn) => issueMap.value.get(issueKey(row.id, col.key))

const groupsGrid = ref<GridApi>()
const projectsGrid = ref<GridApi>()
const tasksGrid = ref<GridApi>()
const grids: Record<Exclude<Table, 'scenario'>, typeof tasksGrid> = {
  groups: groupsGrid, projects: projectsGrid, tasks: tasksGrid,
}

function showIssue(i: Issue) {
  if (i.table !== 'scenario') grids[i.table].value?.focusCell(i.rowId, i.col)
}

function notifyUndoable(summary: string, detail?: string) {
  toast.add({ group: 'undo', severity: 'secondary', summary, detail, life: 10000 })
}

const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`

/** Moves the items with {@code ids} before {@code beforeId}, or to the end. */
function reorder<T extends { id: string }>(list: T[], ids: Set<string>, beforeId: string | null): T[] {
  const moving = list.filter(x => ids.has(x.id))
  const rest = list.filter(x => !ids.has(x.id))
  const at = beforeId ? rest.findIndex(x => x.id === beforeId) : -1
  rest.splice(at < 0 ? rest.length : at, 0, ...moving)
  return rest
}

// ---- Differences from the original (what-if only) ----

const base = computed(() => (props.baseline ? baselineOf(props.baseline) : null))
const NEW_ROW = 'New in the what-if'
const was = (v: string) => `Original: ${v || 'empty'}`
const numText = (v: number | null | undefined) => (v === null || v === undefined ? '' : formatNumber(v))

function groupChanged(row: GridRow, col: GridColumn) {
  const g = base.value && groupById(row.id)
  if (!g) return undefined
  const o = base.value!.groups.get(g.key)
  if (!o) return NEW_ROW
  if (col.key === 'name' && o.name !== g.name) return was(o.name)
  if (col.key === 'capacity' && o.capacity !== g.capacity) return was(numText(o.capacity))
  return undefined
}

function projectChanged(row: GridRow, col: GridColumn) {
  const p = base.value && projectById(row.id)
  if (!p) return undefined
  const o = base.value!.projects.get(p.key)
  if (!o) return NEW_ROW
  if (col.key === 'name' && o.name !== p.name) return was(o.name)
  if (col.key === 'priority' && o.priority !== p.priority) return was(`P${o.priority}`)
  if (col.key === 'deadline' && o.deadline !== p.deadline) return was(formatDate(o.deadline))
  if (col.key === 'earliestStart' && o.earliestStart !== p.earliestStart) return was(formatDate(o.earliestStart))
  return undefined
}

function taskChanged(row: GridRow, col: GridColumn) {
  const bl = base.value
  const t = bl && taskById.value.get(row.id)
  if (!t) return undefined
  const o = bl!.tasks.get(t.key)
  if (!o) return NEW_ROW
  const keyOf = (id: string) => doc.value.groups.find(g => g.id === id)?.key ?? doc.value.tasks.find(x => x.id === id)?.key
    ?? doc.value.projects.find(p => p.id === id)?.key
  if (col.key === 'name') {
    if (bl!.keyOf.get(o.projectId) !== keyOf(t.projectId)) {
      return `Original project: ${bl!.doc.projects.find(p => p.id === o.projectId)?.name ?? '?'}`
    }
    return o.name !== t.name ? was(o.name) : undefined
  }
  if (col.key === 'deadline') return o.deadline !== t.deadline ? was(formatDate(o.deadline)) : undefined
  if (col.key === PARALLEL_COL) return o.parallelPct !== t.parallelPct ? was(o.parallelPct === null ? '' : `${o.parallelPct}%`) : undefined
  if (col.key === 'deps') {
    const mine = t.dependsOn.map(id => keyOf(id)).sort().join()
    const theirs = o.dependsOn.map(id => bl!.keyOf.get(id)).sort().join()
    return mine !== theirs ? was(o.dependsOn.map(id => bl!.doc.tasks.find(x => x.id === id)?.name ?? '?').join(', ')) : undefined
  }
  const c = parseCol(col.key)
  if (!c) return undefined
  const og = bl!.groups.get(c.group.key)
  const d = t.demands.find(x => x.groupId === c.group.id)
  if (!og) return d ? 'This team is new in the what-if' : undefined
  const od = o.demands.find(x => x.groupId === og.id)
  const mineV = d ? (c.kind === 'days' ? d.effort : d.people) : null
  const theirsV = od ? (c.kind === 'days' ? od.effort : od.people) : null
  return mineV !== theirsV ? was(numText(theirsV)) : undefined
}

// ---- Teams ----

const groupColumns: GridColumn[] = [
  { key: 'name', header: 'Team', type: 'text', width: 220 },
  {
    key: 'capacity', header: 'People', type: 'number', width: 110,
    help: 'How many people the team has, in whole people.',
  },
]
const groupRows = computed<GridRow[]>(() => [
  ...doc.value.groups.map(g => ({ id: g.id, kind: 'data' as const })),
  { id: 'new:groups', kind: 'new' },
])
const groupById = (id: string) => doc.value.groups.find(g => g.id === id)

function getGroup(row: GridRow, col: GridColumn) {
  const g = groupById(row.id)
  return g ? g[col.key as 'name' | 'capacity'] : null
}
function setGroup(row: GridRow, col: GridColumn, v: unknown) {
  const g = groupById(row.id)
  if (!g) return
  if (col.key === 'name') g.name = String(v ?? '')
  else Object.assign(g, { capacity: v })
}
function createGroup(_row: GridRow, name: string) {
  const id = uuid()
  doc.value.groups.push({ id, key: id, name, capacity: 1 })
  return id
}
function moveGroups(rows: GridRow[], target: MoveTarget) {
  doc.value.groups = reorder(doc.value.groups, new Set(rows.map(r => r.id)), target.beforeId)
}

function removeGroups(rows: GridRow[]) {
  const ids = new Set(rows.map(r => r.id))
  let demands = 0
  doc.value.tasks.forEach(t => {
    const before = t.demands.length
    t.demands = t.demands.filter(d => !ids.has(d.groupId))
    demands += before - t.demands.length
  })
  doc.value.groups = doc.value.groups.filter(g => !ids.has(g.id))
  notifyUndoable(rows.length === 1 ? 'Team removed' : `${rows.length} teams removed`,
    demands ? `Its work on ${plural(demands, 'task')} was removed too.` : undefined)
}

// ---- Projects ----

const priorityOptions = [1, 2, 3, 4, 5].map(n => ({ label: `P${n}`, value: n }))
const projectColumns: GridColumn[] = [
  { key: 'name', header: 'Project', type: 'text', width: 280 },
  {
    key: 'priority', header: 'Priority', type: 'select', width: 110, options: priorityOptions,
    help: 'P1 projects are planned first; everything else is planned around them.',
  },
  {
    key: 'deadline', header: 'Deadline', type: 'date', width: 160,
    help: 'Optional. Meeting deadlines counts more than priority.',
  },
  {
    key: 'earliestStart', header: 'Not before', type: 'date', width: 160,
    help: 'Optional. No work on this project starts before this date.',
  },
  { key: 'color', header: 'Color', type: 'color', width: 80 },
]
const projectRows = computed<GridRow[]>(() => [
  ...doc.value.projects.map(p => ({ id: p.id, kind: 'data' as const })),
  { id: 'new:projects', kind: 'new' },
])
const projectById = (id: string) => doc.value.projects.find(p => p.id === id)

function getProject(row: GridRow, col: GridColumn) {
  const p = projectById(row.id)
  return p ? p[col.key as 'name' | 'priority' | 'deadline' | 'earliestStart' | 'color'] : null
}
function setProject(row: GridRow, col: GridColumn, v: unknown) {
  const p = projectById(row.id)
  if (!p) return
  if (col.key === 'name') p.name = String(v ?? '')
  else if (col.key === 'priority') { if (typeof v === 'number') p.priority = v }
  else Object.assign(p, { [col.key]: v ?? null })
}
function createProject(_row: GridRow, name: string) {
  const id = uuid()
  const color = PROJECT_COLORS[doc.value.projects.length % PROJECT_COLORS.length]
  doc.value.projects.push({ id, key: id, name, priority: 3, deadline: null, earliestStart: null, color })
  return id
}
function moveProjects(rows: GridRow[], target: MoveTarget) {
  doc.value.projects = reorder(doc.value.projects, new Set(rows.map(r => r.id)), target.beforeId)
}

function removeProjects(rows: GridRow[]) {
  const ids = new Set(rows.map(r => r.id))
  const gone = new Set(doc.value.tasks.filter(t => ids.has(t.projectId)).map(t => t.id))
  doc.value.projects = doc.value.projects.filter(p => !ids.has(p.id))
  doc.value.tasks = doc.value.tasks.filter(t => !gone.has(t.id))
  doc.value.tasks.forEach(t => (t.dependsOn = t.dependsOn.filter(id => !gone.has(id))))
  notifyUndoable(rows.length === 1 ? 'Project removed' : `${rows.length} projects removed`,
    gone.size ? `Together with ${plural(gone.size, 'task')}.` : undefined)
}

// ---- Tasks ----

const taskColumns = computed<GridColumn[]>(() => [
  { key: 'name', header: 'Task', type: 'text', width: 260, sticky: true },
  ...doc.value.groups.flatMap(g => {
    const team = g.name || 'this team'
    return [
      {
        key: daysCol(g.id), header: 'Person-days', type: 'number' as const, width: 115, group: g.name || 'Team',
        help: `Total work for ${team}, in person-days. 10 = one person for two weeks, or two people for one week. `
          + `Leave empty if ${team} isn't involved.`,
      },
      {
        key: peopleCol(g.id), header: 'Max people', type: 'number' as const, width: 115, group: g.name || 'Team',
        help: `The most people from ${team} that work on this task at once. People go to tasks by priority: a task `
          + 'starts with whoever is free and gets more as others finish, up to this number.',
      },
    ]
  }),
  {
    key: PARALLEL_COL, header: 'Parallel %', type: 'number', width: 110,
    empty: String(doc.value.parallelPct ?? DEFAULT_PARALLEL_PCT),
    help: 'How much of the work can be split between people. At 100%, two people take half the time; at 0%, a '
      + `second person doesn't help at all. Empty = the scenario's default (${doc.value.parallelPct ?? DEFAULT_PARALLEL_PCT}%).`,
  },
  {
    key: 'deadline', header: 'Deadline', type: 'date', width: 150,
    help: 'Optional. The date this task must be finished by. Meeting deadlines counts more than priority.',
  },
  {
    key: 'deps', header: 'Waits for', type: 'custom', width: 320,
    help: 'Tasks that must be finished before this one can start.',
  },
])

const taskRows = computed<GridRow[]>(() => doc.value.projects.flatMap(p => {
  const tasks = doc.value.tasks.filter(t => t.projectId === p.id)
  const section = `sec:${p.id}`
  return [
    { id: section, kind: 'section' as const, label: p.name || 'Unnamed project', color: p.color, meta: `P${p.priority} · ${plural(tasks.length, 'task')}` },
    ...tasks.map(t => ({ id: t.id, kind: 'data' as const, section })),
    { id: `new:${p.id}`, kind: 'new' as const, section },
  ]
}))

const taskById = computed(() => new Map(doc.value.tasks.map(t => [t.id, t])))
// Max people typed earlier for a team, kept while its days are cleared, so retyping days doesn't reset it.
const rememberedPeople = new Map<string, number>()

function parseCol(key: string): { kind: 'days' | 'people'; group: Group } | null {
  const [kind, gid] = key.split(':')
  const group = doc.value.groups.find(g => g.id === gid)
  return (kind === 'days' || kind === 'people') && group ? { kind, group } : null
}

function getTask(row: GridRow, col: GridColumn) {
  const t = taskById.value.get(row.id)
  if (!t) return null
  if (col.key === 'name') return t.name
  if (col.key === 'deps') return t.dependsOn
  if (col.key === 'deadline') return t.deadline ?? null
  if (col.key === PARALLEL_COL) return t.parallelPct
  const c = parseCol(col.key)
  const d = c && t.demands.find(x => x.groupId === c.group.id)
  if (!d) return null
  return c.kind === 'days' ? d.effort : d.people
}

function defaultPeople(g: Group) {
  return typeof g.capacity === 'number' && g.capacity > 0 ? Math.min(1, g.capacity) : 1
}

function setTask(row: GridRow, col: GridColumn, v: unknown) {
  const t = taskById.value.get(row.id)
  if (!t) return
  if (col.key === 'name') { t.name = String(v ?? ''); return }
  if (col.key === 'deps') { t.dependsOn = Array.isArray(v) ? v.filter(id => id !== t.id) : []; return }
  if (col.key === 'deadline') { t.deadline = (v as string | null) ?? null; return }
  if (col.key === PARALLEL_COL) { t.parallelPct = (v as number | null) ?? null; return }
  const c = parseCol(col.key)
  if (!c) return
  const memo = `${t.id}|${c.group.id}`
  const d = t.demands.find(x => x.groupId === c.group.id)
  if (c.kind === 'days') {
    if (v == null) {
      if (d) rememberedPeople.set(memo, d.people)
      t.demands = t.demands.filter(x => x.groupId !== c.group.id)
    } else if (d) {
      d.effort = v as number
    } else {
      t.demands.push({ groupId: c.group.id, effort: v as number, people: rememberedPeople.get(memo) ?? defaultPeople(c.group) })
    }
  } else if (d) {
    d.people = v == null ? defaultPeople(c.group) : (v as number)
  }
}

function taskReadonly(row: GridRow, col: GridColumn) {
  return col.key.startsWith('people:') && getTask(row, { ...col, key: col.key.replace('people:', 'days:') }) === null
}

const parallelOf = (t: Task) => t.parallelPct ?? doc.value.parallelPct ?? DEFAULT_PARALLEL_PCT

/** Tooltips on the people and parallel cells: how long the team's part takes with all its people on it. */
function taskHint(row: GridRow, col: GridColumn) {
  const t = taskById.value.get(row.id)
  if (!t) return undefined
  if (col.key === PARALLEL_COL) {
    return t.parallelPct === null ? `Empty: uses the scenario's default, ${parallelOf(t)}%.` : undefined
  }
  const c = parseCol(col.key)
  if (!c || c.kind !== 'people') return undefined
  const d = t.demands.find(x => x.groupId === c.group.id)
  const team = c.group.name || 'this team'
  if (!d) return `Enter person-days for ${team} first.`
  if (!(d.people > 0) || !(d.effort >= 0)) return undefined
  const days = crewDays(d.effort, d.people, parallelOf(t))
  const used = days * d.people
  const people = `${formatNumber(d.people)} ${d.people === 1 ? 'person' : 'people'}`
  return `${formatNumber(d.effort)} person-days with ${people} at ${parallelOf(t)}% parallel: `
    + `${team}'s part takes at least ${plural(days, 'working day')}`
    + (used > d.effort + 1e-9 ? ` and uses ${formatNumber(used)} person-days of the team's time` : '')
    + '. Longer when fewer people are free.'
}

function depsText(row: GridRow) {
  const t = taskById.value.get(row.id)
  return (t?.dependsOn ?? []).map(id => taskById.value.get(id)?.name ?? '?').join(', ')
}

function createTask(row: GridRow, name: string) {
  const projectId = row.id.slice('new:'.length)
  const id = uuid()
  const task: Task = { id, key: id, projectId, name, demands: [], dependsOn: [], deadline: null, parallelPct: null }
  const tasks = doc.value.tasks
  let at = tasks.length
  for (let i = tasks.length - 1; i >= 0; i--) {
    if (tasks[i].projectId === projectId) { at = i + 1; break }
  }
  tasks.splice(at, 0, task)
  return id
}

function projectOfSection(section: string | undefined) {
  return section?.startsWith('sec:') ? section.slice('sec:'.length) : undefined
}

function moveTasks(rows: GridRow[], target: MoveTarget) {
  const projectId = projectOfSection(target.section)
  if (!projectId) return
  const ids = new Set(rows.map(r => r.id))
  const moving = doc.value.tasks.filter(t => ids.has(t.id))
  const changed = moving.some(t => t.projectId !== projectId)
  moving.forEach(t => (t.projectId = projectId))
  const rest = doc.value.tasks.filter(t => !ids.has(t.id))
  let at = target.beforeId ? rest.findIndex(t => t.id === target.beforeId) : -1
  if (at < 0) {
    // End of the project: after its last task, or at the very end.
    at = rest.length
    for (let i = rest.length - 1; i >= 0; i--) {
      if (rest[i].projectId === projectId) { at = i + 1; break }
    }
  }
  rest.splice(at, 0, ...moving)
  doc.value.tasks = rest
  if (changed) {
    notifyUndoable(`${moving.length === 1 ? 'Task' : plural(moving.length, 'task')} moved to ${projectById(projectId)?.name || 'another project'}`)
  }
}

function taskActions(rows: GridRow[]): MenuItem[] {
  const ids = new Set(rows.map(r => r.id))
  const current = new Set(doc.value.tasks.filter(t => ids.has(t.id)).map(t => t.projectId))
  const targets = doc.value.projects.filter(p => !(current.size === 1 && current.has(p.id)))
  if (!targets.length) return []
  return [{
    label: 'Move to project',
    icon: 'pi pi-folder-open',
    items: targets.map(p => ({ label: p.name || 'Unnamed project', command: () => moveTasks(rows, { section: `sec:${p.id}`, beforeId: null }) })),
  }]
}

function removeTasks(rows: GridRow[]) {
  const ids = new Set(rows.map(r => r.id))
  doc.value.tasks = doc.value.tasks.filter(t => !ids.has(t.id))
  doc.value.tasks.forEach(t => (t.dependsOn = t.dependsOn.filter(id => !ids.has(id))))
  notifyUndoable(rows.length === 1 ? 'Task removed' : `${rows.length} tasks removed`)
}

// ---- "Waits for" picker ----

const depsPop = ref<InstanceType<typeof Popover>>()
const depsTask = ref<Task | null>(null)
const depsValue = ref<string[]>([])

const depsOptions = computed(() => {
  const t = depsTask.value
  if (!t) return []
  const blocked = dependentsOf(doc.value.tasks, t.id)
  return doc.value.projects
    .map(p => ({
      label: p.name || 'Unnamed project',
      items: doc.value.tasks.filter(o => o.projectId === p.id && o.id !== t.id).map(o => ({
        label: blocked.has(o.id) ? `${o.name || 'Unnamed task'} (waits for this task)` : o.name || 'Unnamed task',
        value: o.id,
        disabled: blocked.has(o.id),
      })),
    }))
    .filter(g => g.items.length)
})

function editCustom(row: GridRow, col: GridColumn, el: HTMLElement) {
  if (col.key !== 'deps') return
  const t = taskById.value.get(row.id)
  if (!t) return
  depsTask.value = t
  depsValue.value = [...t.dependsOn]
  depsPop.value?.show({ currentTarget: el } as unknown as Event, el)
}

function onDepsShow() {
  // preventScroll: a scroll would close the popover straight away.
  nextTick(() => document.querySelector<HTMLElement>('.deps-pop .p-listbox-filter')?.focus({ preventScroll: true }))
}

function onDepsHide() {
  const t = depsTask.value
  if (t && JSON.stringify(depsValue.value) !== JSON.stringify(t.dependsOn)) t.dependsOn = [...depsValue.value]
  depsTask.value = null
  tasksGrid.value?.focus()
}

const tableIssues = computed(() => store.issues.filter(i => i.table !== 'scenario'))
</script>

<template>
  <div class="inputs">
    <Message v-if="tableIssues.length || store.serverErrors.length" severity="warn" class="problems">
      <strong>Changes aren't saved until {{ tableIssues.length === 1 ? 'this is' : 'these are' }} fixed:</strong>
      <ul>
        <li v-for="(i, n) in tableIssues" :key="n">
          <a href="#" @click.prevent="showIssue(i)">{{ i.where }}</a>: {{ i.message }}
        </li>
        <li v-for="e in store.serverErrors" :key="e">{{ e }}</li>
      </ul>
    </Message>

    <div class="inputs-top">
      <section class="panel">
        <header>
          <h3>Teams</h3>
          <p>Who does the work, and how many people each team has.</p>
        </header>
        <DataGrid ref="groupsGrid" :changed="base ? groupChanged : undefined" label="Teams" :columns="groupColumns" :rows="groupRows" :get="getGroup"
                  :set="setGroup" :error="errorOf" :create="createGroup" :remove="removeGroups" :move="moveGroups"
                  new-placeholder="Add a team" />
      </section>
      <section class="panel">
        <header>
          <h3>Projects</h3>
          <p>Priority decides who goes first when teams are busy.</p>
        </header>
        <DataGrid ref="projectsGrid" :changed="base ? projectChanged : undefined" label="Projects" :columns="projectColumns" :rows="projectRows" :get="getProject"
                  :set="setProject" :error="errorOf" :create="createProject" :remove="removeProjects" :move="moveProjects"
                  new-placeholder="Add a project" />
      </section>
    </div>

    <section class="panel">
      <header>
        <h3>Tasks</h3>
        <p>
          For each team, <strong>person-days</strong> is the work for one person alone and <strong>max people</strong> is
          the most people on it at once. People go to tasks by priority and move on when a task is done. Only the
          <strong>parallel</strong> share of the work splits between people: 20 person-days with 2 people at 80% takes
          12 working days, not 10.
        </p>
      </header>
      <p v-if="!doc.projects.length" class="empty">Add a project first; its tasks are listed here.</p>
      <DataGrid v-else ref="tasksGrid" :changed="base ? taskChanged : undefined" label="Tasks" :columns="taskColumns" :rows="taskRows" :get="getTask"
                :set="setTask" :readonly="taskReadonly" :error="errorOf" :hint="taskHint" :copy-text="depsText"
                :create="createTask" :remove="removeTasks" :move="moveTasks" :row-actions="taskActions" new-placeholder="Add a task" max-height="calc(100vh - 220px)"
                @edit-custom="editCustom">
        <template #cell-deps="{ row }">
          <span class="deps">
            <span v-for="id in taskById.get(row.id)?.dependsOn ?? []" :key="id" class="dep">
              {{ taskById.get(id)?.name || '?' }}
            </span>
          </span>
        </template>
      </DataGrid>
      <p class="keys">
        Type to edit · Enter or double-click to change · Tab and arrows to move · Shift+arrows to select ·
        Ctrl/⌘+D fills down · copy and paste work with Excel · drag <i class="pi pi-bars" /> or Alt+↑/↓ to move rows,
        or use <i class="pi pi-ellipsis-v" /> to move a task to another project · Ctrl/⌘+Z undoes
      </p>
    </section>

    <Popover ref="depsPop" class="deps-pop" @show="onDepsShow" @hide="onDepsHide">
      <div class="deps-head">
        <strong>{{ depsTask?.name || 'This task' }}</strong> waits for
      </div>
      <Listbox v-model="depsValue" :options="depsOptions" option-group-label="label" option-group-children="items"
               option-label="label" option-value="value" option-disabled="disabled" multiple filter checkmark
               :meta-key-selection="false" filter-placeholder="Search tasks" scroll-height="18rem" class="deps-list">
        <template #empty>No other tasks yet.</template>
      </Listbox>
    </Popover>
  </div>
</template>

<style scoped>
.inputs { display: flex; flex-direction: column; gap: 20px; }
.inputs-top { display: grid; grid-template-columns: minmax(300px, 2fr) minmax(480px, 5fr); gap: 20px; align-items: start; }
@media (max-width: 1240px) { .inputs-top { grid-template-columns: minmax(0, 1fr); } }
.panel { min-width: 0; }
.panel header { margin-bottom: 8px; }
.panel h3 { margin: 0 0 2px; font-size: 1.15rem; }
.panel header p { margin: 0; color: var(--p-text-muted-color); font-size: 0.9rem; }
.empty { color: var(--p-text-muted-color); }
.keys { margin: 6px 0 0; color: var(--p-text-muted-color); font-size: 0.875rem; }
.problems ul { margin: 4px 0 0; padding-left: 18px; }
.problems a { color: inherit; font-weight: 600; }
.deps { display: inline-flex; gap: 4px; overflow: hidden; }
.dep {
  padding: 1px 8px;
  border-radius: 10px;
  background: var(--p-content-hover-background);
  border: 1px solid var(--p-content-border-color);
  font-size: 0.85rem;
}
.deps-head { margin-bottom: 8px; color: var(--p-text-muted-color); }
.deps-head strong { color: var(--p-text-color); }
.deps-list { width: 22rem; }
</style>
