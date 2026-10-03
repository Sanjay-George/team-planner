<script setup lang="ts">
import { computed, ref } from 'vue'
import Button from 'primevue/button'
import DatePicker from 'primevue/datepicker'
import InputText from 'primevue/inputtext'
import Popover from 'primevue/popover'
import type { Holiday } from '../api'
import { formatDate } from '../lib/format'

/** The plan's holidays: periods nobody works, picked as date ranges. {@code readonly}: B, which uses A's. */
const props = defineProps<{ holidays: Holiday[]; readonly?: boolean }>()

const pop = ref<InstanceType<typeof Popover>>()

const isoOf = (d: Date) =>
  `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
const dateOf = (s: string) => {
  const [y, m, d] = s.split('-').map(Number)
  return new Date(y, m - 1, d)
}
const span = (h: Holiday) => (h.from === h.to ? formatDate(h.from) : `${formatDate(h.from)} – ${formatDate(h.to)}`)

const label = computed(() => {
  const list = props.holidays
  if (!list.length) return 'None'
  if (list.length === 1) return list[0].name.trim() || span(list[0])
  return `${list.length} holidays`
})

/** A range being picked: the picker clears the end on the first click, so it is only written once both are set. */
const drafts = ref(new Map<Holiday, Date[]>())
const rangeOf = (h: Holiday) => drafts.value.get(h) ?? [dateOf(h.from), dateOf(h.to)]
function setRange(h: Holiday, v: Date[] | Date | null | undefined) {
  const [from, to] = Array.isArray(v) ? v : []
  if (from && to) {
    drafts.value.delete(h)
    h.from = isoOf(from)
    h.to = isoOf(to)
    sort()
  } else {
    drafts.value.set(h, from ? [from] : [])
  }
}
function dropDraft(h: Holiday) {
  drafts.value.delete(h)
}

const adding = ref<Date[] | null>(null)
function onAdd(v: Date[] | Date | null | undefined) {
  const [from, to] = Array.isArray(v) ? v : []
  if (from && to) {
    props.holidays.push({ from: isoOf(from), to: isoOf(to), name: '' })
    sort()
    adding.value = null
  } else {
    adding.value = Array.isArray(v) ? v : null
  }
}

function remove(h: Holiday) {
  const i = props.holidays.indexOf(h)
  if (i >= 0) props.holidays.splice(i, 1)
}

function sort() {
  props.holidays.sort((a, b) => a.from.localeCompare(b.from) || a.to.localeCompare(b.to))
}
</script>

<template>
  <Button :label="label" icon="pi pi-calendar" severity="secondary" outlined size="small" class="holidays-btn"
          aria-haspopup="dialog" @click="pop?.toggle($event)" />
  <Popover ref="pop">
    <div class="holidays">
      <div v-for="(h, i) in holidays" :key="i" class="row">
        <DatePicker :model-value="rangeOf(h)" selection-mode="range" date-format="d M yy" :manual-input="false"
                    size="small" :disabled="readonly" class="range" aria-label="Days"
                    @update:model-value="v => setRange(h, v as Date[])" @hide="dropDraft(h)" />
        <InputText v-model="h.name" placeholder="Name" size="small" :disabled="readonly" class="name" aria-label="Name" />
        <Button v-if="!readonly" icon="pi pi-times" text rounded size="small" severity="secondary" aria-label="Remove"
                @click="remove(h)" />
      </div>
      <p v-if="readonly && !holidays.length" class="none">None</p>
      <DatePicker v-if="!readonly" :model-value="adding" selection-mode="range" date-format="d M yy"
                  :manual-input="false" size="small" placeholder="Add holiday" class="range"
                  aria-label="Add holiday" @update:model-value="v => onAdd(v as Date[])" @hide="adding = null" />
    </div>
  </Popover>
</template>

<style scoped>
.holidays-btn { max-width: 14rem; }
.holidays-btn :deep(.p-button-label) { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-weight: 500; }
.holidays { display: flex; flex-direction: column; gap: 8px; }
.row { display: flex; align-items: center; gap: 8px; }
.range { width: 15rem; }
.name { width: 10rem; }
.none { margin: 0; color: var(--p-text-muted-color); }
</style>
