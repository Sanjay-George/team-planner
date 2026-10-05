/**
 * The theme's colours and corners in one place. To retheme, change the anchors in {@link BRAND}; everything else follows:
 * - theme.ts turns them into PrimeVue palettes (CSS variables --p-primary-50 … --p-primary-950, --p-accent-*,
 *   --p-surface-*) and assigns roles (buttons, focus, selection, text, borders) in light and dark;
 * - style.css builds the app's own tokens (plan A and B, the sidebar, status colours) from those variables only.
 */

export type Shade = 50 | 100 | 200 | 300 | 400 | 500 | 600 | 700 | 800 | 900 | 950
export type Palette = Record<Shade, string>

/** The brand. Give any shades you have; the missing ones are blended from them. */
export const BRAND = {
  /** Navy: buttons, links, focus, selection, the sidebar and plan A. */
  primary: { 500: '#455B8A', 600: '#30497D', 700: '#253C6D' },
  /** Orange: plan B and the brand mark. */
  accent: { 500: '#F2842F' },
  /** Greys for backgrounds, borders and text: the name of one of PrimeVue's palettes. */
  neutral: 'slate',
} satisfies { primary: Partial<Palette>; accent: Partial<Palette>; neutral: string }

/**
 * The corner radius of every box: cards, buttons, fields, menus, tags, bars and markers. Near square for a sober,
 * business look; theme.ts gives it to PrimeVue and style.css to the app as --radius.
 */
export const RADIUS = '2px'

/**
 * The colours a project can have, picked from swatches rather than a full spectrum. Two rows of ten in hue order:
 * clear colours, then deeper ones. Each is dark enough for white text on a timeline bar.
 */
export const PROJECT_PALETTE = [
  { name: 'Red', value: '#dc2626' }, { name: 'Orange', value: '#ea580c' }, { name: 'Amber', value: '#d97706' },
  { name: 'Mustard', value: '#ca8a04' }, { name: 'Lime', value: '#65a30d' }, { name: 'Green', value: '#16a34a' },
  { name: 'Teal', value: '#0d9488' }, { name: 'Cyan', value: '#0891b2' }, { name: 'Blue', value: '#2563eb' },
  { name: 'Indigo', value: '#4f46e5' },
  { name: 'Violet', value: '#7c3aed' }, { name: 'Purple', value: '#9333ea' }, { name: 'Magenta', value: '#c026d3' },
  { name: 'Pink', value: '#db2777' }, { name: 'Rose', value: '#e11d48' }, { name: 'Wine', value: '#9f1239' },
  { name: 'Brown', value: '#92400e' }, { name: 'Forest', value: '#166534' }, { name: 'Petrol', value: '#155e75' },
  { name: 'Slate', value: '#475569' },
]

/** The colours new projects get in turn, spread around the wheel so neighbours differ. */
export const PROJECT_COLORS = ['Indigo', 'Cyan', 'Green', 'Amber', 'Red', 'Violet', 'Pink', 'Teal', 'Lime', 'Orange']
  .map(n => PROJECT_PALETTE.find(c => c.name === n)!.value)

/**
 * The colours of scenarios 1 to 5, by number: a scenario keeps its colour in its tab, the comparison with Base and the
 * Overview. Scenario 1 is the accent. Each is the 500 shade of a palette (--p-plan1-* … --p-plan5-*), so style.css can
 * take a pale fill, a dark ink and, for dark mode, a lighter shade from it.
 */
export const SCENARIO_PALETTE = [
  { name: 'Accent', value: BRAND.accent[500] }, { name: 'Teal', value: '#0d9488' }, { name: 'Pink', value: '#be185d' },
  { name: 'Bronze', value: '#9c6644' }, { name: 'Violet', value: '#7c3aed' },
]

export const SHADES: Shade[] = [50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 950]

/**
 * A full palette from a few anchor shades: each missing shade is blended between its nearest anchors, with white
 * below the lightest and black past the darkest (placed at 1100, so 950 stays a deep colour, not black).
 */
export function ramp(anchors: Partial<Palette>): Palette {
  const stops: [number, Rgb][] = [
    [0, [255, 255, 255]],
    ...SHADES.filter(s => anchors[s]).map(s => [s, rgb(anchors[s]!)] as [number, Rgb]),
    [1100, [0, 0, 0]],
  ]
  if (stops.length < 3) throw new Error('A palette needs at least one anchor shade')
  return Object.fromEntries(SHADES.map(s => {
    if (anchors[s]) return [s, anchors[s]!.toLowerCase()]
    const hi = stops.findIndex(([at]) => at > s)
    const [a, ca] = stops[hi - 1]
    const [b, cb] = stops[hi]
    return [s, hex(mix(ca, cb, (s - a) / (b - a)))]
  })) as Palette
}

type Rgb = [number, number, number]

function rgb(h: string): Rgb {
  const n = parseInt(h.replace('#', ''), 16)
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255]
}
const mix = (a: Rgb, b: Rgb, t: number): Rgb => a.map((v, i) => Math.round(v + (b[i] - v) * t)) as Rgb
const hex = (c: Rgb) => `#${c.map(v => v.toString(16).padStart(2, '0')).join('')}`

export const PRIMARY = ramp(BRAND.primary)
export const ACCENT = ramp(BRAND.accent)
export const SCENARIOS = SCENARIO_PALETTE.map(c => ramp({ 500: c.value }))
