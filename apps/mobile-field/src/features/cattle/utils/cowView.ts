// How the barn screen and the cow sheet read a cow: the same thresholds as the server's triage (39.5 °C watch, 40 °C
// pull) and the health index bands the owner portal colours by.

export type TempTone = 'none' | 'ok' | 'fever' | 'high';

export function tempTone(celsius: number | null | undefined): TempTone {
  if (celsius == null) return 'none';
  if (celsius >= 40) return 'high';
  if (celsius >= 39.5) return 'fever';
  return 'ok';
}

export type ScoreTone = 'none' | 'good' | 'watch' | 'bad';

export function scoreTone(score: number | null | undefined): ScoreTone {
  if (score == null) return 'none';
  if (score >= 80) return 'good';
  if (score >= 60) return 'watch';
  return 'bad';
}

/** Cows needing a look first, then by ear tag. */
export function herdOrder<T extends { code: string }>(cows: T[], flagged: (cow: T) => boolean): T[] {
  return [...cows].sort((a, b) => {
    const fa = flagged(a) ? 0 : 1;
    const fb = flagged(b) ? 0 : 1;
    return fa - fb || a.code.localeCompare(b.code, 'vi', { numeric: true });
  });
}

export type LogKind = 'case' | 'temp' | 'weight' | 'intake' | 'vaccine';

export interface LogEntry {
  kind: LogKind;
  /** Farm-local date-time. */
  at: string;
  text: string;
  by: string | null;
  severity?: 'MILD' | 'MODERATE' | 'SEVERE';
  /** A reading's value, to tint it. */
  celsius?: number;
}

type TwinLike = {
  cases: {
    observedAt: string;
    symptoms: string;
    severity: 'MILD' | 'MODERATE' | 'SEVERE';
    temperature: number | null;
    recordedBy: string | null;
  }[];
  temperatures: { celsius: number; observedAt: string }[];
  weights: { measuredAt: string; weightKg: number }[];
  vaccinations: { given: { vaccineName: string; vaccinatedAt: string }[] };
};

const kg = (n: number) => `${Math.round(n * 10) / 10}`.replace('.', ',');

/** The cow's record as one log, newest first: reports, plain readings, weigh-ins (with the change) and vaccines. */
export function cowLog(twin: TwinLike): LogEntry[] {
  const reported = new Set(twin.cases.map((c) => c.observedAt));
  const out: LogEntry[] = [
    ...twin.cases.map((c) => {
      // A reading saved as a record ("Đo nhiệt", or one taken for a treatment plan) is a reading, not a report.
      if (c.severity === 'MILD' && c.temperature != null && c.symptoms.startsWith('Đo nhiệt')) {
        const why = c.symptoms.slice('Đo nhiệt'.length).trim();
        return {
          kind: 'temp' as const,
          at: c.observedAt,
          text: why ? `${kg(c.temperature)} °C · ${why}` : `${kg(c.temperature)} °C`,
          by: c.recordedBy,
          celsius: c.temperature,
        };
      }
      return {
        kind: 'case' as const,
        at: c.observedAt,
        text: c.temperature != null ? `${c.symptoms} · ${kg(c.temperature)} °C` : c.symptoms,
        by: c.recordedBy,
        severity: c.severity,
      };
    }),
    ...twin.temperatures
      .filter((t) => !reported.has(t.observedAt))
      .map((t) => ({ kind: 'temp' as const, at: t.observedAt, text: `${kg(t.celsius)} °C`, by: null, celsius: t.celsius })),
    ...twin.weights.map((w, i, all) => {
      if (i === 0) return { kind: 'intake' as const, at: w.measuredAt, text: `Nhập trại · ${kg(w.weightKg)} kg`, by: null };
      const d = w.weightKg - all[i - 1].weightKg;
      return {
        kind: 'weight' as const,
        at: w.measuredAt,
        text: `${kg(w.weightKg)} kg · ${d >= 0 ? '+' : '−'}${kg(Math.abs(d))} kg`,
        by: null,
      };
    }),
    ...twin.vaccinations.given.map((v) => ({
      kind: 'vaccine' as const,
      at: v.vaccinatedAt,
      text: `Tiêm ${v.vaccineName}`,
      by: null,
    })),
  ];
  return out.sort((a, b) => (a.at < b.at ? 1 : a.at > b.at ? -1 : 0));
}

/** "07:10 hôm nay", "hôm qua 07:10", "06/11". */
export function shortWhen(at: string, now: Date): string {
  const d = new Date(at);
  const hm = `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
  const day = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  const diff = Math.round((day(now) - day(d)) / 86_400_000);
  if (diff === 0) return `${hm} hôm nay`;
  if (diff === 1) return `${hm} hôm qua`;
  return `${String(d.getDate()).padStart(2, '0')}/${String(d.getMonth() + 1).padStart(2, '0')}`;
}
