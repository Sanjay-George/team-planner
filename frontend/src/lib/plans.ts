import { computed, onBeforeUnmount, ref } from 'vue'
import { api, sleep, type RunDetail } from '../api'

/**
 * The latest plan of one scenario, kept up to date while it is being solved. Only the newest request polls, so a
 * second "Plan" click can't leave two loops overwriting each other.
 */
export function usePlan(scenarioId: () => string | undefined) {
  const run = ref<RunDetail | null>(null)
  const loading = ref(false)
  const error = ref('')
  let alive = true
  let token = 0

  async function follow(runId: string) {
    const mine = ++token
    for (;;) {
      const r = await api.getRun(runId)
      if (!alive || mine !== token) return
      run.value = r
      if (r.run.status !== 'SOLVING') return
      await sleep(1000)
    }
  }

  /** Loads the latest run; keeps following it in the background while it solves. */
  async function refresh() {
    const id = scenarioId()
    token++
    error.value = ''
    if (!id) { run.value = null; return }
    loading.value = true
    try {
      const latest = (await api.listRuns(id))[0]
      if (!latest) { run.value = null; return }
      const mine = ++token
      const r = await api.getRun(latest.id)
      if (mine !== token) return
      run.value = r
      if (r.run.status === 'SOLVING') void follow(latest.id)
    } catch (e) {
      error.value = (e as Error).message
    } finally {
      loading.value = false
    }
  }

  /** The latest finished run, to warm-start from. */
  const doneRunId = computed(() => (run.value?.run.status === 'DONE' ? run.value.run.id : undefined))

  /** Starts a run and follows it until it finishes. */
  async function solve(warmStartRunId?: string) {
    const id = scenarioId()
    if (!id) return
    error.value = ''
    try {
      const { runId } = await api.solve(id, warmStartRunId)
      await follow(runId)
    } catch (e) {
      error.value = (e as Error).message
    }
  }

  function stop() {
    if (run.value?.run.status === 'SOLVING') void api.stopRun(run.value.run.id)
  }

  onBeforeUnmount(() => (alive = false))

  return {
    run, loading, error, doneRunId,
    result: computed(() => run.value?.result ?? null),
    solving: computed(() => run.value?.run.status === 'SOLVING'),
    refresh, solve, stop,
  }
}
