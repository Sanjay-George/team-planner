<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import Button from 'primevue/button'
import type { ScenarioSummary } from '../api'
import { formatDate } from '../lib/format'
import ChangeTag from '../components/plan/ChangeTag.vue'
import { dayChange } from '../components/plan/summary'
import { DAY_MS, utc } from '../components/plan/insights'
import { useScenarioList } from '../store'

/** Every plan as a card with its latest result: finish date, deadlines, freshness and B's change. */
const list = useScenarioList()
const router = useRouter()
const busy = ref(false)
const query = ref('')
const searchOpen = ref(false)
const searchInput = ref<HTMLInputElement>()

onMounted(() => void list.refresh())

async function start() {
  busy.value = true
  try {
    await router.push({ path: `/scenarios/${await list.create()}`, query: { new: '1' } })
  } finally {
    busy.value = false
  }
}

function openSearch() {
  searchOpen.value = true
  nextTick(() => searchInput.value?.focus())
}
function closeSearch() {
  query.value = ''
  searchOpen.value = false
}

const plans = computed(() => {
  const q = query.value.trim().toLowerCase()
  return list.items.filter(s => !q || s.name.toLowerCase().includes(q))
})

const relative = new Intl.RelativeTimeFormat(undefined, { numeric: 'auto' })
function updated(at: string) {
  const days = Math.round((utc(new Date().toISOString().slice(0, 10)) - utc(at.slice(0, 10))) / DAY_MS)
  return `Updated ${days < 7 ? relative.format(-days, 'day') : formatDate(at.slice(0, 10))}`
}

function status(s: ScenarioSummary) {
  const l = s.latest
  if (l?.status === 'SOLVING') return { tone: 'same', text: 'Planning' }
  if (!l) return { tone: 'same', text: 'Not planned' }
  return l.stale ? { tone: 'old', text: 'Out of date' } : { tone: 'good', text: 'Up to date' }
}

/** One bar per project in priority order, on a scale from the plan start to the last finish or deadline. */
function mini(s: ScenarioSummary) {
  const ps = [...(s.latest?.projects ?? [])].sort((a, b) => a.priority - b.priority)
  const from = utc(s.startDate)
  const days = (d: string) => (utc(d) - from) / DAY_MS
  const end = Math.max(1, ...ps.flatMap(p => [p.finish, p.deadline].filter(Boolean).map(d => days(d!) + 1)))
  const pct = (n: number) => `${Math.min(100, Math.max(0, (n / end) * 100))}%`
  return ps.map(p => ({
    key: p.key, color: p.color ?? 'var(--side-a)',
    left: p.start ? pct(days(p.start)) : '0%',
    width: p.start && p.finish ? pct(days(p.finish) + 1 - days(p.start)) : '0%',
    deadline: p.deadline ? `min(${pct(days(p.deadline) + 1)}, calc(100% - 8px))` : null, late: !!p.lateDays,
  }))
}

const plural = (n: number, word: string) => `${n} ${word}${n === 1 ? '' : 's'}`
</script>

<template>
  <div class="home">
    <header class="head">
      <h1>Plans</h1>
      <span class="spacer" />
      <span v-if="searchOpen" class="search">
        <i class="pi pi-search" />
        <input ref="searchInput" v-model="query" placeholder="Find a plan" aria-label="Find a plan" @keydown.esc.prevent="closeSearch" />
        <button type="button" class="search-x" aria-label="Close search" @click="closeSearch"><i class="pi pi-times" /></button>
      </span>
      <Button v-else v-tooltip.bottom="'Find a plan'" icon="pi pi-search" text rounded severity="secondary" aria-label="Find a plan"
              @click="openSearch" />
      <Button label="New plan" icon="pi pi-plus" :loading="busy" @click="start" />
    </header>

    <div class="grid">
      <router-link v-for="s in plans" :key="s.id" :to="`/scenarios/${s.id}${s.latest ? '/plan' : ''}`" class="ui-card plan">
        <div class="top">
          <div class="title">
            <h3>{{ s.name || 'Unnamed plan' }}</h3>
            <small>{{ updated(s.updatedAt) }}</small>
          </div>
          <span class="ui-tag status" :class="status(s).tone">{{ status(s).text }}</span>
        </div>

        <div class="mini" :class="{ empty: !s.latest }">
          <div v-for="b in mini(s)" :key="b.key" class="mini-row">
            <i :style="{ left: b.left, width: b.width, background: b.color }" />
            <b v-if="b.deadline" :class="{ late: b.late }" :style="{ left: b.deadline }" />
          </div>
        </div>

        <div class="facts">
          <div><span>Everything done</span><strong>{{ formatDate(s.latest?.endDate) || '—' }}</strong></div>
          <div>
            <span>Deadlines</span>
            <strong v-if="!s.latest">—</strong>
            <strong v-else-if="!s.latest.deadlinesTotal" class="muted">none set</strong>
            <strong v-else :class="s.latest.deadlinesMet < s.latest.deadlinesTotal ? 'bad' : 'good'">
              {{ s.latest.deadlinesMet }} of {{ s.latest.deadlinesTotal }} met
            </strong>
          </div>
        </div>

        <div class="foot">
          <span>{{ plural(s.projectCount, 'project') }} · {{ plural(s.taskCount, 'task') }} · {{ plural(s.teamCount, 'team') }}</span>
          <span class="spacer" />
          <span class="ab ab-b">B</span>
          <ChangeTag v-if="s.latest?.endDate && s.alternativeEndDate" :days="dayChange(s.latest.endDate, s.alternativeEndDate)" />
          <span v-else class="muted">not planned</span>
        </div>
      </router-link>

      <button v-if="!query" type="button" class="new" :disabled="busy" @click="start"><i class="pi pi-plus" /> New plan</button>
    </div>
    <p v-if="query && !plans.length" class="muted">No plan matches "{{ query }}".</p>
  </div>
</template>

<style scoped>
.home { max-width: 1120px; margin: 0 auto; }
.head { display: flex; align-items: center; gap: 8px; min-height: 44px; margin-bottom: 12px; }
h1 { margin: 0; font-size: 1.25rem; font-weight: 650; letter-spacing: -0.01em; }
.spacer { flex: 1; }
.search {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  width: 15rem;
  height: 2.25rem;
  padding: 0 4px 0 10px;
  border: 1px solid var(--p-primary-color);
  border-radius: var(--p-border-radius-md);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--p-primary-color) 25%, transparent);
  color: var(--p-text-muted-color);
}
.search .pi { font-size: 0.8rem; }
.search input { flex: 1; min-width: 0; font: inherit; color: var(--p-text-color); background: transparent; border: 0; outline: 0; }
.search-x { display: grid; place-items: center; padding: 4px; color: inherit; background: transparent; border: 0; border-radius: 4px; cursor: pointer; }
.grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14px; }
@media (max-width: 1000px) { .grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 640px) { .grid { grid-template-columns: minmax(0, 1fr); } }
.plan { display: flex; flex-direction: column; gap: 12px; padding: 14px 16px; color: inherit; text-decoration: none; transition: border-color 0.15s; }
.plan:hover { border-color: var(--accent); }
.plan:focus-visible { outline: 3px solid color-mix(in srgb, var(--p-primary-color) 50%, transparent); outline-offset: 0; }
.top { display: flex; align-items: flex-start; gap: 8px; }
.title { min-width: 0; }
.title h3 { margin: 0; overflow: hidden; font-size: 0.95rem; font-weight: 600; white-space: nowrap; text-overflow: ellipsis; }
.title small { display: block; font-size: 0.78rem; color: var(--p-text-muted-color); }
.status { margin-left: auto; }
.ui-tag.old { color: var(--warn-ink); background: var(--warn-soft); }
.mini {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-height: 43px;
  padding: 7px 0;
  border-top: 1px solid var(--p-content-border-color);
  border-bottom: 1px solid var(--p-content-border-color);
}
.mini.empty { background: repeating-linear-gradient(135deg, transparent 0 6px, color-mix(in srgb, var(--p-content-border-color) 50%, transparent) 6px 7px); }
.mini-row { position: relative; height: 7px; }
.mini-row i { position: absolute; top: 0; height: 7px; border-radius: 3px; }
.mini-row b { position: absolute; top: 0; width: 7px; height: 7px; transform: rotate(45deg); background: var(--p-text-color); }
.mini-row b.late { background: var(--bad); }
.facts { display: grid; grid-template-columns: 1fr 1fr; gap: 6px 12px; font-size: 0.85rem; }
.facts span { display: block; font-size: 0.75rem; color: var(--p-text-muted-color); }
.facts strong { font-weight: 600; font-variant-numeric: tabular-nums; }
.good { color: var(--good); }
.bad { color: var(--bad); }
.muted { color: var(--p-text-muted-color); font-weight: 400; }
.foot { display: flex; align-items: center; gap: 6px; font-size: 0.78rem; color: var(--p-text-muted-color); }
.new {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 220px;
  font: inherit;
  font-weight: 600;
  color: var(--p-text-muted-color);
  background: transparent;
  border: 1.5px dashed var(--p-content-border-color);
  border-radius: var(--p-border-radius-xl);
  cursor: pointer;
}
.new:hover { color: var(--p-text-color); border-color: var(--accent); }
.new .pi { margin-right: 6px; color: var(--accent); }
</style>
