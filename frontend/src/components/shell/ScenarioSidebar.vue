<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Button from 'primevue/button'
import Menu from 'primevue/menu'
import SelectButton from 'primevue/selectbutton'
import { useConfirm } from 'primevue/useconfirm'
import type { ScenarioSummary } from '../../api'
import { useScenarioList } from '../../store'
import { useColorMode } from '../../theme'

const list = useScenarioList()
const route = useRoute()
const router = useRouter()
const confirm = useConfirm()
const colorMode = useColorMode()
const busy = ref(false)

const activeId = computed(() => route.params.id as string | undefined)
const nameOf = (id: string | null) => list.items.find(s => s.id === id)?.name
const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`

onMounted(() => list.refresh())

async function run(action: () => Promise<string>, query?: Record<string, string>) {
  busy.value = true
  try {
    const id = await action()
    await router.push({ path: `/scenarios/${id}`, query })
  } finally {
    busy.value = false
  }
}

const menu = ref<InstanceType<typeof Menu>>()
const menuFor = ref<ScenarioSummary | null>(null)
const menuItems = [
  { label: 'Copy for what-if', icon: 'pi pi-copy', command: () => menuFor.value && run(() => list.copy(menuFor.value!)) },
  { separator: true },
  { label: 'Delete…', icon: 'pi pi-trash', class: 'danger', command: () => menuFor.value && askDelete(menuFor.value) },
]

function openMenu(e: Event, s: ScenarioSummary) {
  menuFor.value = s
  menu.value?.toggle(e)
}

function askDelete(s: ScenarioSummary) {
  confirm.require({
    header: 'Delete scenario',
    message: `Delete "${s.name}" and all its plans? This can't be undone.`,
    icon: 'pi pi-exclamation-triangle',
    rejectProps: { label: 'Cancel', severity: 'secondary', outlined: true },
    acceptProps: { label: 'Delete', severity: 'danger' },
    accept: async () => {
      await list.remove(s.id)
      if (activeId.value === s.id) await router.push('/')
    },
  })
}

const modes = [
  { value: 'light', icon: 'pi pi-sun', label: 'Light' },
  { value: 'system', icon: 'pi pi-desktop', label: 'Match system' },
  { value: 'dark', icon: 'pi pi-moon', label: 'Dark' },
]
</script>

<template>
  <aside class="sidebar">
    <router-link to="/" class="brand">
      <span class="logo"><i class="pi pi-th-large" /></span>
      Team Planner
    </router-link>

    <div class="actions">
      <Button label="New scenario" icon="pi pi-plus" size="small" :loading="busy"
              @click="run(list.create, { new: '1' })" />
    </div>

    <div class="section-label">Scenarios</div>
    <nav class="list">
      <div v-for="s in list.items" :key="s.id" class="item" :class="{ active: s.id === activeId }">
        <router-link :to="`/scenarios/${s.id}`" class="item-link">
          <span class="item-name">{{ s.name }}</span>
          <span class="item-meta">
            {{ plural(s.projectCount, 'project') }} · {{ plural(s.taskCount, 'task') }}
            <template v-if="nameOf(s.parentId)"><br />copy of {{ nameOf(s.parentId) }}</template>
          </span>
        </router-link>
        <Button icon="pi pi-ellipsis-h" text rounded size="small" class="item-menu" aria-label="Scenario actions"
                @click="openMenu($event, s)" />
      </div>
      <p v-if="list.loaded && !list.items.length" class="none">No scenarios yet.</p>
    </nav>
    <Button label="Add sample scenario" icon="pi pi-sparkles" text size="small" class="sample" :disabled="busy"
            @click="run(list.createSample)" />

    <div class="footer">
      <SelectButton v-model="colorMode" :options="modes" option-label="label" option-value="value" data-key="value" :allow-empty="false"
                    size="small" aria-label="Color mode">
        <template #option="{ option }">
          <i v-tooltip.top="option.label" :class="option.icon" />
        </template>
      </SelectButton>
    </div>
    <Menu ref="menu" :model="menuItems" popup />
  </aside>
</template>

<style scoped>
.sidebar {
  display: flex;
  flex-direction: column;
  width: 280px;
  flex-shrink: 0;
  height: 100vh;
  position: sticky;
  top: 0;
  padding: 16px 12px;
  border-right: 1px solid var(--p-content-border-color);
  background: var(--p-content-background);
}
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 8px 16px;
  font-weight: 700;
  font-size: 1.1rem;
  color: var(--p-text-color);
  text-decoration: none;
}
.logo {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border-radius: 8px;
  background: var(--p-primary-color);
  color: var(--p-primary-contrast-color);
}
.actions { padding: 0 8px 16px; }
.actions :deep(.p-button) { width: 100%; }
.section-label {
  padding: 0 8px 6px;
  font-size: 0.8rem;
  font-weight: 600;
  letter-spacing: 0.04em;
  text-transform: uppercase;
  color: var(--p-text-muted-color);
}
.list { flex: 1; overflow-y: auto; display: flex; flex-direction: column; gap: 2px; }
.item { display: flex; align-items: center; border-radius: 8px; }
.item:hover { background: var(--p-content-hover-background); }
.item.active { background: var(--p-highlight-background); }
.item-link { flex: 1; min-width: 0; padding: 8px; text-decoration: none; color: var(--p-text-color); }
.item.active .item-link { color: var(--p-highlight-color); }
.item-name { display: block; font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.item-meta { display: block; font-size: 0.85rem; color: var(--p-text-muted-color); }
.item-menu { opacity: 0; margin-right: 4px; }
.item:hover .item-menu, .item.active .item-menu, .item-menu:focus-visible { opacity: 1; }
.none { padding: 0 8px; color: var(--p-text-muted-color); font-size: 0.9rem; }
.sample { align-self: flex-start; margin: 8px 0; }
.footer { padding: 12px 8px 0; border-top: 1px solid var(--p-content-border-color); }
</style>
