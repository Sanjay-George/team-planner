import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { api, ApiError, type ScenarioDoc } from './api'

export const useScenario = defineStore('scenario', () => {
  const doc = ref<ScenarioDoc | null>(null)
  const saved = ref('')
  const errors = ref<string[]>([])
  const message = ref('')
  const conflict = ref(false)
  const saving = ref(false)

  const dirty = computed(() => doc.value !== null && JSON.stringify(doc.value) !== saved.value)

  function set(d: ScenarioDoc) {
    doc.value = d
    saved.value = JSON.stringify(d)
    errors.value = []
    message.value = ''
    conflict.value = false
  }

  async function load(id: string) {
    set(await api.getScenario(id))
  }

  async function save() {
    if (!doc.value) return
    saving.value = true
    try {
      set(await api.saveScenario(doc.value))
      message.value = 'Saved.'
    } catch (e) {
      if (e instanceof ApiError) {
        message.value = e.message
        errors.value = e.errors
        conflict.value = e.status === 409
      } else {
        throw e
      }
    } finally {
      saving.value = false
    }
  }

  return { doc, errors, message, conflict, saving, dirty, load, save }
})
