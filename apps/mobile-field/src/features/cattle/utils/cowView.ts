import { shortDate } from '../../../i18n/fieldDate.ts';
import { fieldDecimal } from '../../../i18n/fieldNumber.ts';
import { i18n, translate } from '@smartcattle/i18n';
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
export function herdOrder<T extends { code: string }>(
  cows: T[],
  flagged: (cow: T) => boolean,
): T[] {
  return [...cows].sort((a, b) => {
    const fa = flagged(a) ? 0 : 1;
    const fb = flagged(b) ? 0 : 1;
    return fa - fb || a.code.localeCompare(b.code, 'vi', { numeric: true });
  });
}

export type LogKind = 'case' | 'temp' | 'weight' | 'intake' | 'vaccine' | 'skin' | 'work';

export interface LogEntry {
  kind: LogKind;
  /** Farm-local date-time. */
  at: string;
  text: string;
  by: string | null;
  severity?: 'MILD' | 'MODERATE' | 'SEVERE';
  /** A skin scan the AI suspects of LSD. */
  lsd?: boolean;
  /** A reading's value, to tint it. */
  celsius?: number;
  /** A weigh-in's weight and its change since the one before. */
  weightKg?: number;
  change?: number;
  /** A scan's confidence, 0–100. */
  confidence?: number;
  /** What was seen, without the form's name ("Cập nhật thông số: Ủ rũ" → "Ủ rũ"). */
  signs?: string;
  /** The form a record came from ("Cập nhật thông số"), when its symptoms name one. */
  heading?: string;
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
  /** AI skin scans in the record (accepted ones), at an instant. */
  scans?: {
    analyzedAt: string;
    label: 'LSD' | 'HEALTHY' | string;
    confidence: number;
    recordedBy: string | null;
  }[];
  /** Other work done for the cow and accepted. */
  works?: { note: string | null; doneAt: string; doneBy: string | null }[];
};

const pad = (n: number) => String(n).padStart(2, '0');
/** An instant as the farm's local date-time, so it sorts with the other entries. */
const local = (iso: string) => {
  const d = new Date(iso);
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
};

/** How the server names the check made at intake ("Khám lúc nhập: khoẻ"). */
const INTAKE_CHECK = 'Khám lúc nhập: ';

const kg = (n: number) => fieldDecimal(Math.round(n * 10) / 10);

/** The cow's record as one log, newest first: reports, plain readings, weigh-ins (with the change), skin scans and vaccines. */
export function cowLog(twin: TwinLike): LogEntry[] {
  const reported = new Set(twin.cases.map((c) => c.observedAt));
  // The check at intake is part of the intake: one entry with its weight, temperature and condition, by its recorder.
  const atIntake =
    twin.weights.length > 0
      ? twin.cases.find((c) => c.symptoms.startsWith(INTAKE_CHECK))
      : undefined;
  const out: LogEntry[] = [
    ...twin.cases
      .filter((c) => c !== atIntake)
      .map((c) => {
        const named = /^([^:]+): (.+)$/.exec(c.symptoms);
        const heading = named?.[1];
        const seen = named ? named[2] : c.symptoms;
        // A reading saved as a record ("Đo nhiệt", one taken for a treatment plan, one accepted from review or at intake
        // as Khoẻ, or as a temperature with nothing said of the cow, "đo nhiệt") is a reading, not a report.
        const healthy = c.symptoms.endsWith(': khoẻ') || c.symptoms.endsWith(': đo nhiệt');
        if (
          c.severity === 'MILD' &&
          c.temperature != null &&
          (healthy || c.symptoms.startsWith('Đo nhiệt'))
        ) {
          const why = healthy ? '' : c.symptoms.slice('Đo nhiệt'.length).trim();
          return {
            kind: 'temp' as const,
            at: c.observedAt,
            text: why ? `${kg(c.temperature)} °C · ${why}` : `${kg(c.temperature)} °C`,
            by: c.recordedBy,
            celsius: c.temperature,
            heading,
          };
        }
        return {
          kind: 'case' as const,
          at: c.observedAt,
          text: c.temperature != null ? `${c.symptoms} · ${kg(c.temperature)} °C` : c.symptoms,
          by: c.recordedBy,
          severity: c.severity,
          celsius: c.temperature ?? undefined,
          // "sốt" only stands for the fever the temperature already shows.
          signs: seen === 'sốt' || seen === 'khoẻ' || seen === 'đo nhiệt' ? undefined : seen,
          heading,
        };
      }),
    ...twin.temperatures
      .filter((t) => !reported.has(t.observedAt))
      .map((t) => ({
        kind: 'temp' as const,
        at: t.observedAt,
        text: `${kg(t.celsius)} °C`,
        by: null,
        celsius: t.celsius,
      })),
    ...twin.weights.map((w, i, all) => {
      if (i === 0)
        return {
          kind: 'intake' as const,
          at: atIntake?.observedAt ?? w.measuredAt,
          text: [
            i18n.locale === 'en'
              ? `Intake · ${kg(w.weightKg)} kg`
              : `Nhập trại · ${kg(w.weightKg)} kg`,
            atIntake?.temperature != null ? `${kg(atIntake.temperature)} °C` : null,
            atIntake ? atIntake.symptoms.slice(INTAKE_CHECK.length) : null,
          ]
            .filter(Boolean)
            .join(' · '),
          by: atIntake?.recordedBy ?? null,
        };
      const d = w.weightKg - all[i - 1].weightKg;
      return {
        kind: 'weight' as const,
        at: w.measuredAt,
        text: `${kg(w.weightKg)} kg · ${d >= 0 ? '+' : '−'}${kg(Math.abs(d))} kg`,
        by: null,
        weightKg: w.weightKg,
        change: d,
      };
    }),
    ...(twin.scans ?? []).map((sc) => ({
      kind: 'skin' as const,
      at: local(sc.analyzedAt),
      text:
        i18n.locale === 'en'
          ? `Skin · ${sc.label === 'LSD' ? 'Suspected lumpy skin disease' : 'No nodules detected'} · ${Math.round(sc.confidence)}%`
          : `Da · ${sc.label === 'LSD' ? 'Nghi viêm da nổi cục' : 'Không thấy nốt'} · ${Math.round(sc.confidence)}%`,
      by: sc.recordedBy,
      lsd: sc.label === 'LSD',
      confidence: sc.confidence,
    })),
    ...(twin.works ?? []).map((w) => ({
      kind: 'work' as const,
      at: w.doneAt,
      text: w.note
        ? i18n.locale === 'en'
          ? `Other work: ${w.note}`
          : `Việc khác: ${w.note}`
        : translate(/*i18n*/ { id: 'field.cowView.work', message: 'Việc khác' }),
      by: w.doneBy,
    })),
    ...twin.vaccinations.given.map((v) => ({
      kind: 'vaccine' as const,
      at: v.vaccinatedAt,
      text: i18n.locale === 'en' ? `Vaccinate with ${v.vaccineName}` : `Tiêm ${v.vaccineName}`,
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
  if (diff === 0) return i18n.locale === 'en' ? `Today ${hm}` : `${hm} hôm nay`;
  if (diff === 1) return i18n.locale === 'en' ? `Yesterday ${hm}` : `${hm} hôm qua`;
  return shortDate(pad(d.getDate()), pad(d.getMonth() + 1));
}

/** One moment of the record: what one person did to the cow in one minute. */
export interface Moment {
  /** "19:07"; null for a record that only has a day (intake, a vaccine). */
  time: string | null;
  title: string;
  /** The readings of a form sent together, in one line; null when the title says it all. */
  detail: string | null;
  by: string | null;
  /** A high fever, a case worse than mild, or a scan that looks like LSD. */
  bad: boolean;
}

export interface TimelineDay {
  key: string;
  /** "Hôm nay · 12/11", "Hôm qua · 11/11", "06/11", "30/12/2025". */
  label: string;
  moments: Moment[];
}

/** One record's readings in the line's order: temperature, weight, what was seen, the skin. */
function partsOf(e: LogEntry): { rank: number; text: string }[] {
  switch (e.kind) {
    case 'temp':
      return [{ rank: 0, text: `${kg(e.celsius!)}°` }];
    case 'case':
      return [
        ...(e.celsius != null ? [{ rank: 0, text: `${kg(e.celsius)}°` }] : []),
        ...(e.signs ? [{ rank: 2, text: e.signs }] : []),
      ];
    case 'weight':
      return [
        {
          rank: 1,
          text: `${kg(e.weightKg!)} kg ${e.change! >= 0 ? '↑' : '↓'}${kg(Math.abs(e.change!))}`,
        },
      ];
    case 'skin':
      return [
        {
          rank: 3,
          text:
            i18n.locale === 'en'
              ? `${e.lsd ? 'Suspected skin disease' : 'No nodules detected'} ${Math.round(e.confidence ?? 0)}%`
              : `${e.lsd ? 'Nghi viêm da' : 'Da ổn'} ${Math.round(e.confidence ?? 0)}%`,
        },
      ];
    default:
      return [{ rank: 4, text: e.text }];
  }
}

const isBad = (e: LogEntry) =>
  (e.celsius != null && tempTone(e.celsius) === 'high') ||
  (e.kind === 'case' && e.severity !== 'MILD') ||
  !!e.lsd;

/**
 * The log as a timeline, newest first, a day at a time. What one person recorded in the same minute is one moment (a
 * form sent with its temperature, weight, signs and scan); a record that names no one (a weigh-in) joins the moment of
 * its minute. Two people in the same minute stay two moments, so it is always clear who measured what.
 */
export function cowTimeline(log: LogEntry[], now: Date, locale = i18n.locale): TimelineDay[] {
  const groups: { minute: string; by: string | null; entries: LogEntry[] }[] = [];
  for (const e of log) {
    const minute = e.at.slice(0, 16);
    const same = groups.find(
      (g) => g.minute === minute && (g.by == null || e.by == null || g.by === e.by),
    );
    if (same) {
      same.entries.push(e);
      same.by = same.by ?? e.by;
    } else groups.push({ minute, by: e.by, entries: [e] });
  }

  const day = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime();
  const days: TimelineDay[] = [];
  for (const g of groups) {
    const key = g.minute.slice(0, 10);
    const hm = g.minute.length >= 16 ? g.minute.slice(11, 16) : null;
    const heading = g.entries.find((e) => e.heading)?.heading;
    const parts = g.entries.flatMap(partsOf).sort((a, b) => a.rank - b.rank);
    const lone = g.entries.length === 1 && !heading;
    const only = g.entries[0];
    const moment: Moment = {
      time: hm && hm !== '00:00' ? hm : null,
      // A lone weigh-in or scan reads like it does inside a form ("296 kg ↑26"); anything else keeps its own words.
      title: lone
        ? only.kind === 'weight' || only.kind === 'skin'
          ? partsOf(only)[0].text
          : only.text
        : (heading ??
          translate(/*i18n*/ { id: 'field.cowView.readings', message: 'Cập nhật thông số' })),
      // Two records of one form can carry the same reading; it is said once.
      detail:
        lone || parts.length === 0 ? null : [...new Set(parts.map((p) => p.text))].join(' · '),
      by: g.by,
      bad: g.entries.some(isBad),
    };
    const last = days[days.length - 1];
    if (last?.key === key) {
      last.moments.push(moment);
      continue;
    }
    const [y, mo, d] = key.split('-');
    const dm = shortDate(d, mo, locale);
    const diff = Math.round(
      (day(now) - day(new Date(Number(y), Number(mo) - 1, Number(d)))) / 86_400_000,
    );
    const label =
      diff === 0
        ? locale === 'en'
          ? `Today · ${dm}`
          : `Hôm nay · ${dm}`
        : diff === 1
          ? locale === 'en'
            ? `Yesterday · ${dm}`
            : `Hôm qua · ${dm}`
          : Number(y) === now.getFullYear()
            ? dm
            : `${dm}/${y}`;
    days.push({ key, label, moments: [moment] });
  }
  return days;
}

/** "19:07 · 11/11": the time and the day, always both. */
export function stamp(at: string, locale = i18n.locale): string {
  const d = new Date(at);
  const date = shortDate(pad(d.getDate()), pad(d.getMonth() + 1), locale);
  return `${pad(d.getHours())}:${pad(d.getMinutes())} · ${date}`;
}
