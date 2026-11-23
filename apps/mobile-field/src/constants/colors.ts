/**
 * Field-app palette from the design canvas (SmartCattle App hiện trường): white, black and the
 * project green only — no paper/beige tones. Screens never write hex; they read these names.
 */
export const colors = {
  ground: '#ffffff',
  surface: '#ffffff',
  field: '#f3f4f3',
  fill: '#f3f4f3',
  ink: '#111412',
  inkMuted: '#6b716d',
  inkSoft: '#6b716d',
  faint: '#a7ada9',
  brand: '#00875a',
  brandInk: '#00704a',
  brandDeep: '#00875a',
  brandSoft: '#e7f3ed',
  forest: '#0c3626',
  forestLight: '#17573f',
  mint: '#5fd3a0',
  amber: '#c98a3b',
  warning: '#b45309',
  /** Sent and waiting for the owner (Chờ duyệt). */
  waiting: '#1d4ed8',
  line: '#e6e8e6',
  lineStrong: '#d5d9d6',
  danger: '#be123c',
  dangerSoft: '#fde7ec',
  scrim: 'rgba(17,20,18,0.32)',
} as const;

