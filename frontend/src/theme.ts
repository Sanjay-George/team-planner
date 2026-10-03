import { ref, watch } from 'vue'
import { definePreset } from '@primeuix/themes'
import Aura from '@primeuix/themes/aura'
import { ACCENT, BRAND, PRIMARY } from './tokens'

const scale = (c: string) => Object.fromEntries(
  [50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 950].map(n => [n, `{${c}.${n}}`]),
)

/** shadcn's 3 px focus ring: the primary colour at half strength, flush with the border. */
const RING = 'color-mix(in srgb, {primary.color} 50%, transparent)'
const ringFor = { focusRing: { color: RING, shadow: 'none' } }
const buttonRings = { primary: ringFor, secondary: ringFor, contrast: ringFor, danger: ringFor }

/**
 * Aura reshaped to shadcn/ui's proportions (softer borders, 8 px radius, a 3 px focus ring) in the brand colours of
 * tokens.ts: its primary and accent become the "brand" and "accent" palettes, its neutral the surfaces.
 * Only roles live here: which shade each part of the UI uses in light and dark.
 */
export const PlannerPreset = definePreset(Aura, {
  primitive: {
    borderRadius: { none: '0', xs: '2px', sm: '6px', md: '8px', lg: '10px', xl: '14px' },
    brand: PRIMARY,
    accent: ACCENT,
  },
  semantic: {
    primary: scale('brand'),
    focusRing: { width: '3px', style: 'solid', color: RING, offset: '0', shadow: 'none' },
    formField: {
      focusRing: { width: '3px', style: 'solid', color: RING, offset: '0', shadow: 'none' },
    },
    list: { option: { borderRadius: '{border.radius.sm}' } },
    navigation: { item: { borderRadius: '{border.radius.sm}' } },
    overlay: {
      select: { shadow: '0 4px 6px -1px rgb(0 0 0 / 0.1), 0 2px 4px -2px rgb(0 0 0 / 0.1)' },
      popover: { shadow: '0 4px 6px -1px rgb(0 0 0 / 0.1), 0 2px 4px -2px rgb(0 0 0 / 0.1)' },
    },
    colorScheme: {
      light: {
        surface: { 0: '#ffffff', ...scale(BRAND.neutral) },
        primary: { color: '{primary.600}', contrastColor: '#ffffff', hoverColor: '{primary.700}', activeColor: '{primary.800}' },
        highlight: { background: '{primary.50}', focusBackground: '{primary.100}', color: '{primary.700}', focusColor: '{primary.800}' },
        formField: {
          borderColor: '{surface.200}', hoverBorderColor: '{surface.300}', color: '{surface.900}',
          disabledBackground: '{surface.100}', placeholderColor: '{surface.400}', iconColor: '{surface.400}',
          shadow: '0 1px 2px 0 rgb(0 0 0 / 0.05)',
        },
        text: { color: '{surface.900}', hoverColor: '{surface.950}', mutedColor: '{surface.500}', hoverMutedColor: '{surface.700}' },
        content: { background: '{surface.0}', hoverBackground: '{surface.100}', borderColor: '{surface.200}' },
      },
      dark: {
        surface: { 0: '#ffffff', ...scale(BRAND.neutral) },
        primary: { color: '{primary.300}', contrastColor: '{primary.950}', hoverColor: '{primary.200}', activeColor: '{primary.100}' },
        highlight: {
          background: 'color-mix(in srgb, {primary.500}, transparent 80%)',
          focusBackground: 'color-mix(in srgb, {primary.500}, transparent 70%)',
          color: '{primary.200}', focusColor: '{primary.100}',
        },
        formField: {
          background: 'color-mix(in srgb, {surface.0}, transparent 97%)',
          borderColor: '{surface.700}', hoverBorderColor: '{surface.600}', color: '{surface.50}',
          disabledBackground: '{surface.800}', placeholderColor: '{surface.500}', iconColor: '{surface.500}',
          shadow: '0 1px 2px 0 rgb(0 0 0 / 0.2)',
        },
        text: { color: '{surface.50}', hoverColor: '{surface.0}', mutedColor: '{surface.400}', hoverMutedColor: '{surface.300}' },
        content: { background: '{surface.900}', hoverBackground: '{surface.800}', borderColor: '{surface.800}' },
        overlay: {
          select: { background: '{surface.900}', borderColor: '{surface.800}' },
          popover: { background: '{surface.900}', borderColor: '{surface.800}' },
          modal: { background: '{surface.900}', borderColor: '{surface.800}' },
        },
      },
    },
  },
  components: {
    button: { colorScheme: { light: { root: buttonRings }, dark: { root: buttonRings } } },
    tooltip: {
      root: { maxWidth: '20rem', padding: '0.375rem 0.75rem', borderRadius: '{border.radius.md}' },
      colorScheme: {
        light: { root: { background: '{surface.900}', color: '{surface.50}' } },
        dark: { root: { background: '{surface.50}', color: '{surface.900}' } },
      },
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
