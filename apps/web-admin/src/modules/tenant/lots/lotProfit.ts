import { t } from '@lingui/core/macro';
import type { CowEconomics, LotEconomics } from '@/api/tenant/lotEconomics';

// Mô phỏng lãi, cow by cow: a sold lot reads as it was sold; a live lot is carried to a sale day, each cow at its own
// gain, then sold at one price. The lot's profit is the sum of its cows'. Money in VND.

export interface Scenario {
  /** yyyy-mm-dd */
  saleDate: string;
  /** VND a kg live weight */
  price: number;
  /** Gain change for every cow, in %, on top of each one's own. */
  adgPct: number;
  /** Feed and keep a head a day from today to the sale. */
  costPerDay: number;
}

export type CowState = 'live' | 'sold' | 'dead' | 'moved';

export interface CowRow {
  id: string;
  code: string;
  state: CowState;
  inKg: number | null;
  purchase: number | null;
  outKg: number | null;
  outDate: string | null;
  revenue: number;
  price: number | null;
  adg: number | null;
  /** Its own gain from its weighings, not the lot's mean standing in for it. */
  ownAdg: boolean;
  costSoFar: number;
  costAhead: number;
  profit: number;
  sick: number;
  /** Left for another lot: shown, not counted in this lot. */
  counted: boolean;
}

export interface LotProfit {
  rows: CowRow[];
  counted: CowRow[];
  profit: number;
  revenue: number;
  purchase: number;
  keep: number;
  losing: CowRow[];
  sold: boolean;
}

const DAY = 86_400_000;
const days = (from: string, to: string) =>
  Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / DAY);
const addDays = (date: string, n: number) =>
  new Date(Date.parse(`${date}T00:00:00Z`) + n * DAY).toISOString().slice(0, 10);

/** A lot is read as sold once completed, or once none of its cows is left in it. */
export const isSoldLot = (e: LotEconomics) =>
  e.status === 'COMPLETED' ||
  (e.cows.length > 0 && e.cows.every((c) => c.status !== 'ACTIVE' || c.leftOn != null));

/** The lot's mean own gain, for a cow not weighed twice yet. */
export const lotAdg = (cows: CowEconomics[]) => {
  const own = cows.map((c) => c.adgKgPerDay).filter((a): a is number => a != null);
  return own.length ? own.reduce((s, a) => s + a, 0) / own.length : null;
};

/**
 * The scenario a live lot opens with: its planned end (else 30 days on), the farm's last sale price, the feed its care
 * plan gives a head a day (else what a head has cost a day so far), gains as weighed.
 */
export const defaultScenario = (e: LotEconomics): Scenario => {
  const end =
    e.expectedEndDate ??
    (e.planLengthDays ? addDays(e.startDate, e.planLengthDays - 1) : addDays(e.today, 30));
  const live = e.cows.filter((c) => c.status === 'ACTIVE' && c.leftOn == null);
  const spent = live.reduce((s, c) => s + c.directCost + c.sharedCost, 0);
  const headDays = live.reduce((s, c) => s + Math.max(1, days(c.joinedOn, e.today)), 0);
  const perDay = e.planFeedPerHeadDay ?? (headDays ? spent / headDays : 0);
  return {
    saleDate: end < e.today ? e.today : end,
    price: e.priceHistory[0]?.avgPricePerKg ?? 80_000,
    adgPct: 0,
    costPerDay: Math.round(perDay / 1000) * 1000,
  };
};

export const lotProfit = (e: LotEconomics, s: Scenario): LotProfit => {
  const mean = lotAdg(e.cows);
  const rows = e.cows.map((c): CowRow => {
    const costSoFar = c.directCost + c.sharedCost;
    const purchase = c.purchasePrice ?? null;
    const base = {
      id: c.cattleId,
      code: c.code,
      inKg: c.intakeWeightKg ?? null,
      purchase,
      costSoFar,
      sick: c.healthCases,
    };
    if (c.status === 'SOLD') {
      const revenue = c.saleAmount ?? 0;
      return {
        ...base,
        state: 'sold',
        outKg: c.saleWeightKg ?? null,
        outDate: c.soldOn ?? null,
        revenue,
        price: c.salePricePerKg ?? null,
        adg: c.adgKgPerDay ?? null,
        ownAdg: c.adgKgPerDay != null,
        costAhead: 0,
        profit: revenue - (purchase ?? 0) - costSoFar,
        counted: true,
      };
    }
    if (c.status === 'EXITED') {
      return {
        ...base,
        state: 'dead',
        outKg: null,
        outDate: c.exitedOn ?? null,
        revenue: 0,
        price: null,
        adg: c.adgKgPerDay ?? null,
        ownAdg: c.adgKgPerDay != null,
        costAhead: 0,
        profit: -(purchase ?? 0) - costSoFar,
        counted: true,
      };
    }
    if (c.leftOn != null) {
      return {
        ...base,
        state: 'moved',
        outKg: c.lastWeightKg ?? null,
        outDate: c.leftOn,
        revenue: 0,
        price: null,
        adg: c.adgKgPerDay ?? null,
        ownAdg: c.adgKgPerDay != null,
        costAhead: 0,
        profit: 0,
        counted: false,
      };
    }
    const adg = (c.adgKgPerDay ?? mean ?? 0) * (1 + s.adgPct / 100);
    // A cow that lost weight between weighings is carried at its weight, not losing on to the sale day.
    const ahead = Math.max(0, adg);
    const kg = c.lastWeightKg ?? c.intakeWeightKg ?? 0;
    const from = c.lastWeighedOn ?? c.intakeDate ?? e.today;
    const outKg = kg + ahead * Math.max(0, days(from, s.saleDate));
    const revenue = outKg * s.price;
    const costAhead = s.costPerDay * Math.max(0, days(e.today, s.saleDate));
    return {
      ...base,
      state: 'live',
      outKg,
      outDate: s.saleDate,
      revenue,
      price: s.price,
      adg,
      ownAdg: c.adgKgPerDay != null,
      costAhead,
      profit: revenue - (purchase ?? 0) - costSoFar - costAhead,
      counted: true,
    };
  });
  const counted = rows.filter((r) => r.counted);
  const sum = (f: (r: CowRow) => number) => counted.reduce((t, r) => t + f(r), 0);
  return {
    rows,
    counted,
    profit: sum((r) => r.profit),
    revenue: sum((r) => r.revenue),
    purchase: sum((r) => r.purchase ?? 0),
    keep: sum((r) => r.costSoFar + r.costAhead),
    losing: counted.filter((r) => r.profit < 0),
    sold: isSoldLot(e),
  };
};

/** "12,5 tr", "1,24 tỷ", with a minus sign for a loss. */
export const trOf = (v: number) => {
  const a = Math.abs(v) / 1e6;
  const n =
    a >= 1000
      ? t`${{ thousands: (a / 1000).toLocaleString('vi-VN', { maximumFractionDigits: 2 }) }} tỷ`
      : `${a.toLocaleString('vi-VN', { maximumFractionDigits: a >= 100 ? 0 : 1 })} tr`;
  return `${v < 0 ? '−' : ''}${n}`;
};
export const signedTr = (v: number) => `${v > 0 ? '+' : ''}${trOf(v)}`;
export const moneyOf = (v: number) => Math.round(v).toLocaleString('vi-VN');
export const kgOf = (v: number | null | undefined, digits = 0) =>
  v == null ? '—' : v.toLocaleString('vi-VN', { maximumFractionDigits: digits });
export { addDays, days as daysBetween };
