import type { Readings } from '@/api/tenant/taskAcceptance';
import type { HealthSign } from '@/api/tenant/healthCases';

export type Severity = 'MILD' | 'MODERATE' | 'SEVERE';

/** The server's thresholds (HealthSigns): +1 point from 39.5 °C, Khẩn at once from 40 °C or 3 points. */
export const SEVERITY_FEVER = 39.5;
export const SEVERITY_HIGH_FEVER = 40;
export const SEVERITY_POINTS = { MODERATE: 2, SEVERE: 3 } as const;

export interface SeverityLine {
  label: string;
  /** Its points, or null for a sign that alone makes it Khẩn (it spreads, or the cow is down). */
  points: number | null;
}

export interface SeverityBreakdown {
  lines: SeverityLine[];
  /** What the worker typed under Khác: never scored. */
  others: string[];
  temperature: number | null;
  /** What the temperature adds: 0, 1 point (39.5–39.9 °C), or Khẩn at once (40 °C or more). */
  fever: 0 | 1 | 'high';
  total: number;
  result: Severity;
  /** No point reached Vừa; the readings being urgent (separated or held) made it Vừa instead of Nhẹ. */
  byUrgency: boolean;
}

/**
 * How a cow's readings were scored for the health book, the server's way (HealthSigns.triage, then
 * ReadingReviewService.severity): each ticked sign's points, +1 for 39.5–39.9 °C; Khẩn (SEVERE) for a sign that
 * spreads or keeps the cow down, 40 °C or more, or 3 points; Vừa (MODERATE) for 2 points or 39.5–39.9 °C; below that
 * Vừa when the readings were urgent, else Nhẹ (MILD).
 */
export const scoreReadings = (r: Readings, book: readonly HealthSign[]): SeverityBreakdown => {
  let total = 0;
  let alone = false;
  const lines: SeverityLine[] = r.signs.map((code) => {
    const sign = book.find((s) => s.code === code);
    if (!sign) return { label: code, points: 0 };
    total += sign.points;
    const instant = sign.urgent || sign.contagious;
    alone ||= instant;
    return { label: sign.label, points: instant ? null : sign.points };
  });
  const temp = r.temperature ?? null;
  const high = temp != null && temp >= SEVERITY_HIGH_FEVER;
  const warm = temp != null && temp >= SEVERITY_FEVER && !high;
  if (warm) total += 1;
  const level =
    alone || high || total >= SEVERITY_POINTS.SEVERE
      ? 'SEVERE'
      : total >= SEVERITY_POINTS.MODERATE || warm
        ? 'MODERATE'
        : null;
  const urgent = r.urgency === 'URGENT';
  return {
    lines,
    others: r.otherSigns,
    temperature: temp,
    fever: high ? 'high' : warm ? 1 : 0,
    total,
    result: level ?? (urgent ? 'MODERATE' : 'MILD'),
    byUrgency: level == null && urgent,
  };
};
