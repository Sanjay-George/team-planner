<script setup lang="ts">
import { computed } from 'vue'
import VChart from 'vue-echarts'
import { use } from 'echarts/core'
import { LineChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent, MarkLineComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { PlanResult } from '../api'

use([LineChart, GridComponent, LegendComponent, TooltipComponent, MarkLineComponent, CanvasRenderer])

const props = defineProps<{ result: PlanResult }>()

/** Working-day dates from the plan start, matching the backend's day indices. */
function workingDates(start: string, count: number) {
  const out: string[] = []
  const d = new Date(start + 'T00:00:00Z')
  while (out.length < count) {
    const w = d.getUTCDay()
    if (w !== 0 && w !== 6) out.push(d.toISOString().slice(0, 10))
    d.setUTCDate(d.getUTCDate() + 1)
  }
  return out
}

const option = computed(() => {
  const r = props.result
  const lastDay = Math.max(0, ...r.groups.flatMap(g => g.load.map(s => s.toDay)))
  const dates = workingDates(r.startDate, lastDay + 1)
  const series = r.groups.map(g => {
    const values = new Array(lastDay + 1).fill(0)
    for (const s of g.load) {
      for (let d = s.fromDay; d <= s.toDay; d++) values[d] = s.fte
    }
    return {
      name: g.name,
      type: 'line',
      step: 'start',
      showSymbol: false,
      data: values.map(v => (g.capacity > 0 ? Math.round((v / g.capacity) * 100) : 0)),
    }
  })
  return {
    tooltip: { trigger: 'axis', valueFormatter: (v: number) => `${v}%` },
    legend: {},
    grid: { left: 50, right: 20, top: 40, bottom: 30 },
    xAxis: { type: 'category', data: dates },
    yAxis: { type: 'value', max: 100, axisLabel: { formatter: '{value}%' } },
    series,
  }
})
</script>

<template>
  <v-chart :option="option" autoresize style="height: 260px" />
</template>
