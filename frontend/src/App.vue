<script setup lang="ts">
import Button from 'primevue/button'
import ConfirmDialog from 'primevue/confirmdialog'
import Toast from 'primevue/toast'
import { useToast } from 'primevue/usetoast'
import type { ToastMessageOptions } from 'primevue/toast'
import { useRoute } from 'vue-router'
import ScenarioSidebar from './components/shell/ScenarioSidebar.vue'
import { useAlternative, useScenario } from './store'

const plan = useScenario()
const scenario = useAlternative()
const route = useRoute()
const toast = useToast()

/** Undoes where the change was made: the open scenario in its tab, the plan anywhere else. */
function undo(message: ToastMessageOptions) {
  const view = route.params.view
  ;(view && view !== 'overview' ? scenario : plan).undo()
  toast.remove(message)
}
</script>

<template>
  <div class="shell">
    <ScenarioSidebar />
    <main class="shell-main">
      <router-view />
    </main>
  </div>
  <Toast position="bottom-right" />
  <Toast group="undo" position="bottom-center">
    <template #message="{ message }">
      <div class="undo-toast">
        <div>
          <div class="undo-summary">{{ message.summary }}</div>
          <div v-if="message.detail" class="undo-detail">{{ message.detail }}</div>
        </div>
        <Button label="Undo" size="small" @click="undo(message)" />
      </div>
    </template>
  </Toast>
  <ConfirmDialog />
</template>

<style scoped>
.shell { display: flex; min-height: 100vh; }
.shell-main { flex: 1; min-width: 0; padding: 12px 24px 32px; }
.undo-toast { display: flex; align-items: center; justify-content: space-between; gap: 16px; width: 100%; }
.undo-summary { font-weight: 600; }
.undo-detail { font-size: 0.9rem; opacity: 0.85; }
</style>
