<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import Button from 'primevue/button'
import { useScenarioList } from '../store'

const list = useScenarioList()
const router = useRouter()
const busy = ref(false)

async function start(action: () => Promise<string>, query?: Record<string, string>) {
  busy.value = true
  try {
    await router.push({ path: `/scenarios/${await action()}`, query })
  } finally {
    busy.value = false
  }
}

const steps = [
  { icon: 'pi pi-users', title: 'Teams', text: 'List your teams and how many people each has.' },
  { icon: 'pi pi-list', title: 'Projects and tasks', text: 'Add projects by priority, and for each task the people-days per team.' },
  { icon: 'pi pi-calendar', title: 'Plan', text: 'Get realistic finish dates, with priority-1 projects planned first.' },
]
</script>

<template>
  <div class="home">
    <h1>Plan your teams across projects</h1>
    <p class="lead">
      Team Planner works out when each project can finish, given who is available and how much they can share.
    </p>
    <div class="steps">
      <div v-for="(s, i) in steps" :key="s.title" class="step">
        <span class="num">{{ i + 1 }}</span>
        <i :class="s.icon" />
        <h3>{{ s.title }}</h3>
        <p>{{ s.text }}</p>
      </div>
    </div>
    <div class="cta">
      <Button label="Start with the sample" icon="pi pi-sparkles" :loading="busy" @click="start(list.createSample)" />
      <Button label="Empty scenario" icon="pi pi-plus" severity="secondary" outlined :disabled="busy"
              @click="start(list.create, { new: '1' })" />
    </div>
    <p v-if="list.items.length" class="hint">Or pick a scenario on the left.</p>
  </div>
</template>

<style scoped>
.home { max-width: 760px; margin: 48px auto; }
h1 { font-size: 1.9rem; margin: 0 0 8px; }
.lead { color: var(--p-text-muted-color); font-size: 1.1rem; margin: 0 0 32px; }
.steps { display: grid; grid-template-columns: repeat(3, 1fr); gap: 16px; margin-bottom: 32px; }
.step {
  position: relative;
  padding: 20px;
  border: 1px solid var(--p-content-border-color);
  border-radius: 12px;
  background: var(--p-content-background);
}
.step .pi { font-size: 1.3rem; color: var(--p-primary-color); }
.step h3 { margin: 12px 0 4px; font-size: 1rem; }
.step p { margin: 0; color: var(--p-text-muted-color); font-size: 0.9rem; }
.num { position: absolute; top: 16px; right: 16px; color: var(--p-text-muted-color); font-size: 0.85rem; }
.cta { display: flex; gap: 12px; }
.hint { color: var(--p-text-muted-color); margin-top: 16px; }
@media (max-width: 800px) { .steps { grid-template-columns: 1fr; } }
</style>
