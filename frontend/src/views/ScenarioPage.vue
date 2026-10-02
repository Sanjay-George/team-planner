<script setup lang="ts">
import { watch } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { useScenario } from '../store'
import EditorTab from '../components/EditorTab.vue'
import PlanTab from '../components/PlanTab.vue'
import WhatIfTab from '../components/WhatIfTab.vue'

const props = defineProps<{ id: string; tab?: string }>()
const store = useScenario()

watch(() => props.id, id => store.load(id), { immediate: true })

onBeforeRouteLeave(() => !store.dirty || confirm('You have unsaved changes. Leave anyway?'))
</script>

<template>
  <template v-if="store.doc && store.doc.id === id">
    <h2>{{ store.doc.name }} <span v-if="store.dirty" class="muted">(unsaved)</span></h2>
    <nav class="tabs">
      <router-link :to="`/scenarios/${id}`">Inputs</router-link>
      <router-link :to="`/scenarios/${id}/plan`">Plan</router-link>
      <router-link :to="`/scenarios/${id}/whatif`">What if</router-link>
    </nav>
    <PlanTab v-if="tab === 'plan'" :key="`plan-${id}`" />
    <WhatIfTab v-else-if="tab === 'whatif'" :key="`whatif-${id}`" />
    <EditorTab v-else />
  </template>
  <p v-else class="muted">Loading…</p>
</template>
