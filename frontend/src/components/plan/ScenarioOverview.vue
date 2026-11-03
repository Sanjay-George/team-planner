<script setup lang="ts">
import { computed } from 'vue'
import type { PlanResult, RunDetail, ScenarioDoc } from '../../api'
import { changeList } from '../../lib/alternative'
import { formatDate } from '../../lib/format'
import { groupSizes, sameChanges, sizeOnDay, sizeRange } from '../../lib/teamSize'
import type { PlanStatus } from '../shell/StepBar.vue'
import ChangeTag from './ChangeTag.vue'
import { DAY_MS, utc } from './insights'
import { dayChange, deadlineRows, deadlinesMet, percent, teamShare } from './summary'

/** Base (slot 0) or a scenario, with its latest run. */
export interface OverviewPlan { slot: number; doc: ScenarioDoc; run: RunDetail | null; status: PlanStatus }

/**
 * Base and every scenario side by side, each scenario against Base, never against each other: a comparison table, the
 * project finish dates and the team load. A scenario that isn't up to date is greyed and never the best.
 */
const props = defineProps<{ base: OverviewPlan; scenarios: OverviewPlan[] }>()
/** Open Base (0) or a scenario on its Schedule step. */
const emit = defineEmits<{ open: [slot: number] }>()

const STATUS: Partial<Record<PlanStatus, string>> = { none: 'Not planned', stale: 'Out of date', solving: 'Planning…', failed: 'Failed' }

const plans = computed(() => [props.base, ...props.scenarios].map(p => ({
  ...p,
  name: p.slot ? p.doc.name : 'Base',
  color: p.slot ? `var(--plan-${p.slot})` : 'var(--side-a)',
  result: (p.run?.result ?? null) as PlanResult | null,
  dim: p.status !== 'ok',
})))
const a = computed(() => props.base.run?.result ?? null)
const holidays = computed(() => a.value?.holidays ?? props.base.doc.holidays)

/** The up-to-date scenario with the fewest missed deadlines, then the earliest finish; only among two or more. */
const best = computed(() => {
  const ranked = plans.value.filter(p => p.slot && !p.dim && p.result?.endDate).map(p => {
    const m = deadlinesMet(p.result!)
    return { slot: p.slot, missed: m.total - m.met, end: p.result!.endDate! }
  })
  if (ranked.length < 2) return null
  ranked.sort((x, y) => x.missed - y.missed || x.end.localeCompare(y.end))
  return ranked[0].slot
})

const MISSED_SHOWN = 3
function missed(r: PlanResult) {
  const late = deadlineRows(r).filter(d => d.late > 0)
  return { shown: late.slice(0, MISSED_SHOWN), more: Math.max(0, late.length - MISSED_SHOWN) }
}
const deadlineText = (r: PlanResult) => {
  const m = deadlinesMet(r)
  return m.total ? `${m.met} of ${m.total}` : 'none set'
}
const changes = computed(() => new Map(props.scenarios.map(s => [s.slot, changeList(props.base.doc, s.doc)])))

// ---- Project finish: a row per project, a dot per plan on one date axis ----

const finish = computed(() => {
  const start = props.base.doc.startDate
  const rows = props.base.doc.projects.map(p => ({
    key: p.key, name: p.name, color: p.color ?? 'var(--side-a)', priority: p.priority, deadline: p.deadline,
    dots: plans.value.flatMap(pl => {
      const at = pl.result?.projects.find(x => x.projectKey === p.key)?.finish
      return at ? [{ slot: pl.slot, name: pl.name, color: pl.color, dim: pl.dim, at }] : []
    }),
  }))
  const days = (d: string) => (utc(d) - utc(start)) / DAY_MS
  const last = Math.max(1, ...rows.flatMap(r => [...r.dots.map(d => days(d.at)), r.deadline ? days(r.deadline) : 0])) + 7
  const x = (d: string) => `${Math.max(0, Math.min(100, (days(d) / last) * 100))}%`
  const months: { at: string; label: string }[] = []
  const m = new Date(start + 'T00:00:00Z')
  m.setUTCDate(1)
  for (;;) {
    m.setUTCMonth(m.getUTCMonth() + 1)
    const iso = m.toISOString().slice(0, 10)
    if (days(iso) > last) break
    months.push({ at: x(iso), label: m.toLocaleDateString(undefined, { month: 'short', timeZone: 'UTC' }) })
  }
  return {
    months,
    rows: rows.map(r => {
      const xs = r.dots.map(d => days(d.at))
      return {
        ...r,
        deadlineX: r.deadline ? x(r.deadline) : null,
        span: xs.length > 1 ? { left: `${(Math.min(...xs) / last) * 100}%`, width: `${((Math.max(...xs) - Math.min(...xs)) / last) * 100}%` } : null,
        dots: r.dots.map(d => ({ ...d, x: x(d.at) })),
      }
    }),
  }
})

// ---- Team load: busy share and a small load curve per team and plan ----

const BUCKETS = 24
const SPARK_W = 64
const SPARK_H = 18

const teams = computed(() => {
  const seen = new Map<string, string>()
  for (const p of plans.value) for (const g of p.doc.groups) if (!seen.has(g.key)) seen.set(g.key, g.name)
  return [...seen].map(([key, name]) => ({ key, name }))
})
/** One day scale for every curve: up to the last plan's last working day. */
const horizon = computed(() => Math.max(1, ...plans.value.flatMap(p => p.result?.tasks.map(t => (t.endDay ?? 0) + 1) ?? [])))

function spark(r: PlanResult, key: string) {
  const g = r.groups.find(x => x.groupKey === key)
  if (!g) return ''
  const h = horizon.value
  const busy = new Array<number>(BUCKETS).fill(0)
  const size = new Array<number>(BUCKETS).fill(0)
  for (const s of g.load) {
    for (let day = s.fromDay; day <= Math.min(s.toDay, h - 1); day++) busy[Math.floor((day / h) * BUCKETS)] += s.people
  }
  for (let day = 0; day < h; day++) size[Math.floor((day / h) * BUCKETS)] += sizeOnDay(g, day)
  const pts = busy.map((v, i) => {
    const share = size[i] > 0 ? Math.min(1, v / size[i]) : 0
    return `${((i / (BUCKETS - 1)) * SPARK_W).toFixed(1)},${(SPARK_H - share * (SPARK_H - 1)).toFixed(1)}`
  }).join(' ')
  return pts
}

function loadCell(p: (typeof plans.value)[number], key: string) {
  const g = p.doc.groups.find(x => x.key === key)
  if (!g || !(Math.max(...groupSizes(g)) > 0) || !p.result) return null
  const o = props.base.doc.groups.find(x => x.key === key)
  const was = o ? sizeRange(groupSizes(o)) : '0', now = sizeRange(groupSizes(g))
  const moved = o?.capacity !== g.capacity || !sameChanges(o?.changes, g.changes)
  const resized = !p.slot ? null : was !== now ? `${was} → ${now}` : moved ? `${now}, other dates` : null
  const share = teamShare(p.result, key)
  const baseShare = a.value ? teamShare(a.value, key) : null
  const change = p.slot && share !== null && baseShare !== null ? Math.round(share * 100) - Math.round(baseShare * 100) : null
  return { resized, share, pts: spark(p.result, key), change }
}
</script>

<template>
  <div class="overview">
    <div class="ui-card">
      <table class="ui-table compare">
        <colgroup>
          <col class="metric">
          <col v-for="p in plans" :key="p.slot" :class="{ best: p.slot === best }">
        </colgroup>
        <thead>
          <tr>
            <th />
            <th v-for="p in plans" :key="p.slot">
              <button type="button" class="plan-head" @click="emit('open', p.slot)">
                <span class="pname"><i class="swatch" :style="{ background: p.color }" /><span class="ptext">{{ p.name }}</span></span>
                <span v-if="p.slot === best" class="ui-tag good">Best</span>
                <span v-else-if="STATUS[p.status]" class="ui-tag" :class="p.status === 'stale' ? 'warn' : p.status === 'failed' ? 'bad' : 'same'">
                  {{ STATUS[p.status] }}
                </span>
              </button>
            </th>
          </tr>
        </thead>
        <tbody>
          <tr>
            <td class="metric">Everything done</td>
            <td v-for="p in plans" :key="p.slot" :class="{ dim: p.dim }">
              <span v-if="p.result" class="value">
                <strong>{{ formatDate(p.result.endDate) || '—' }}</strong>
                <ChangeTag v-if="p.slot && a" :days="dayChange(a.endDate, p.result.endDate, holidays)" />
              </span>
              <span v-else class="muted">—</span>
            </td>
          </tr>
          <tr>
            <td class="metric">Deadlines met</td>
            <td v-for="p in plans" :key="p.slot" :class="{ dim: p.dim }">
              <template v-if="p.result">
                <strong>{{ deadlineText(p.result) }}</strong>
                <div v-for="d in missed(p.result).shown" :key="d.key" class="note">{{ d.name }} {{ d.late }} d late</div>
                <div v-if="missed(p.result).more" class="note">+{{ missed(p.result).more }} more</div>
              </template>
              <span v-else class="muted">—</span>
            </td>
          </tr>
          <tr>
            <td class="metric">Changes</td>
            <td v-for="p in plans" :key="p.slot">
              <span v-if="!p.slot" class="muted">—</span>
              <template v-else>
                <div v-for="c in changes.get(p.slot)" :key="c" class="change">{{ c }}</div>
                <span v-if="!changes.get(p.slot)?.length" class="muted">None yet</span>
              </template>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <div class="ui-card">
      <div class="ui-card-head">
        <h3>Project finish</h3>
        <span class="legend">
          <span v-for="p in plans" :key="p.slot"><i class="swatch" :style="{ background: p.color }" />{{ p.name }}</span>
          <span><i class="diamond" />Deadline</span>
        </span>
      </div>
      <div class="finish">
        <div class="frow axis">
          <span />
          <span class="track"><span v-for="m in finish.months" :key="m.at" class="month" :style="{ left: m.at }">{{ m.label }}</span></span>
        </div>
        <div v-for="r in finish.rows" :key="r.key" class="frow">
          <span class="fname"><span class="ui-dot" :style="{ background: r.color }" /><span class="ptext">{{ r.name }}</span><span class="prio">P{{ r.priority }}</span></span>
          <span class="track">
            <i v-for="m in finish.months" :key="m.at" class="tick" :style="{ left: m.at }" />
            <i v-if="r.span" class="span" :style="r.span" />
            <i v-if="r.deadlineX" v-tooltip.top="`Deadline ${formatDate(r.deadline)}`" class="diamond" :style="{ left: r.deadlineX }" />
            <i v-for="d in r.dots" :key="d.slot" v-tooltip.top="`${d.name}: ${formatDate(d.at)}`" class="dot" :class="{ dim: d.dim }"
               :style="{ left: d.x, '--c': d.color }" />
          </span>
        </div>
      </div>
    </div>

    <div class="ui-card">
      <div class="ui-card-head"><h3>Team load</h3></div>
      <table class="ui-table load">
        <colgroup>
          <col class="metric">
          <col v-for="p in plans" :key="p.slot">
        </colgroup>
        <thead>
          <tr>
            <th>Team</th>
            <th v-for="p in plans" :key="p.slot"><span class="pname"><i class="swatch" :style="{ background: p.color }" /><span class="ptext">{{ p.name }}</span></span></th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="t in teams" :key="t.key">
            <td class="metric">{{ t.name }}</td>
            <td v-for="p in plans" :key="p.slot" :class="{ dim: p.dim }">
              <template v-for="c in [loadCell(p, t.key)]" :key="0">
                <span v-if="!c" class="muted">—</span>
                <span v-else class="value">
                  <svg v-if="c.pts" class="spark" :width="SPARK_W" :height="SPARK_H" :viewBox="`0 0 ${SPARK_W} ${SPARK_H}`" aria-hidden="true">
                    <polygon :points="`0,${SPARK_H} ${c.pts} ${SPARK_W},${SPARK_H}`" :style="{ fill: p.color, fillOpacity: 0.18 }" />
                    <polyline :points="c.pts" :style="{ fill: 'none', stroke: p.color, strokeWidth: 1.5 }" />
                  </svg>
                  <strong v-if="c.share !== null">{{ percent(c.share) }}</strong>
                  <span v-if="c.change" class="muted">{{ c.change > 0 ? '+' : '−' }}{{ Math.abs(c.change) }}</span>
                  <span v-if="c.resized" class="ui-tag same">{{ c.resized }}</span>
                </span>
              </template>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </div>
</template>

<style scoped>
.overview { display: flex; flex-direction: column; gap: 12px; }
.ui-table { table-layout: fixed; }
.ui-table td { vertical-align: top; }
col.metric { width: 150px; }
col.best { background: color-mix(in srgb, var(--good-soft) 70%, transparent); }
td.metric { color: var(--p-text-muted-color); }
.compare thead th { text-transform: none; letter-spacing: 0; font-size: 0.875rem; color: var(--p-text-color); border-top: 0; }
.plan-head {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  width: 100%;
  padding: 0;
  font: inherit;
  font-weight: 600;
  text-align: left;
  color: inherit;
  background: none;
  border: 0;
  cursor: pointer;
}
.plan-head:hover .ptext { text-decoration: underline; text-underline-offset: 3px; }
.plan-head:focus-visible { outline: var(--focus); outline-offset: 2px; }
.pname { display: inline-flex; align-items: center; gap: 7px; max-width: 100%; min-width: 0; }
.ptext { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.load thead th .pname { text-transform: none; letter-spacing: 0; font-size: 0.8rem; color: var(--p-text-color); }
.swatch { flex: none; width: 9px; height: 9px; border-radius: 1px; }
.value { display: inline-flex; align-items: center; flex-wrap: wrap; gap: 8px; }
strong { font-weight: 600; }
.note { font-size: 0.8rem; color: var(--p-text-muted-color); white-space: normal; }
.change { white-space: normal; }
.muted { color: var(--p-text-muted-color); }
.dim { opacity: 0.45; }

.legend { display: flex; flex-wrap: wrap; gap: 14px; margin-left: auto; font-size: 0.8rem; color: var(--p-text-muted-color); }
.legend > span { display: inline-flex; align-items: center; gap: 6px; }
.finish { padding: 0 16px 12px; }
.frow { display: grid; grid-template-columns: minmax(0, 200px) 1fr; align-items: center; gap: 12px; height: 36px; border-top: 1px solid var(--p-content-border-color); }
.frow.axis { height: 22px; border-top: 0; font-size: 0.72rem; color: var(--p-text-muted-color); }
.fname { display: flex; align-items: center; min-width: 0; }
.prio { margin-left: 6px; font-size: 0.72rem; color: var(--p-text-muted-color); }
.track { position: relative; height: 100%; }
.month { position: absolute; top: 4px; transform: translateX(-50%); }
.tick { position: absolute; top: 0; bottom: 0; width: 1px; background: var(--p-content-border-color); }
.span { position: absolute; top: 50%; height: 1px; background: var(--p-text-muted-color); opacity: 0.6; }
.dot {
  position: absolute;
  top: 50%;
  width: 10px;
  height: 10px;
  margin: -5px 0 0 -5px;
  background: var(--c);
  border: 1.5px solid var(--p-content-background);
  border-radius: 1px;
}
.dot.dim { background: var(--p-content-background); border: 2px solid var(--c); opacity: 0.6; }
.diamond { display: inline-block; width: 7px; height: 7px; background: var(--p-text-color); transform: rotate(45deg); }
.track .diamond { position: absolute; top: 50%; width: 8px; height: 8px; margin: -4px 0 0 -4px; }
.spark { display: block; flex: none; }
</style>
