import { ref, watch } from 'vue'
import { definePreset } from '@primeuix/themes'
import Aura from '@primeuix/themes/aura'

/** Aura with an indigo primary; surfaces stay Aura's slate (light) and zinc (dark). */
export const PlannerPreset = definePreset(Aura, {
  semantic: {
    primary: {
      50: '{indigo.50}', 100: '{indigo.100}', 200: '{indigo.200}', 300: '{indigo.300}', 400: '{indigo.400}',
      500: '{indigo.500}', 600: '{indigo.600}', 700: '{indigo.700}', 800: '{indigo.800}', 900: '{indigo.900}',
      950: '{indigo.950}',
    },
  },
})

export const DARK_CLASS = 'app-dark'

export type ColorMode = 'light' | 'dark' | 'system'

const STORAGE_KEY = 'team-planner.color-mode'
const media = window.matchMedia('(prefers-color-scheme: dark)')

function readMode(): ColorMode {
  try {
    const v = localStorage.getItem(STORAGE_KEY)
    if (v === 'light' || v === 'dark' || v === 'system') return v
  } catch { /* storage blocked */ }
  return 'system'
}

const mode = ref<ColorMode>(readMode())
/** Whether dark colours are showing right now (for charts that need explicit colours). */
export const isDark = ref(false)

function apply() {
  isDark.value = mode.value === 'dark' || (mode.value === 'system' && media.matches)
  document.documentElement.classList.toggle(DARK_CLASS, isDark.value)
}

watch(mode, m => {
  try { localStorage.setItem(STORAGE_KEY, m) } catch { /* storage blocked */ }
  apply()
})
media.addEventListener('change', apply)
apply()

export function useColorMode() {
  return mode
}
