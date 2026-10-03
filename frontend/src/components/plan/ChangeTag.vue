<script setup lang="ts">
import { computed } from 'vue'

/** B's change against A in working days: green when earlier, red when later, grey when the same. */
const props = defineProps<{ days: number | null; long?: boolean; hideSame?: boolean }>()

const text = computed(() => {
  const d = props.days
  if (d === null) return ''
  if (d === 0) return props.long ? 'no change' : 'same'
  const n = `${d < 0 ? '−' : '+'}${Math.abs(d)}`
  return props.long ? `${n} working ${Math.abs(d) === 1 ? 'day' : 'days'} ${d < 0 ? 'earlier' : 'later'}` : `${n} d`
})
</script>

<template>
  <span v-if="text && !(hideSame && days === 0)" class="ui-tag" :class="days! < 0 ? 'good' : days! > 0 ? 'bad' : 'same'">{{ text }}</span>
</template>
