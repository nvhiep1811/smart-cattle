import { t } from '@lingui/core/macro';
import type { Cattle, ProductionBatch } from '@/api/tenant/herd';
import type { Measurement } from '@/api/tenant/reports';
import { addDays, daysBetween, MIN_GAIN_DAYS, reportWindow } from '../lots/lotLabels';

// The growth & FCR report reads the same windows and the same "Tăng trọng" as the lot cards (lotLabels), so a lot shows
// one number everywhere. Formulas: FCR = feed kg / gain kg (phase1d-fcr-contract.md); ADG of a weigh-in = weight
// change / calendar days since the animal's previous weigh-in (phase2a4d-growth-report.md).

/** Calendar periods; the default is between two weigh rounds (weighRounds). */
export type Period = 'lot' | '30';

export const PERIODS: { key: Period; label: () => string }[] = [
  { key: 'lot', label: () => t`Từ đầu lô` },
  { key: '30', label: () => t`30 ngày qua` },
];

/** Local 'yyyy-MM-dd'. */
export const localToday = () => {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};

/**
 * A lot's FCR window: [from, to) with to = the start of today (FCR reads finished days only). "Từ đầu lô" is exactly
 * the lot card's window (reportWindow); the short periods never start before the lot.
 */
export const lotWindow = (lot: ProductionBatch, period: Period, today: string) => {
  const card = reportWindow(lot, today);
  if (period === 'lot') return { from: card.from, to: card.fcrTo };
  const back = addDays(today, -Number(period));
  return { from: card.from > back ? card.from : back, to: card.fcrTo };
};

export type ReasonAction =
  { kind: 'confirm' } | { kind: 'link'; to: string; label: () => string } | { kind: 'none' };

interface Reason {
  text: () => string;
  action: ReasonAction;
}

/** Why FCR is missing, in the owner's words, and what to do about it (codes: phase1d-fcr-contract.md). */
const REASONS: Record<string, Reason> = {
  NO_FEED_DATA: {
    text: () => t`Chưa có lần cho ăn nào được ghi cho lô trong kỳ.`,
    action: { kind: 'link', to: '/app/lots/plan', label: () => t`Lịch chăm sóc` },
  },
  FEED_NOT_CONFIRMED: {
    text: () => t`Bạn chưa xác nhận đã ghi đủ thức ăn của kỳ này.`,
    action: { kind: 'confirm' },
  },
  FEED_TASKS_OPEN: {
    text: () => t`Còn bữa cho ăn trong kỳ chưa hoàn tất hoặc chưa duyệt.`,
    action: { kind: 'link', to: '/app/tasks', label: () => t`Xem việc` },
  },
  INCOMPLETE_SCHEDULE_OCCURRENCES: {
    text: () => t`Có lần cho ăn theo lịch chưa được ghi.`,
    action: { kind: 'link', to: '/app/tasks', label: () => t`Việc hôm nay` },
  },
  INCOMPATIBLE_FEED_UNIT: {
    text: () => t`Có thức ăn chưa quy đổi được ra kg.`,
    action: { kind: 'link', to: '/app/inventory', label: () => t`Kho` },
  },
  MISSING_BOUNDARY_WEIGHT: {
    text: () => t`Thiếu số cân của từng con đúng mốc đầu và cuối kỳ.`,
    action: { kind: 'link', to: '/app/tasks', label: () => t`Giao cân cả lô` },
  },
  MEMBERSHIP_CHANGED: {
    text: () => t`Có bò vào hoặc ra khỏi lô trong kỳ; chọn kỳ sau lần nhập hay bán cuối.`,
    action: { kind: 'none' },
  },
  UNKNOWN_MEMBERSHIP_HISTORY: {
    text: () => t`Kỳ bắt đầu trước khi hệ thống ghi lịch sử lô; chọn kỳ ngắn hơn.`,
    action: { kind: 'none' },
  },
  NO_CATTLE: {
    text: () => t`Lô không có bò trong kỳ.`,
    action: { kind: 'none' },
  },
  NON_POSITIVE_GAIN: {
    text: () => t`Tổng tăng trọng trong kỳ không dương.`,
    action: { kind: 'none' },
  },
};

/** A lot counts as weighed in a round on a day when this share of the animals it had that day were weighed. */
const ROUND_SHARE = 0.8;

/**
 * The days the lot was weighed as a round, oldest first: intake days and days when most of the lot was weighed. FCR is
 * read between two rounds, so every animal has an in-weight and an out-weight (the server counts a weighing for its
 * day). An animal sold or dead before a day is no longer counted in it.
 */
export const weighRounds = (lotId: string, cattle: Cattle[], weighIns: Measurement[]): string[] => {
  const cows = cattle.filter((c) => c.productionBatchId === lotId);
  const ids = new Set(cows.map((c) => c.id));
  const byDay = new Map<string, Set<string>>();
  const lastDay = new Map<string, string>();
  const mark = (day: string, id: string) => byDay.set(day, (byDay.get(day) ?? new Set()).add(id));
  for (const c of cows) if (c.entryDate) mark(c.entryDate, c.id);
  for (const m of weighIns) {
    if (!ids.has(m.cattleId)) continue;
    const day = m.measuredAt.slice(0, 10);
    mark(day, m.cattleId);
    if ((lastDay.get(m.cattleId) ?? '') < day) lastDay.set(m.cattleId, day);
  }
  return [...byDay.keys()].sort().filter((day) => {
    const present = cows.filter(
      (c) =>
        (c.entryDate ?? '') <= day &&
        (c.status === 'ACTIVE' || (lastDay.get(c.id) ?? c.entryDate ?? '') >= day),
    ).length;
    return present > 0 && byDay.get(day)!.size >= Math.ceil(present * ROUND_SHARE);
  });
};

/** A code the page does not know yet still shows, as the server sent it. */
export const reasonOf = (code: string): Reason =>
  REASONS[code] ?? { text: () => code, action: { kind: 'none' } };

/** Chat reuses the report wording without its action links or raw fallback codes. */
export const knownFcrReasonText = (code: string): string | null =>
  Object.hasOwn(REASONS, code) ? REASONS[code].text() : null;

export interface CowGrowth {
  cow: Cattle;
  /** Weigh-ins in the window, oldest first (the window's days, today included). */
  weighIns: Measurement[];
  /** Latest weight known: the last weigh-in, else the intake weight. */
  latestKg: number | null;
  latestAt: string | null;
  /** ADG of the last weigh-in against the one before it (the growth report's per weigh-in ADG). */
  lastAdg: number | null;
  /** Same as the lot card: (latest − intake) / days since intake, once weighed at least a week after intake. */
  sinceIntakeAdg: number | null;
}

/**
 * The lot's animals with their weigh-ins in [from, today] and both gains. Active animals always; sold or exited ones
 * only when weighed in the window. Lowest code first.
 */
export const cowsOf = (
  lotId: string,
  cattle: Cattle[],
  weighIns: Measurement[],
  from: string,
  today: string,
): CowGrowth[] => {
  const byCow = new Map<string, Measurement[]>();
  for (const m of weighIns) {
    const day = m.measuredAt.slice(0, 10);
    if (day < from || day > today) continue;
    byCow.set(m.cattleId, [...(byCow.get(m.cattleId) ?? []), m]);
  }
  return cattle
    .filter((c) => c.productionBatchId === lotId && (c.status === 'ACTIVE' || byCow.has(c.id)))
    .map((cow): CowGrowth => {
      const own = (byCow.get(cow.id) ?? []).sort((a, b) =>
        a.measuredAt.localeCompare(b.measuredAt),
      );
      const last = own[own.length - 1];
      const latestKg = last?.weightKg ?? cow.initialWeightKg ?? null;
      const days =
        last && cow.entryDate ? daysBetween(cow.entryDate, last.measuredAt.slice(0, 10)) : 0;
      return {
        cow,
        weighIns: own,
        latestKg,
        latestAt: last?.measuredAt ?? null,
        lastAdg: last?.adgKgPerDay ?? null,
        sinceIntakeAdg:
          last && cow.initialWeightKg != null && days >= MIN_GAIN_DAYS
            ? (last.weightKg - cow.initialWeightKg) / days
            : null,
      };
    })
    .sort((a, b) => (a.cow.code ?? '').localeCompare(b.cow.code ?? ''));
};
