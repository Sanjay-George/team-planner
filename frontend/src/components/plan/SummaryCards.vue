<script setup lang="ts">
import { computed } from 'vue'
import type { PlanResult, ScenarioDoc } from '../../api'
import { formatDate } from '../../lib/format'
import ChangeTag from './ChangeTag.vue'
import { busiestTeam, dayChange, deadlineRows, deadlinesMet, percent, teamShare } from './summary'

/** The four headline numbers of a plan. With {@code b}, each shows A → B and the change. */
const props = defineProps<{ a: PlanResult; doc: ScenarioDoc; b?: PlanResult | null }>()
/** Jump to the section a card sums up. */
const emit = defineEmits<{ show: ['projects' | 'deadlines' | 'load'] }>()

const cmp = computed(() => !!props.b)
const shortDate = (d: string | null) => (d ? new Date(d + 'T00:00:00Z').toLocaleDateString(undefined, { day: 'numeric', month: 'short', timeZone: 'UTC' }) : '—')

/** How many of A's tasks B leaves out. */
const outOfB = computed(() => {
  if (!props.b) return 0
  const inB = new Set(props.b.tasks.map(t => t.taskKey))
  return props.a.tasks.filter(t => !inB.has(t.taskKey)).length
})

const deadlines = computed(() => ({ a: deadlinesMet(props.a), b: props.b ? deadlinesMet(props.b) : null }))
/** A's deadlines on tasks and projects B leaves out. */
const deadlinesOut = computed(() => {
  if (!props.b) return 0
  const inB = new Set([...props.b.tasks.map(t => t.taskKey), ...props.b.projects.map(p => p.projectKey)])
  return deadlineRows(props.a).filter(d => !inB.has(d.key)).length
})
const deadlineText = (m: { met: number; total: number }) => (m.total ? `${m.met} of ${m.total}` : 'none set')
const deadlineTextB = computed(() => (!deadlines.value.b?.total && deadlinesOut.value ? 'none left' : deadlineText(deadlines.value.b!)))

/** B setting, dropping or leaving out deadlines, or else meeting more or fewer of them. */
const deadlineTag = computed(() => {
  const { a, b } = deadlines.value
  if (!b) return null
  const plural = (n: number) => `${n} deadline${n === 1 ? '' : 's'}`
  if (b.total !== a.total) {
    const fewer = a.total - b.total
    return {
      tone: 'same',
      text: fewer < 0 ? `B adds ${plural(-fewer)}` : fewer === deadlinesOut.value ? `${plural(fewer)} left out` : `B drops ${plural(fewer)}`,
    }
  }
  if (b.met !== a.met) return { tone: b.met > a.met ? 'good' : 'bad', text: `${b.met > a.met ? '+' : '−'}${Math.abs(b.met - a.met)} met` }
  return null
})

const busiest = computed(() => {
  const top = busiestTeam(props.a)
  return top && { key: top.key, name: top.name, a: top.share, b: props.b ? teamShare(props.b, top.key) : null }
})

/** Every other team's busy share, busiest first; B's next to A's in Compare. */
const otherTeams = computed(() => props.a.groups
  .filter(g => g.groupKey !== busiest.value?.key)
  .map(g => ({ key: g.groupKey, name: g.name, a: teamShare(props.a, g.groupKey), b: props.b ? teamShare(props.b, g.groupKey) : null }))
  .sort((x, y) => (y.a ?? 0) - (x.a ?? 0)))
const barW = (share: number | null) => `${Math.min(100, Math.round((share ?? 0) * 100))}%`

/** One row per project, finish day on a scale shared by A and B. */
const finishes = computed(() => {
  const byKey = new Map((props.b?.projects ?? []).map(p => [p.projectKey, p]))
  const rows = props.a.projects.map(p => {
    const q = byKey.get(p.projectKey)
    return {
      key: p.projectKey, name: p.name,
      color: props.doc.projects.find(x => x.key === p.projectKey)?.color ?? 'var(--side-a)',
      a: p.finishDay, b: q?.finishDay ?? null, finish: p.finish, change: dayChange(p.finish, q?.finish, props.a.holidays), out: !q,
    }
  })
  const max = Math.max(1, ...rows.flatMap(r => [r.a ?? 0, r.b ?? 0])) + 1
  return { rows, at: (day: number) => `${(day / max) * 100}%` }
})
</script>

<template>
  <div class="cards">
    <div class="ui-card stat done">
      <div class="label ui-label">Everything done</div>
      <div class="value">
        <template v-if="cmp"><span class="from">{{ shortDate(a.endDate) }} →</span><span class="to">{{ formatDate(b!.endDate) || '—' }}</span></template>
        <span v-else class="to">{{ formatDate(a.endDate) || '—' }}</span>
      </div>
      <ChangeTag v-if="cmp" :days="dayChange(a.endDate, b!.endDate, a.holidays)" long />
      <span v-if="outOfB" class="without">B without {{ outOfB }} {{ outOfB === 1 ? 'task' : 'tasks' }}</span>
      <button type="button" class="card-link" @click="emit('show', 'projects')">Projects <i class="pi pi-arrow-down" /></button>
    </div>

    <div class="ui-card stat deadlines">
      <div class="label ui-label">Deadlines met</div>
      <div class="value">
        <template v-if="cmp"><span class="from">{{ deadlineText(deadlines.a) }} →</span><span class="to">{{ deadlineTextB }}</span></template>
        <span v-else class="to" :class="{ bad: deadlines.a.met < deadlines.a.total }">{{ deadlineText(deadlines.a) }}</span>
      </div>
      <span v-if="deadlineTag" class="ui-tag" :class="deadlineTag.tone">{{ deadlineTag.text }}</span>
      <button v-if="deadlines.a.total || deadlines.b?.total" type="button" class="card-link" @click="emit('show', 'deadlines')">
        Deadlines <i class="pi pi-arrow-down" />
      </button>
    </div>

    <div class="ui-card busy">
      <div class="stat">
        <div class="label ui-label">Busiest team</div>
        <div v-if="busiest" class="value">
          <template v-if="cmp"><span class="from">{{ busiest.name }} {{ percent(busiest.a) }} →</span><span class="to">{{ percent(busiest.b) }}</span></template>
          <span v-else class="to">{{ busiest.name }} {{ percent(busiest.a) }}</span>
        </div>
        <div v-else class="value"><span class="to">—</span></div>
        <button type="button" class="card-link" @click="emit('show', 'load')">Team load <i class="pi pi-arrow-down" /></button>
      </div>
      <div v-if="otherTeams.length" class="teams">
        <div v-for="t in otherTeams" :key="t.key" class="trow">
          <span class="tname" :title="t.name">{{ t.name }}</span>
          <span class="bar">
            <i :class="cmp ? 'b' : 'one'" :style="{ width: barW(cmp ? t.b : t.a) }" />
            <b v-if="cmp && t.a !== null" class="tick" :style="{ left: barW(t.a) }" />
          </span>
          <span class="tval">{{ cmp ? `${percent(t.a)} → ${percent(t.b)}` : percent(t.a) }}</span>
        </div>
      </div>
    </div>

    <div class="ui-card finish">
      <div class="label ui-label">
        Project finish
        <template v-if="cmp">
          <span class="key"><i class="kdot" style="background: var(--side-a)" />A</span>
          <span class="key"><i class="kdot" style="background: var(--side-b)" />B</span>
        </template>
      </div>
      <div class="frows">
        <div v-for="r in finishes.rows" :key="r.key" class="frow">
          <span class="fname" :title="r.name"><span class="ui-dot" :style="{ background: r.color }" />{{ r.name }}</span>
          <span class="line">
            <template v-if="cmp">
              <i v-if="r.a !== null && r.b !== null" class="span"
                 :style="{ left: finishes.at(Math.min(r.a, r.b)), width: finishes.at(Math.abs(r.a - r.b)) }" />
              <b v-if="r.a !== null" class="dot a" :style="{ left: finishes.at(r.a) }" />
              <b v-if="r.b !== null" class="dot b" :style="{ left: finishes.at(r.b) }" />
            </template>
            <b v-else-if="r.a !== null" class="dot" :style="{ left: finishes.at(r.a), background: r.color }" />
          </span>
          <span class="fval">
            <span v-if="cmp && r.out" class="muted">not in B</span>
            <ChangeTag v-else-if="cmp" :days="r.change" hide-same />
            <span v-else class="muted">{{ shortDate(r.finish) }}</span>
          </span>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
/* Left half: the three numbers in two rows. Right half: project finish at full height. */
.cards {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr)) minmax(0, 2fr);
  grid-template-areas: 'done deadlines finish' 'busy busy finish';
  gap: 12px;
}
@media (max-width: 1100px) {
  .cards { grid-template-columns: repeat(2, minmax(0, 1fr)); grid-template-areas: 'done deadlines' 'busy busy' 'finish finish'; }
}
.done { grid-area: done; }
.deadlines { grid-area: deadlines; }
.busy { grid-area: busy; display: flex; gap: 24px; }
.finish { grid-area: finish; }
.stat { display: flex; flex-direction: column; align-items: flex-start; gap: 4px; padding: 14px 16px; }
.busy .stat { flex: none; min-width: 9rem; padding-right: 0; }
.teams { flex: 1; min-width: 0; display: flex; flex-direction: column; justify-content: center; gap: 6px; padding: 12px 16px 12px 0; }
.trow { display: grid; grid-template-columns: minmax(0, 7rem) 1fr auto; align-items: center; gap: 10px; font-size: 0.78rem; }
.tname { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; color: var(--p-text-muted-color); }
.bar { position: relative; height: 6px; border-radius: var(--radius); background: var(--p-content-hover-background); }
.bar i { position: absolute; top: 0; bottom: 0; left: 0; border-radius: var(--radius); }
.bar i.one { background: color-mix(in srgb, var(--p-primary-color) 70%, transparent); }
.bar i.b { background: var(--side-b); }
.bar .tick { position: absolute; top: -3px; width: 2px; height: 12px; margin-left: -1px; border-radius: 1px; background: var(--side-a); }
.tval { font-variant-numeric: tabular-nums; text-align: right; }
.label { display: flex; align-items: center; gap: 12px; }
.value { display: flex; flex-wrap: wrap; align-items: baseline; gap: 6px; font-variant-numeric: tabular-nums; }
.from { font-size: 0.85rem; color: var(--p-text-muted-color); }
.to { font-size: 1.375rem; font-weight: 600; letter-spacing: -0.02em; }
.to.bad { color: var(--bad); }
.card-link {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  margin-top: auto;
  padding: 6px 0 0;
  font: inherit;
  font-size: 0.8rem;
  font-weight: 500;
  color: var(--accent-ink);
  background: none;
  border: 0;
  cursor: pointer;
}
.card-link:hover { text-decoration: underline; text-underline-offset: 3px; }
.card-link:focus-visible { outline: var(--focus); border-radius: var(--radius); }
.card-link .pi { font-size: 0.7rem; transition: transform 0.15s; }
.card-link:hover .pi { transform: translateY(2px); }
.finish { display: flex; flex-direction: column; padding: 14px 16px; }
.finish .label { margin-bottom: 6px; }
.frows { flex: 1; display: flex; flex-direction: column; justify-content: space-evenly; }
.key { display: inline-flex; align-items: center; gap: 5px; font-weight: 500; letter-spacing: 0; text-transform: none; }
.kdot { display: inline-block; width: 8px; height: 8px; border-radius: calc(var(--radius) / 2); }
.frow { display: grid; grid-template-columns: minmax(0, 170px) 1fr 64px; align-items: center; gap: 10px; height: 22px; font-size: 0.8rem; }
.fname { display: flex; align-items: center; min-width: 0; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.line { position: relative; height: 100%; }
.line::before { content: ''; position: absolute; top: 50%; left: 0; right: 0; border-top: 1px dashed var(--p-content-border-color); }
.span { position: absolute; top: 50%; height: 2px; margin-top: -1px; background: var(--p-text-muted-color); opacity: 0.5; }
.dot { position: absolute; top: 50%; width: 9px; height: 9px; margin: -4.5px 0 0 -4.5px; border-radius: calc(var(--radius) / 2); }
.dot.a { background: var(--side-a); }
.dot.b { background: var(--side-b); }
.fval { text-align: right; font-variant-numeric: tabular-nums; }
.muted { color: var(--p-text-muted-color); }
.without { font-size: 0.78rem; color: var(--p-text-muted-color); }
</style>
