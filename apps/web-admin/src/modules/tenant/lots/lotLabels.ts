import { t } from '@lingui/core/macro';
import type { BarnAttention, SlotCattle } from '@/api/tenant/barns';
import type { Cattle, ProductionBatch } from '@/api/tenant/herd';
import type { LotMoney } from '@/hooks/queries/tenant/useLots';
import { countOverdueLots } from './lotKpiState';

const DAY = 86_400_000;

/** Days from one ISO date (or date-time, its date part) to another, by calendar date. */
export const daysBetween = (from: string, to: string) =>
  Math.round((Date.parse(to.slice(0, 10)) - Date.parse(from.slice(0, 10))) / DAY);

export const addDays = (date: string, days: number) =>
  new Date(Date.parse(date.slice(0, 10)) + days * DAY).toISOString().slice(0, 10);

/** "2026-12-26" → "26/12". */
export const dayMonth = (date: string) => `${date.slice(8, 10)}/${date.slice(5, 7)}`;

/**
 * The short code on a lot's tile: its last token with a digit ("T9"; "2026" → "B26" after its word), else
 * the initials of its first two words after "Lô" / "Lứa".
 */
export const lotCode = (name: string) => {
  const words = name.trim().split(/\s+/).filter(Boolean);
  const at = words.findLastIndex((w) => /\d/.test(w));
  if (at >= 0) {
    const token = words[at];
    if (token.length <= 3) return token.toUpperCase();
    const before = words.slice(0, at).filter((w) => !/^(lô|lứa)$/i.test(w));
    return `${(before[0]?.[0] ?? '').toUpperCase()}${token.slice(-2)}`;
  }
  const rest = words.filter((w) => !/^(lô|lứa)$/i.test(w));
  return (
    rest
      .slice(0, 2)
      .map((w) => w[0])
      .join('') || 'L'
  ).toUpperCase();
};

/** Whole VND split into numeric figure and short unit for KPI displays ("170,8" + "tr", "0" + "đ"). */
export const moneyParts = (value: number, signed = false): { value: string; unit: string } => {
  const abs = Math.abs(value);
  const sign = value < 0 ? '−' : signed && value > 0 ? '+' : '';
  const fmt = (n: number, digits: number) =>
    n.toLocaleString('vi-VN', { maximumFractionDigits: digits });
  if (abs >= 1e9) return { value: `${sign}${fmt(abs / 1e9, 2)}`, unit: t`tỷ` };
  if (abs >= 1e6) return { value: `${sign}${fmt(abs / 1e6, 1)}`, unit: 'tr' };
  if (abs >= 1e3) return { value: `${sign}${fmt(abs / 1e3, 0)}`, unit: t`nghìn` };
  return { value: `${sign}${fmt(abs, 0)}`, unit: t`đ` };
};

/** Whole VND as the board writes it: "2,77 tỷ", "25,9 tr", "720 nghìn"; signed when asked. */
export const money = (value: number, signed = false) => {
  const parts = moneyParts(value, signed);
  return `${parts.value} ${parts.unit}`;
};

/** Gains measured over less than a week are noise, so they wait for the next weigh-in. */
export const MIN_GAIN_DAYS = 7;

export interface LotRow {
  lot: ProductionBatch;
  code: string;
  done: boolean;
  /** Active animals now, and every animal the lot ever took in. */
  heads: number;
  intake: number;
  /** Day of the lot (1 on its start date) and its planned length, when an end date is set. */
  day: number;
  length: number | null;
  /** Days left to the planned end; negative once overdue; null without an end date. */
  left: number | null;
  /** Mean latest weight of the active animals (weigh-in, else intake) and their mean gain since intake. */
  avgKg: number | null;
  gainKg: number | null;
  /** Mean daily gain of the animals weighed at least a week after intake; null when none was. */
  adg: number | null;
  /** Active animals with a MODERATE / SEVERE record in the overview window. */
  cases: number;
  awaitingCases: number;
  /** The barns its active cattle stand in. */
  barnIds: string[];
}

export interface LotInputs {
  lots: ProductionBatch[];
  cattle: Cattle[];
  /** Latest weights from the barns' slot lists. */
  weighed: Map<string, Pick<SlotCattle, 'latestWeightKg' | 'lastWeighedAt'>>;
  attention: BarnAttention[];
}

const mean = (values: number[]) =>
  values.length === 0 ? null : values.reduce((a, b) => a + b, 0) / values.length;

/** One row per lot, newest start first. */
export const lotRows = ({ lots, cattle, weighed, attention }: LotInputs, today: string) => {
  const flagged = new Map(attention.map((a) => [a.cattleId, a]));
  return [...lots]
    .sort((a, b) => (b.startDate ?? '').localeCompare(a.startDate ?? ''))
    .map((lot): LotRow => {
      const all = cattle.filter((c) => c.productionBatchId === lot.id);
      const active = all.filter((c) => c.status === 'ACTIVE');
      const latest = active.map((c) => {
        const w = weighed.get(c.id);
        const kg = w?.latestWeightKg ?? c.initialWeightKg ?? null;
        const days =
          w?.lastWeighedAt && c.entryDate ? daysBetween(c.entryDate, w.lastWeighedAt) : 0;
        return {
          kg,
          gain: kg != null && c.initialWeightKg != null ? kg - c.initialWeightKg : null,
          adg:
            w?.latestWeightKg != null && c.initialWeightKg != null && days >= MIN_GAIN_DAYS
              ? (w.latestWeightKg - c.initialWeightKg) / days
              : null,
        };
      });
      const start = lot.startDate ?? today;
      const end = lot.expectedEndDate ?? null;
      return {
        lot,
        code: lotCode(lot.name ?? t`Lô`),
        // Finished: closed, or none of its cows is still raised (each sold or gone).
        done: lot.status === 'COMPLETED' || (all.length > 0 && active.length === 0),
        heads: active.length,
        intake: all.length,
        day: Math.max(1, daysBetween(start, today) + 1),
        length: end ? Math.max(1, daysBetween(start, end)) : null,
        left: end ? daysBetween(today, end) : null,
        avgKg: mean(latest.flatMap((l) => (l.kg == null ? [] : [l.kg]))),
        gainKg: mean(latest.flatMap((l) => (l.gain == null ? [] : [l.gain]))),
        adg: mean(latest.flatMap((l) => (l.adg == null ? [] : [l.adg]))),
        cases: active.filter((c) => flagged.has(c.id)).length,
        awaitingCases: active.filter((c) => flagged.get(c.id)?.awaiting).length,
        barnIds: [...new Set(active.flatMap((c) => (c.barnId ? [c.barnId] : [])))],
      };
    });
};

/** The report window of a lot: its start (at most 366 days back, the APIs' limit) to tomorrow. */
export const reportWindow = (lot: ProductionBatch, today: string) => {
  const to = addDays(today, 1);
  const earliest = addDays(to, -366);
  const start = lot.startDate ?? today;
  // FCR only reads finished time, so it stops at the start of today.
  return { from: start < earliest ? earliest : start, to, fcrTo: today };
};

export interface LotTotals {
  activeLots: number;
  overdueLots: number;
  heads: number;
  /** Head-weighted mean of the lots' daily gains. */
  adg: number | null;
  /** Owner only: expenses identified for the active lots, and revenue minus expenses of the finished ones. */
  spent: number | null;
  finished: number | null;
  finishedNames: string[];
}

export const lotTotals = (rows: LotRow[], money: Map<string, LotMoney> | null): LotTotals => {
  const active = rows.filter((r) => !r.done);
  const gained = active.filter((r) => r.adg != null && r.heads > 0);
  const weight = gained.reduce((n, r) => n + r.heads, 0);
  const finance = (r: LotRow) => (r.lot.id ? money?.get(r.lot.id)?.financial : undefined);
  const known = (list: LotRow[]) => list.every((r) => finance(r) != null);
  const done = rows.filter((r) => r.done);
  return {
    activeLots: active.length,
    overdueLots: countOverdueLots(rows),
    heads: active.reduce((n, r) => n + r.heads, 0),
    adg: weight === 0 ? null : gained.reduce((n, r) => n + (r.adg ?? 0) * r.heads, 0) / weight,
    spent:
      money && known(active)
        ? active.reduce((n, r) => n + (finance(r)?.identifiedExpenses ?? 0), 0)
        : null,
    finished:
      money && known(done) && done.length > 0
        ? done.reduce((n, r) => n + (finance(r)?.periodDifference ?? 0), 0)
        : null,
    finishedNames: done.map((r) => r.code),
  };
};
