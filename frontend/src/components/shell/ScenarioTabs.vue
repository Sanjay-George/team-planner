<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import Menu from 'primevue/menu'
import type { View } from '../../lib/routes'

/**
 * Base, the plan's scenarios (up to three, each in its number's colour), + while there is room, and the Overview from
 * two scenarios on. A scenario's menu renames, duplicates or deletes it; renaming happens in place, on the open tab.
 */
const props = defineProps<{ view: View; scenarios: { slot: number; name: string }[]; busy?: boolean }>()
const emit = defineEmits<{
  select: [View]
  add: []
  rename: [slot: number, name: string]
  duplicate: [slot: number]
  remove: [slot: number]
}>()

const MAX = 3
const NAME_MAX = 30
const full = computed(() => props.scenarios.length >= MAX)

const editing = ref<number | null>(null)
const draft = ref('')
const nameInput = ref<HTMLInputElement[]>()

async function startRename(slot: number) {
  if (props.view !== slot) emit('select', slot)
  draft.value = props.scenarios.find(s => s.slot === slot)?.name ?? ''
  editing.value = slot
  await nextTick()
  nameInput.value?.[0]?.select()
}
function commit() {
  const slot = editing.value
  if (slot === null) return
  editing.value = null
  const name = draft.value.trim()
  if (name && name !== props.scenarios.find(s => s.slot === slot)?.name) emit('rename', slot, name)
}

const menu = ref<InstanceType<typeof Menu>>()
const menuFor = ref<number | null>(null)
const menuItems = computed(() => [
  { label: 'Rename', icon: 'pi pi-pencil', command: () => menuFor.value && startRename(menuFor.value) },
  { label: 'Duplicate', icon: 'pi pi-clone', disabled: full.value || props.busy, command: () => menuFor.value && emit('duplicate', menuFor.value) },
  { separator: true },
  { label: 'Delete…', icon: 'pi pi-trash', class: 'danger', command: () => menuFor.value && emit('remove', menuFor.value) },
])
function openMenu(e: Event, slot: number) {
  menuFor.value = slot
  menu.value?.toggle(e)
}
</script>

<template>
  <nav class="tabs" aria-label="Base and scenarios">
    <button type="button" class="tab" :class="{ on: view === 'base' }" :aria-current="view === 'base' ? 'page' : undefined"
            @click="emit('select', 'base')">
      Base
    </button>
    <div v-for="s in scenarios" :key="s.slot" class="tab" :class="[`slot-${s.slot}`, { on: view === s.slot }]" role="button"
         tabindex="0" :aria-current="view === s.slot ? 'page' : undefined" @click="emit('select', s.slot)"
         @dblclick="startRename(s.slot)" @keydown.enter.self="emit('select', s.slot)" @keydown.space.self.prevent="emit('select', s.slot)">
      <i class="swatch" />
      <input v-if="editing === s.slot" ref="nameInput" v-model="draft" class="rename" :maxlength="NAME_MAX" aria-label="Scenario name"
             @click.stop @keydown.enter.prevent="commit" @keydown.esc.prevent="editing = null" @blur="commit" />
      <span v-else v-tooltip.bottom="s.name.length > 16 ? s.name : undefined" class="name">{{ s.name }}</span>
      <button type="button" class="more" :aria-label="`${s.name}: menu`" @click.stop="openMenu($event, s.slot)">
        <i class="pi pi-ellipsis-h" />
      </button>
    </div>
    <button v-if="!full" v-tooltip.bottom="'New scenario'" type="button" class="tab add" :disabled="busy" aria-label="New scenario"
            @click="emit('add')">
      <i class="pi pi-plus" />
    </button>
    <button v-if="scenarios.length >= 2" type="button" class="tab overview" :class="{ on: view === 'overview' }"
            :aria-current="view === 'overview' ? 'page' : undefined" @click="emit('select', 'overview')">
      <i class="pi pi-chart-bar" />Overview
    </button>
    <Menu ref="menu" :model="menuItems" popup />
  </nav>
</template>

<style scoped>
.tabs {
  display: inline-flex;
  align-items: stretch;
  gap: 2px;
  padding: 3px;
  background: var(--p-content-hover-background);
  border: 1px solid var(--p-content-border-color);
  border-radius: var(--radius);
}
.tab {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 28px;
  padding: 0 10px;
  font: inherit;
  font-weight: 500;
  white-space: nowrap;
  color: var(--p-text-muted-color);
  background: transparent;
  border: 0;
  border-radius: var(--radius);
  cursor: pointer;
}
.tab:hover { color: var(--p-text-color); }
.tab.on { color: var(--p-text-color); background: var(--p-content-background); box-shadow: 0 1px 2px rgb(0 0 0 / 0.08); }
.tab:focus-visible { outline: var(--focus); outline-offset: 1px; }
.tab:disabled { opacity: 0.5; cursor: default; }
.swatch { flex: none; width: 9px; height: 9px; border-radius: 1px; background: var(--side-b); }
.name { max-width: 16ch; overflow: hidden; text-overflow: ellipsis; }
.rename {
  width: 16ch;
  height: 22px;
  padding: 0 4px;
  font: inherit;
  color: var(--p-text-color);
  background: var(--p-content-background);
  border: 1px solid var(--p-primary-color);
  border-radius: var(--radius);
  outline: none;
}
.more {
  display: inline-grid;
  place-items: center;
  width: 18px;
  height: 18px;
  margin-right: -4px;
  padding: 0;
  color: var(--p-text-muted-color);
  background: none;
  border: 0;
  border-radius: var(--radius);
  cursor: pointer;
  visibility: hidden;
}
.more .pi { font-size: 0.75rem; }
.tab.on .more, .tab:hover .more, .more:focus-visible { visibility: visible; }
.more:hover { color: var(--p-text-color); background: var(--p-content-hover-background); }
.add { width: 28px; padding: 0; justify-content: center; }
.add .pi { font-size: 0.8rem; }
.overview { position: relative; margin-left: 6px; }
.overview::before { content: ''; position: absolute; left: -5px; top: 5px; bottom: 5px; width: 1px; background: var(--p-content-border-color); }
.overview .pi { font-size: 0.85rem; }
</style>
