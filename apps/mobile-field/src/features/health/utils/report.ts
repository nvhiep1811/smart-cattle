// One screen records what the worker saw: signs, temperature, weight, a note, a separation. It becomes at most two
// writes: a health record (when there is something to report, a reading included) and a weigh-in.

import type { HealthReport, Separation } from '../../../api/health.api';

/** null when empty, undefined when it cannot be a cow's temperature. */
export function readTemp(text: string): number | null | undefined {
  if (text.trim() === '') return null;
  const n = Number(text.replace(',', '.'));
  return Number.isFinite(n) && n >= 35 && n <= 42 ? n : undefined;
}

export function readKg(text: string): number | null | undefined {
  if (text.trim() === '') return null;
  const n = Number(text.replace(',', '.'));
  return Number.isFinite(n) && n > 0 && n <= 2000 ? n : undefined;
}

export interface Draft {
  cattleId: string;
  at: string;
  /** Picked sign codes and their labels. */
  signs: string[];
  labels: string[];
  /** Signs the worker typed that the farm's list does not have; they go in the text, not in the triage. */
  extra: string[];
  note: string;
  temp: number | null;
  kg: number | null;
  separation: Separation | null;
}

export function plan(d: Draft): {
  health: HealthReport | null;
  weigh: { measuredAt: string; weightKg: number } | null;
} {
  const note = [d.extra.join(', '), d.note.trim()].filter(Boolean).join('. ');
  const said = [[...d.labels, ...d.extra].join(', '), d.note.trim()].filter(Boolean).join('. ');
  const reports = d.signs.length > 0 || d.extra.length > 0 || note !== '' || d.temp != null;
  return {
    health: reports
      ? {
          cattleId: d.cattleId,
          observedAt: d.at,
          symptoms: said || 'Đo nhiệt',
          signs: d.signs,
          temperature: d.temp,
          note: note || null,
          separation: d.separation,
          severity: d.signs.length === 0 && d.temp == null ? 'MILD' : null,
        }
      : null,
    weigh: d.kg != null ? { measuredAt: d.at, weightKg: d.kg } : null,
  };
}
