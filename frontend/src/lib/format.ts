/** Parsing and display of cell values. Accepts Excel-style input such as "0,5" and "31.12.2026". */

export function todayIso(): string {
  const d = new Date()
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

function pad(n: number) {
  return String(n).padStart(2, '0')
}

/** null for an empty string, NaN for something that isn't a number. */
export function parseNumber(text: string): number | null {
  const s = text.trim().replace(/\s/g, '').replace(',', '.')
  if (s === '') return null
  return /^-?\d*\.?\d+$|^-?\d+\.$/.test(s) ? Number(s) : NaN
}

const numberFormat = new Intl.NumberFormat(undefined, { maximumFractionDigits: 2, useGrouping: false })

export function formatNumber(v: number | null | undefined): string {
  return v === null || v === undefined || Number.isNaN(v) ? '' : numberFormat.format(v)
}

/** ISO date, or null when empty, or undefined when unrecognised. */
export function parseDate(text: string): string | null | undefined {
  const s = text.trim()
  if (s === '') return null
  let m = /^(\d{4})-(\d{1,2})-(\d{1,2})$/.exec(s)
  if (m) return iso(+m[1], +m[2], +m[3])
  m = /^(\d{1,2})\.(\d{1,2})\.(\d{4})$/.exec(s)
  if (m) return iso(+m[3], +m[2], +m[1])
  return undefined
}

function iso(y: number, mo: number, d: number): string | undefined {
  const date = new Date(Date.UTC(y, mo - 1, d))
  if (date.getUTCFullYear() !== y || date.getUTCMonth() !== mo - 1 || date.getUTCDate() !== d) return undefined
  return `${y}-${pad(mo)}-${pad(d)}`
}

const dateFormat = new Intl.DateTimeFormat(undefined, { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' })

export function formatDate(isoDate: string | null | undefined): string {
  return isoDate ? dateFormat.format(new Date(isoDate + 'T00:00:00Z')) : ''
}

export function hasTwoDecimalsAtMost(v: number) {
  return Math.abs(v * 100 - Math.round(v * 100)) < 1e-9
}

/** Tab-separated text as Excel and Google Sheets put it on the clipboard, including quoted cells. */
export function parseTsv(text: string): string[][] {
  const rows: string[][] = []
  let row: string[] = []
  let cell = ''
  let quoted = false
  const s = text.replace(/\r\n?/g, '\n').replace(/\n$/, '')
  for (let i = 0; i < s.length; i++) {
    const ch = s[i]
    if (quoted) {
      if (ch === '"' && s[i + 1] === '"') { cell += '"'; i++ }
      else if (ch === '"') quoted = false
      else cell += ch
    } else if (ch === '"' && cell === '') quoted = true
    else if (ch === '\t') { row.push(cell); cell = '' }
    else if (ch === '\n') { row.push(cell); rows.push(row); row = []; cell = '' }
    else cell += ch
  }
  row.push(cell)
  rows.push(row)
  return rows
}

export function toTsv(rows: string[][]): string {
  return rows.map(r => r.map(c => (/[\t\n"]/.test(c) ? `"${c.replace(/"/g, '""')}"` : c)).join('\t')).join('\n')
}

export const PROJECT_COLORS = [
  '#4f46e5', '#0891b2', '#16a34a', '#d97706', '#dc2626', '#7c3aed', '#db2777', '#0d9488', '#65a30d', '#ea580c',
]
