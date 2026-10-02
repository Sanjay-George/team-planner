<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Timeline } from 'vis-timeline/standalone'
import 'vis-timeline/styles/vis-timeline-graph2d.min.css'
import type { PlanResult, ScenarioDoc } from '../api'

const props = defineProps<{ result: PlanResult; doc: ScenarioDoc }>()
const el = ref<HTMLElement>()
let timeline: Timeline | null = null

function nextDay(date: string) {
  const d = new Date(date + 'T00:00:00')
  d.setDate(d.getDate() + 1)
  return d
}

function data() {
  const groupNames = new Map(props.doc.groups.map(g => [g.id, g.name]))
  const projects = new Map(props.doc.projects.map(p => [p.id, p]))
  const groups = props.result.projects.map(p => ({ id: p.projectId, content: `P${p.priority} ${p.name}` }))
  const items: any[] = props.result.tasks
    .filter(t => t.start && t.end)
    .map(t => ({
      id: t.taskId,
      group: t.projectId,
      content: t.name,
      start: new Date(t.start + 'T00:00:00'),
      end: nextDay(t.end!),
      style: `background:${projects.get(t.projectId)?.color ?? '#888'};color:#fff;border-color:#333`,
      title: [t.name, `${t.start} → ${t.end}`,
        ...t.allocations.map(a => `${groupNames.get(a.groupId)}: ${a.fte} FTE, ${a.from} → ${a.to}`)].join('<br>'),
    }))
  for (const p of props.result.projects) {
    if (p.deadline) {
      items.push({
        id: `deadline-${p.projectId}`, group: p.projectId, type: 'point',
        content: p.lateDays ? `deadline (${p.lateDays}d late)` : 'deadline',
        start: new Date(p.deadline + 'T00:00:00'),
        className: p.lateDays ? 'late' : '',
      })
    }
  }
  return { groups, items }
}

onMounted(() => {
  const { groups, items } = data()
  timeline = new Timeline(el.value!, items, groups, { stack: true, orientation: 'top', zoomKey: 'ctrlKey' })
})

watch(() => props.result, () => {
  const { groups, items } = data()
  timeline?.setGroups(groups as any)
  timeline?.setItems(items as any)
})

onBeforeUnmount(() => timeline?.destroy())
</script>

<template>
  <div ref="el" />
</template>
