<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

/**
 * The whole plan in one strip, with a window for the part the timeline shows. Drag the window to move,
 * drag its edges to zoom, click anywhere to jump there.
 */
export interface OverviewBar { from: number; to: number; color: string; late: boolean }

const props = defineProps<{
  totalDays: number
  viewStart: number
  viewDays: number
  bars: OverviewBar[]
  marks: { day: number; kind: 'start' | 'today' }[]
}>()
const emit = defineEmits<{ view: [start: number, days: number] }>()

const H = 44
const el = ref<HTMLElement>()
const w = ref(800)
const k = computed(() => w.value / Math.max(1, props.totalDays))
const win = computed(() => {
  const left = Math.max(0, props.viewStart * k.value)
  const right = Math.min(w.value, (props.viewStart + props.viewDays) * k.value)
  return { left, width: Math.max(8, right - left) }
})
const barH = computed(() => Math.max(2, Math.min(6, (H - 10) / Math.max(1, props.bars.length) - 1)))

let drag: { mode: 'pan' | 'left' | 'right'; x: number; start: number; days: number; id: number } | null = null

function onDown(e: PointerEvent) {
  if (e.button !== 0 || !el.value) return
  const mode = (e.target as HTMLElement).dataset.handle as 'left' | 'right' | undefined
  let start = props.viewStart
  if (!mode && !(e.target as HTMLElement).closest('.ov-window')) {
    const rect = el.value.getBoundingClientRect()
    start = (e.clientX - rect.left) / k.value - props.viewDays / 2
    emit('view', start, props.viewDays)
  }
  drag = { mode: mode ?? 'pan', x: e.clientX, start, days: props.viewDays, id: e.pointerId }
  el.value.setPointerCapture(e.pointerId)
  e.preventDefault()
}

function onMove(e: PointerEvent) {
  if (!drag) return
  const d = (e.clientX - drag.x) / k.value
  if (drag.mode === 'pan') emit('view', drag.start + d, drag.days)
  else if (drag.mode === 'left') {
    const days = Math.max(5, drag.days - d)
    emit('view', drag.start + drag.days - days, days)
  } else emit('view', drag.start, Math.max(5, drag.days + d))
}

function onUp() {
  if (drag && el.value?.hasPointerCapture(drag.id)) el.value.releasePointerCapture(drag.id)
  drag = null
}

const observer = new ResizeObserver(() => { if (el.value) w.value = el.value.clientWidth })
onMounted(() => { if (el.value) { w.value = el.value.clientWidth; observer.observe(el.value) } })
onBeforeUnmount(() => observer.disconnect())
</script>

<template>
  <div ref="el" class="ov" :style="{ height: `${H}px` }" title="Overview: drag the window to move, drag its edges to zoom"
       @pointerdown="onDown" @pointermove="onMove" @pointerup="onUp" @pointercancel="onUp">
    <svg :width="w" :height="H">
      <rect v-for="(b, i) in bars" :key="i" :x="b.from * k" :y="5 + i * (barH + 1)" :width="Math.max(1, (b.to - b.from) * k)"
            :height="barH" :rx="Math.min(2, barH / 2)" :fill="b.color" :class="{ late: b.late }" />
      <line v-for="(m, i) in marks" :key="`m${i}`" :x1="m.day * k" :x2="m.day * k" y1="0" :y2="H" :class="`mark-${m.kind}`" />
    </svg>
    <div class="ov-shade" :style="{ left: 0, width: `${win.left}px` }" />
    <div class="ov-shade" :style="{ left: `${win.left + win.width}px`, right: 0 }" />
    <div class="ov-window" :style="{ left: `${win.left}px`, width: `${win.width}px` }">
      <span class="ov-handle left" data-handle="left" />
      <span class="ov-handle right" data-handle="right" />
    </div>
  </div>
</template>

<style scoped>
.ov { position: relative; cursor: pointer; user-select: none; touch-action: none; background: var(--p-content-hover-background); }
.ov svg { display: block; }
.ov rect { opacity: 0.8; }
.ov rect.late { stroke: var(--p-red-500); stroke-width: 1.5; }
.mark-start { stroke: var(--p-primary-color); stroke-dasharray: 3 2; }
.mark-today { stroke: var(--p-green-500); }
.ov-shade { position: absolute; top: 0; bottom: 0; background: color-mix(in srgb, var(--p-content-background) 55%, transparent); pointer-events: none; }
.ov-window {
  position: absolute;
  top: 1px;
  bottom: 1px;
  border: 2px solid var(--p-primary-color);
  border-radius: 6px;
  background: color-mix(in srgb, var(--p-primary-color) 8%, transparent);
  cursor: grab;
}
.ov-window:active { cursor: grabbing; }
.ov-handle { position: absolute; top: 0; bottom: 0; width: 10px; cursor: ew-resize; }
.ov-handle.left { left: -6px; }
.ov-handle.right { right: -6px; }
.ov-handle::after {
  content: '';
  position: absolute;
  top: 50%;
  left: 3px;
  width: 4px;
  height: 16px;
  margin-top: -8px;
  border-radius: 2px;
  background: var(--p-primary-color);
}
</style>
