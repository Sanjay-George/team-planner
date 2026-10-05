import { defineStore } from 'pinia'
import { computed, ref, watch } from 'vue'
import { api, ApiError, type ScenarioDoc, type ScenarioSummary } from './api'
import { todayIso } from './lib/format'
import { validate } from './lib/validate'

/** Sidebar list of plans (scenarios in the code and API). */
export const useScenarioList = defineStore('scenarioList', () => {
  const items = ref<ScenarioSummary[]>([])
  const loaded = ref(false)

  async function refresh() {
    items.value = await api.listScenarios()
    loaded.value = true
  }

  async function create() {
    const doc = await api.createScenario('New plan', todayIso())
    await refresh()
    return doc.id
  }

  async function copy(s: ScenarioSummary) {
    const doc = await api.cloneScenario(s.id, `${s.name} (copy)`)
    await refresh()
    return doc.id
  }

  /** A new plan from one of a plan's scenarios, for the next round of planning. */
  async function copyAlternative(id: string, altId: string) {
    const doc = await api.copyAlternative(id, altId)
    await refresh()
    return doc.id
  }

  async function remove(id: string) {
    await api.deleteScenario(id)
    await refresh()
  }

  /** Keeps the sidebar in step with an autosave, without a round trip. */
  function updated(doc: ScenarioDoc) {
    const s = items.value.find(x => x.id === doc.id)
    if (!s) return
    s.name = doc.name
    s.startDate = doc.startDate
    s.updatedAt = doc.updatedAt
    s.projectCount = doc.projects.length
    s.taskCount = doc.tasks.length
    s.teamCount = doc.groups.length
    if (s.latest) s.latest.stale = true
  }

  return { items, loaded, refresh, create, copy, copyAlternative, remove, updated }
})

export type SaveState = 'saved' | 'pending' | 'saving' | 'invalid' | 'error' | 'conflict'

const SAVE_DELAY_MS = 800
const HISTORY_SETTLE_MS = 400
const HISTORY_LIMIT = 100

/** The editable part of a scenario: what autosave sends and what undo restores. */
function contentOf(d: ScenarioDoc) {
  return JSON.stringify({
    name: d.name, startDate: d.startDate, parallelPct: d.parallelPct, groups: d.groups, projects: d.projects, tasks: d.tasks,
    holidays: d.holidays,
  })
}

/** An editable scenario, saved automatically shortly after each change, with undo/redo. */
function scenarioStore() {
  const list = useScenarioList()
  const doc = ref<ScenarioDoc | null>(null)
  const savedContent = ref('')
  const state = ref<SaveState>('saved')
  const message = ref('')
  const serverErrors = ref<string[]>([])

  const issues = computed(() => (doc.value ? validate(doc.value) : []))
  const content = computed(() => (doc.value ? contentOf(doc.value) : ''))
  const dirty = computed(() => doc.value !== null && content.value !== savedContent.value)

  let saveTimer: ReturnType<typeof setTimeout> | undefined
  let inFlight: Promise<void> | null = null

  // Undo history: settled content snapshots. `current` is the latest recorded one.
  const past = ref<string[]>([])
  const future = ref<string[]>([])
  let current = ''
  let historyTimer: ReturnType<typeof setTimeout> | undefined

  function set(d: ScenarioDoc) {
    clearTimeout(saveTimer)
    clearTimeout(historyTimer)
    doc.value = d
    savedContent.value = contentOf(d)
    current = savedContent.value
    past.value = []
    future.value = []
    state.value = 'saved'
    message.value = ''
    serverErrors.value = []
  }

  async function load(id: string) {
    set(await api.getScenario(id))
  }

  function clear() {
    clearTimeout(saveTimer)
    clearTimeout(historyTimer)
    doc.value = null
    savedContent.value = ''
    state.value = 'saved'
  }

  watch(content, c => {
    if (!c) return
    clearTimeout(historyTimer)
    historyTimer = setTimeout(recordHistory, HISTORY_SETTLE_MS)
    scheduleSave()
  })

  function scheduleSave() {
    clearTimeout(saveTimer)
    if (state.value === 'conflict') return
    if (!dirty.value) {
      if (!inFlight) state.value = 'saved'
      return
    }
    if (issues.value.length) {
      state.value = 'invalid'
      return
    }
    state.value = 'pending'
    saveTimer = setTimeout(() => void saveNow(), SAVE_DELAY_MS)
  }

  async function saveNow(): Promise<void> {
    clearTimeout(saveTimer)
    if (inFlight) await inFlight
    const d = doc.value
    if (!d || !dirty.value || state.value === 'conflict') return
    if (issues.value.length) {
      state.value = 'invalid'
      return
    }
    const sending = contentOf(d)
    const body: ScenarioDoc = { ...JSON.parse(sending), id: d.id, version: d.version, parentId: d.parentId, updatedAt: d.updatedAt }
    state.value = 'saving'
    inFlight = (async () => {
      try {
        const saved = await api.saveScenario(body)
        if (doc.value?.id !== saved.id) return
        doc.value.version = saved.version
        doc.value.updatedAt = saved.updatedAt
        savedContent.value = sending
        serverErrors.value = []
        message.value = ''
        list.updated(saved)
        state.value = 'saved'
      } catch (e) {
        if (!(e instanceof ApiError)) {
          state.value = 'error'
          message.value = 'No connection to the server.'
        } else if (e.status === 409) {
          state.value = 'conflict'
          message.value = e.message
        } else if (e.status === 400) {
          state.value = 'invalid'
          serverErrors.value = e.errors
          message.value = e.message
        } else {
          state.value = 'error'
          message.value = e.message
        }
      } finally {
        inFlight = null
      }
    })()
    await inFlight
    if ((state.value as SaveState) === 'saved' && dirty.value) scheduleSave()
  }

  /** Saves pending changes now. True when everything is saved. */
  async function flush(): Promise<boolean> {
    if (dirty.value && state.value !== 'conflict') await saveNow()
    else if (inFlight) await inFlight
    return !dirty.value
  }

  function recordHistory() {
    clearTimeout(historyTimer)
    const c = content.value
    if (!c || c === current) return
    past.value.push(current)
    if (past.value.length > HISTORY_LIMIT) past.value.shift()
    future.value = []
    current = c
  }

  function restore(c: string) {
    const d = doc.value
    if (!d) return
    const parsed = JSON.parse(c) as Pick<ScenarioDoc, 'name' | 'startDate' | 'parallelPct' | 'groups' | 'projects' | 'tasks' | 'holidays'>
    current = c
    d.name = parsed.name
    d.startDate = parsed.startDate
    d.parallelPct = parsed.parallelPct
    d.groups = parsed.groups
    d.projects = parsed.projects
    d.tasks = parsed.tasks
    d.holidays = parsed.holidays
  }

  const canUndo = computed(() => past.value.length > 0 || content.value !== current)
  const canRedo = computed(() => future.value.length > 0)

  function undo() {
    recordHistory()
    const prev = past.value.pop()
    if (prev === undefined) return
    future.value.push(current)
    restore(prev)
  }

  function redo() {
    recordHistory()
    const next = future.value.pop()
    if (next === undefined) return
    past.value.push(current)
    restore(next)
  }

  return {
    doc, state, message, serverErrors, issues, dirty, canUndo, canRedo,
    set, load, clear, flush, retry: saveNow, undo, redo,
  }
}

/** The open scenario. */
export const useScenario = defineStore('scenario', scenarioStore)
/**
 * The scenario open in its tab (an alternative of the plan): a separate copy, saved the same way. Its projects and tasks
 * follow the plan; its teams, their work and its dates are its own.
 */
export const useAlternative = defineStore('alternative', scenarioStore)

export type ScenarioStore = ReturnType<typeof useScenario> | ReturnType<typeof useAlternative>
