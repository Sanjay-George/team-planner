<script setup lang="ts">
import { computed, ref } from 'vue'
import Button from 'primevue/button'
import Popover from 'primevue/popover'
import type { Section } from '../../lib/routes'
import type { Issue } from '../../lib/validate'

export type PlanStatus = 'none' | 'ok' | 'stale' | 'solving' | 'failed'

/**
 * The two steps of a plan, Input and Plan, with the Plan button on the seam between them. While solving the button
 * turns into Stop, which keeps the best plan found so far.
 */
const props = defineProps<{
  section: Section
  compare: boolean
  solving: boolean
  elapsed: number
  status: PlanStatus
  /** Why the status is what it is, for its tooltip. */
  statusText: string
  /** Input problems that stop the inputs from being saved. */
  issues: Issue[]
  serverErrors: string[]
}>()
const emit = defineEmits<{ select: [Section]; plan: []; stop: []; issue: [Issue] }>()

const problems = ref<InstanceType<typeof Popover>>()
const count = computed(() => props.issues.length + props.serverErrors.length)

function pick(i: Issue) {
  problems.value?.hide()
  emit('issue', i)
}

const ICONS: Record<Exclude<PlanStatus, 'none'>, string> = {
  ok: 'pi pi-check-circle',
  stale: 'pi pi-exclamation-triangle',
  solving: 'pi pi-spin pi-spinner',
  failed: 'pi pi-times-circle',
}
</script>

<template>
  <nav class="steps" aria-label="Steps">
    <div class="step" :class="{ on: section === 'input' }" @click="emit('select', 'input')">
      <button type="button" class="step-btn" :aria-current="section === 'input' ? 'step' : undefined">
        <span class="n">1</span><span class="label">Input</span>
      </button>
      <button v-if="count" v-tooltip.bottom="'Not saved until fixed'" type="button" class="badge"
              :aria-label="`${count} ${count === 1 ? 'problem' : 'problems'}`" @click.stop="problems?.toggle($event)">
        {{ count }}
      </button>
    </div>
    <div class="seam">
      <Button v-if="solving" v-tooltip.bottom="'Stop and keep the best plan so far'" severity="secondary" outlined class="seam-btn"
              @click="emit('stop')">
        <i class="pi pi-stop-circle stop-icon" /><span>Stop · <span class="elapsed">{{ elapsed }}</span> s</span>
      </Button>
      <Button v-else :label="compare ? 'Plan A & B' : 'Plan'" icon="pi pi-play" class="seam-btn" @click="emit('plan')" />
    </div>
    <div class="step plan" :class="{ on: section === 'plan' }" @click="emit('select', 'plan')">
      <button type="button" class="step-btn" :aria-current="section === 'plan' ? 'step' : undefined">
        <span class="n">2</span><span class="label">Plan</span>
      </button>
      <i v-if="status !== 'none'" v-tooltip.bottom="statusText" :class="[ICONS[status], `st-${status}`]" class="status"
         :aria-label="statusText" role="img" />
    </div>
  </nav>

  <Popover ref="problems">
    <ul class="problems">
      <li v-for="(i, n) in issues" :key="n">
        <button type="button" @click="pick(i)"><strong>{{ i.where }}</strong> {{ i.message }}</button>
      </li>
      <li v-for="e in serverErrors" :key="e" class="server">{{ e }}</li>
    </ul>
  </Popover>
</template>

<style scoped>
.steps {
  display: flex;
  align-items: stretch;
  margin: 4px 0 16px;
  border-bottom: 1px solid var(--p-content-border-color);
}
.step {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 14px;
  margin-bottom: -1px;
  font: inherit;
  text-align: left;
  color: var(--p-text-muted-color);
  background: transparent;
  border: 0;
  border-bottom: 2px solid transparent;
  border-radius: var(--p-border-radius-md) var(--p-border-radius-md) 0 0;
  cursor: pointer;
  transition: color 0.15s, background-color 0.15s;
}
.step:hover { color: var(--p-text-color); background: var(--p-content-hover-background); }
.step:has(.step-btn:focus-visible) { outline: 3px solid color-mix(in srgb, var(--p-primary-color) 50%, transparent); outline-offset: -3px; }
.step-btn { display: flex; align-items: center; gap: 10px; padding: 0; font: inherit; color: inherit; background: none; border: 0; outline: none; cursor: pointer; }
.badge {
  display: inline-grid;
  place-items: center;
  min-width: 20px;
  height: 20px;
  padding: 0 6px;
  font: 600 0.72rem/1 inherit;
  color: #fff;
  background: var(--bad);
  border: 0;
  border-radius: 10px;
  cursor: pointer;
}
.badge:hover { filter: brightness(0.9); }
.problems { margin: 0; padding: 0; list-style: none; max-width: 26rem; max-height: 20rem; overflow: auto; }
.problems li + li { border-top: 1px solid var(--p-content-border-color); }
.problems button {
  display: block;
  width: 100%;
  padding: 6px 4px;
  font: inherit;
  font-size: 0.85rem;
  text-align: left;
  color: var(--p-text-color);
  background: none;
  border: 0;
  border-radius: 4px;
  cursor: pointer;
}
.problems button:hover { background: var(--p-content-hover-background); }
.problems strong { font-weight: 600; margin-right: 4px; }
.problems .server { padding: 6px 4px; font-size: 0.85rem; color: var(--bad); }
.step.on { color: var(--p-text-color); border-bottom-color: var(--accent); }
.n {
  display: grid;
  place-items: center;
  flex: none;
  width: 24px;
  height: 24px;
  border: 1.5px solid currentColor;
  border-radius: 50%;
  font-size: 0.75rem;
  font-weight: 600;
}
.step.on .n { color: var(--p-primary-contrast-color); background: var(--p-primary-color); border-color: var(--p-primary-color); }
.label { font-weight: 600; }
.seam { display: flex; align-items: center; gap: 10px; padding: 0 6px; }
.seam::before, .seam::after { content: ''; width: 28px; height: 1px; background: var(--p-content-border-color); }
.seam-btn { min-width: 7.5rem; white-space: nowrap; }
.stop-icon { color: var(--bad); }
.elapsed { font-variant-numeric: tabular-nums; }
.status { font-size: 1rem; }
.st-ok { color: var(--good); }
.st-stale { color: var(--warn); }
.st-solving { color: var(--accent); }
.st-failed { color: var(--bad); }
</style>
