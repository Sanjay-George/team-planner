<script setup lang="ts">
import { computed } from 'vue'
import Button from 'primevue/button'
import { useScenario, type ScenarioStore } from '../../store'

const props = defineProps<{ store?: ScenarioStore }>()
const store = props.store ?? useScenario()

const problems = computed(() => store.issues.length || store.serverErrors.length)

async function reload() {
  if (confirm('Reload the latest saved version? Your unsaved changes will be lost.')) await store.load(store.doc!.id)
}
</script>

<template>
  <span class="save-status" :class="`is-${store.state}`" role="status" aria-live="polite">
    <template v-if="store.state === 'saved'"><i class="pi pi-check-circle" /> Saved</template>
    <template v-else-if="store.state === 'pending'"><i class="pi pi-circle" /> Unsaved changes</template>
    <template v-else-if="store.state === 'saving'"><i class="pi pi-spin pi-spinner" /> Saving…</template>
    <template v-else-if="store.state === 'invalid'">
      <i class="pi pi-exclamation-triangle" /> Not saved: fix {{ problems === 1 ? '1 problem' : `${problems} problems` }}
    </template>
    <template v-else-if="store.state === 'error'">
      <i class="pi pi-times-circle" /> {{ store.message || "Couldn't save." }}
      <Button label="Retry" size="small" text @click="store.retry()" />
    </template>
    <template v-else>
      <i class="pi pi-exclamation-circle" /> Someone else saved this scenario in the meantime.
      <Button label="Reload" size="small" text @click="reload" />
    </template>
  </span>
</template>

<style scoped>
.save-status {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--p-text-muted-color);
  font-size: 0.9rem;
  white-space: nowrap;
}
.is-invalid { color: var(--p-orange-500); }
.is-error, .is-conflict { color: var(--p-red-500); }
</style>
