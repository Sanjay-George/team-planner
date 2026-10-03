<script setup lang="ts">
import { computed } from 'vue'
import VChart from 'vue-echarts'
import { use } from 'echarts/core'
import { LineChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent, MarkLineComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { PlanResult } from '../api'
import { isDark } from '../theme'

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

/** echarts draws on a canvas, so it needs the theme's colours as values. */
function token(name: string) {
  return getComputedStyle(document.documentElement).getPropertyValue(name).trim()
}

const option = computed(() => {
  void isDark.value // recompute when the colour mode changes
  const text = token('--p-text-color')
  const muted = token('--p-text-muted-color')
  const border = token('--p-content-border-color')
  const r = props.result
  const lastDay = Math.max(0, ...r.groups.flatMap(g => g.load.map(s => s.toDay)))
  const dates = workingDates(r.startDate, lastDay + 1)
  const series = r.groups.map(g => {
    const values = new Array(lastDay + 1).fill(0)
    for (const s of g.load) {
      for (let d = s.fromDay; d <= s.toDay; d++) values[d] = s.people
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
    // Readable on light and dark backgrounds (echarts' default palette has a near-black entry).
    color: ['#6366f1', '#f59e0b', '#10b981', '#ef4444', '#06b6d4', '#a855f7', '#ec4899', '#84cc16'],
    textStyle: { color: text },
    tooltip: {
      trigger: 'axis',
      valueFormatter: (v: number) => `${v}%`,
      backgroundColor: token('--p-content-background'),
      borderColor: border,
      textStyle: { color: text },
    },
    legend: { top: 0, textStyle: { color: text, fontSize: 14 } },
    grid: { left: 8, right: 20, top: 36, bottom: 8, containLabel: true },
    xAxis: {
      type: 'category',
      data: dates,
      axisLabel: { color: muted, fontSize: 13 },
      axisLine: { lineStyle: { color: border } },
    },
    yAxis: {
      type: 'value',
      max: 100,
      axisLabel: { formatter: '{value}%', color: muted, fontSize: 13 },
      splitLine: { lineStyle: { color: border } },
    },
    series,
  }
})
</script>

<template>
  <v-chart :option="option" autoresize style="height: 300px" />
</template>
