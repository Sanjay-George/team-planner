<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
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

// Collapsed to a narrow rail of icons and scenario initials; remembered per browser.
const COLLAPSED_KEY = 'team-planner.sidebar-collapsed'
function readCollapsed() {
  try { return localStorage.getItem(COLLAPSED_KEY) === '1' } catch { return false }
}
const collapsed = ref(readCollapsed())
watch(collapsed, c => {
  try { localStorage.setItem(COLLAPSED_KEY, c ? '1' : '0') } catch { /* storage blocked */ }
})
const initials = (name: string) => name.split(/\s+/).filter(Boolean).slice(0, 2).map(w => w[0]).join('').toUpperCase() || '?'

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
  { label: 'Make a copy', icon: 'pi pi-copy', command: () => menuFor.value && run(() => list.copy(menuFor.value!)) },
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
const currentMode = computed(() => modes.find(m => m.value === colorMode.value) ?? modes[1])
function nextMode() {
  colorMode.value = modes[(modes.indexOf(currentMode.value) + 1) % modes.length].value as typeof colorMode.value
}
</script>

<template>
  <aside class="sidebar" :class="{ collapsed }">
    <div class="brand-row">
      <router-link v-tooltip.right="collapsed ? 'Team Planner' : undefined" to="/" class="brand">
        <span class="logo"><i class="pi pi-th-large" /></span>
        <span v-if="!collapsed">Team Planner</span>
      </router-link>
      <Button v-if="!collapsed" v-tooltip.bottom="'Collapse the sidebar'" icon="pi pi-angle-double-left" text rounded
              size="small" severity="secondary" aria-label="Collapse the sidebar" @click="collapsed = true" />
    </div>
    <Button v-if="collapsed" v-tooltip.right="'Expand the sidebar'" icon="pi pi-angle-double-right" text rounded
            size="small" severity="secondary" class="expand" aria-label="Expand the sidebar" @click="collapsed = false" />

    <div class="actions">
      <Button v-tooltip.right="collapsed ? 'New scenario' : undefined" :label="collapsed ? undefined : 'New scenario'"
              icon="pi pi-plus" size="small" :loading="busy" aria-label="New scenario"
              @click="run(list.create, { new: '1' })" />
    </div>

    <div v-if="!collapsed" class="section-label">Scenarios</div>
    <nav class="list">
      <div v-for="s in list.items" :key="s.id" class="item" :class="{ active: s.id === activeId }">
        <router-link v-tooltip.right="collapsed ? s.name : undefined" :to="`/scenarios/${s.id}`" class="item-link"
                     :aria-label="collapsed ? s.name : undefined">
          <span v-if="collapsed" class="initials">{{ initials(s.name) }}</span>
          <template v-else>
            <span class="item-name">{{ s.name }}</span>
            <span class="item-meta">
              {{ plural(s.projectCount, 'project') }} · {{ plural(s.taskCount, 'task') }}
              <template v-if="nameOf(s.parentId)"><br />copy of {{ nameOf(s.parentId) }}</template>
            </span>
          </template>
        </router-link>
        <Button v-if="!collapsed" icon="pi pi-ellipsis-h" text rounded size="small" class="item-menu"
                aria-label="Scenario actions" @click="openMenu($event, s)" />
      </div>
      <p v-if="list.loaded && !list.items.length && !collapsed" class="none">No scenarios yet.</p>
    </nav>
    <Button v-tooltip.right="collapsed ? 'Add sample scenario' : undefined" :label="collapsed ? undefined : 'Add sample scenario'"
            icon="pi pi-sparkles" text size="small" class="sample" :disabled="busy" aria-label="Add sample scenario"
            @click="run(list.createSample)" />

    <div class="footer">
      <Button v-if="collapsed" v-tooltip.right="`${currentMode.label} (click to change)`" :icon="currentMode.icon" text rounded
              size="small" severity="secondary" aria-label="Color mode" @click="nextMode" />
      <SelectButton v-else v-model="colorMode" :options="modes" option-label="label" option-value="value" data-key="value" :allow-empty="false"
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
  transition: width 0.15s ease;
}
.sidebar.collapsed { width: 64px; padding: 16px 8px; align-items: center; }
.brand-row { display: flex; align-items: center; justify-content: space-between; padding-bottom: 12px; }
.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 4px 8px;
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
.collapsed .brand-row { padding-bottom: 4px; }
.collapsed .brand { padding: 4px 0; }
.collapsed .expand { margin-bottom: 8px; }
.collapsed .actions { padding: 0 0 12px; }
.collapsed .list { width: 100%; align-items: center; gap: 4px; }
.collapsed .item-link { padding: 4px; display: grid; place-items: center; }
.collapsed .sample { align-self: center; }
.collapsed .footer { padding: 12px 0 0; width: 100%; display: flex; justify-content: center; }
.initials {
  display: grid;
  place-items: center;
  width: 36px;
  height: 36px;
  border-radius: 8px;
  font-size: 0.8rem;
  font-weight: 650;
  background: var(--p-content-hover-background);
}
.item.active .initials { background: var(--p-highlight-background); }
</style>
