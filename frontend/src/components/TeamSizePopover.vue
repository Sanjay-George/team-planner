<script setup lang="ts">
import { computed, ref } from 'vue'
import Button from 'primevue/button'
import DatePicker from 'primevue/datepicker'
import InputNumber from 'primevue/inputnumber'
import Popover from 'primevue/popover'
import type { Group } from '../api'
import { sizeDelta } from '../lib/teamSize'

/** Edits a team's size from later dates on, next to its cell in the Teams grid. */
const emit = defineEmits<{ hide: [] }>()

const pop = ref<InstanceType<typeof Popover>>()
const group = ref<Group | null>(null)
const readonly = ref(false)

function show(g: Group, el: HTMLElement, locked: boolean) {
  if (!g.changes) g.changes = []
  group.value = g
  readonly.value = locked
  pop.value?.show({ currentTarget: el } as unknown as Event, el)
}
defineExpose({ show })

const isoOf = (d: Date) =>
  `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
const dateOf = (s: string) => {
  const [y, m, d] = s.split('-').map(Number)
  return new Date(y, m - 1, d)
}

const changes = computed(() => group.value?.changes ?? [])
const deltas = computed(() => (group.value ? sizeDelta(group.value) : []))
const deltaText = (d: number) => (d > 0 ? `+${d}` : d < 0 ? `−${-d}` : '±0')

function sort() {
  group.value?.changes.sort((a, b) => a.from.localeCompare(b.from))
}

function setDate(i: number, v: unknown) {
  if (!(v instanceof Date) || !group.value) return
  group.value.changes[i].from = isoOf(v)
  sort()
}

/** Remounts the "Add a date" picker, which would otherwise keep showing the date just added. */
const addKey = ref(0)

/** A new date: one more person than the team has by then, the usual case of someone joining. */
function add(v: unknown) {
  const g = group.value
  if (!(v instanceof Date) || !g) return
  const from = isoOf(v)
  addKey.value++
  if (g.changes.some(c => c.from === from)) return
  const before = g.changes.filter(c => c.from <= from).at(-1)
  g.changes.push({ from, size: (before?.size ?? g.capacity) + 1 })
  sort()
}

function remove(i: number) {
  group.value?.changes.splice(i, 1)
}
</script>

<template>
  <Popover ref="pop" @hide="emit('hide')">
    <div v-if="group" class="sizes">
      <div class="head"><strong>{{ group.name || 'Team' }}</strong> size changes</div>
      <div class="row start">
        <span class="when">Plan start</span>
        <span class="now">{{ group.capacity }}</span>
      </div>
      <div v-for="(c, i) in changes" :key="i" class="row">
        <DatePicker :model-value="dateOf(c.from)" date-format="d M yy" :manual-input="false" size="small"
                    :disabled="readonly" class="when" aria-label="From"
                    @update:model-value="v => setDate(i, v)" />
        <InputNumber v-model="c.size" :min="0" :max="999" :allow-empty="false" show-buttons button-layout="horizontal"
                     size="small" :disabled="readonly" input-class="size-input" aria-label="People from this date"
                     increment-button-icon="pi pi-plus" decrement-button-icon="pi pi-minus" />
        <span class="delta" :class="{ up: deltas[i] > 0, down: deltas[i] < 0 }">{{ deltaText(deltas[i]) }}</span>
        <Button v-if="!readonly" icon="pi pi-times" text size="small" severity="secondary" aria-label="Remove"
                @click="remove(i)" />
      </div>
      <p v-if="readonly && !changes.length" class="none">None</p>
      <DatePicker v-if="!readonly" :key="addKey" :model-value="null" date-format="d M yy" :manual-input="false" size="small"
                  placeholder="Add a date" class="when" aria-label="Add a date" @update:model-value="add" />
    </div>
  </Popover>
</template>

<style scoped>
.sizes { display: flex; flex-direction: column; gap: 8px; min-width: 22rem; }
.head { color: var(--p-text-muted-color); }
.head strong { color: var(--p-text-color); }
.row { display: flex; align-items: center; gap: 8px; }
.when { width: 10rem; }
.start { height: 2rem; color: var(--p-text-muted-color); }
.start .when { padding-left: 2px; }
.now { width: 7.5rem; text-align: center; font-variant-numeric: tabular-nums; color: var(--p-text-color); }
.row :deep(.size-input) { width: 3rem; text-align: center; }
.delta { width: 2rem; font-size: 0.8rem; font-variant-numeric: tabular-nums; color: var(--p-text-muted-color); }
.delta.up { color: var(--good); }
.delta.down { color: var(--bad); }
.none { margin: 0; color: var(--p-text-muted-color); }
</style>
