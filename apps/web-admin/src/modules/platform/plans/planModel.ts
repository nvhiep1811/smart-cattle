import { t } from '@lingui/core/macro';
import type { AdminPlan, PlanPolicy } from '@/api/admin/servicePlans';
import type { CardAction, CardLimits, PriceItem } from '@/components/domain/PriceCard';

// Pure reads of the admin catalogue for the Gói dịch vụ board. Text is built at render time, after a locale is
// active.

/** The four limits an admin sets. Cattle and workers: null is unlimited. Monthly AI: always a number. */
export type Limits = CardLimits;

export const LIMIT_KEYS = [
  'activeCattle',
  'workerSeats',
  'aiAgentMonthly',
  'aiVisionMonthly',
] as const;
export type LimitKey = (typeof LIMIT_KEYS)[number];

export const limitLabel = (key: LimitKey) =>
  ({
    activeCattle: t`Bò đang nuôi`,
    workerSeats: t`Nhân viên`,
    aiAgentMonthly: t`Trợ lý AI / tháng`,
    aiVisionMonthly: t`Quét bệnh / tháng`,
  })[key];

/** Cattle and workers may be left blank for "no limit"; the monthly AI meters must be a number. */
export const isCapacity = (key: LimitKey) => key === 'activeCattle' || key === 'workerSeats';

export const limitsOf = (plan: AdminPlan): Limits | null => {
  const l = plan.policy?.limits;
  if (!l) return null;
  return {
    activeCattle: l.activeCattle,
    workerSeats: l.workerSeats,
    aiAgentMonthly: 'aiAgentMonthly' in l ? l.aiAgentMonthly : 0,
    aiVisionMonthly: 'aiVisionMonthly' in l ? l.aiVisionMonthly : 0,
  };
};

/** A capability is on exactly when its monthly meter allows some use (the server rejects any other mix). */
export const policyOf = (l: Limits): PlanPolicy => ({
  schemaVersion: 2,
  capabilities: [
    ...(l.aiAgentMonthly > 0 ? (['AI_AGENT'] as const) : []),
    ...(l.aiVisionMonthly > 0 ? (['AI_VISION'] as const) : []),
  ],
  limits: l,
});

/** Inputs of the limit editor: digits only, blank = unlimited (capacity) or not set (monthly). */
export type LimitDraft = Record<LimitKey, string>;

export const draftOf = (l: Limits | null): LimitDraft => ({
  activeCattle: l?.activeCattle == null ? '' : String(l.activeCattle),
  workerSeats: l?.workerSeats == null ? '' : String(l.workerSeats),
  aiAgentMonthly: l ? String(l.aiAgentMonthly) : '',
  aiVisionMonthly: l ? String(l.aiVisionMonthly) : '',
});

export const digits = (v: string) => v.replace(/\D/g, '').slice(0, 12);

/** The limits a draft describes, or null while a monthly meter is still blank. */
export const limitsFromDraft = (d: LimitDraft): Limits | null => {
  if (d.aiAgentMonthly === '' || d.aiVisionMonthly === '') return null;
  return {
    activeCattle: d.activeCattle === '' ? null : Number(d.activeCattle),
    workerSeats: d.workerSeats === '' ? null : Number(d.workerSeats),
    aiAgentMonthly: Number(d.aiAgentMonthly),
    aiVisionMonthly: Number(d.aiVisionMonthly),
  };
};

export const sameLimits = (a: Limits | null, b: Limits | null) =>
  !!a && !!b && LIMIT_KEYS.every((k) => a[k] === b[k]);

/** Shown on cards and rows: ∞ for no limit. */
export const limitText = (v: number | null, format: (n: number) => string) =>
  v === null ? '∞' : format(v);

/** Same price and same period read as one offer on the ladder; cheaper first, the default plan leads. */
export const byPrice = (a: AdminPlan, z: AdminPlan) =>
  Number(z.plan.defaultPlan) - Number(a.plan.defaultPlan) ||
  a.plan.price / (a.plan.billingPeriodMonths || 1) -
    z.plan.price / (z.plan.billingPeriodMonths || 1) ||
  a.plan.name.localeCompare(z.plan.name, 'vi');

export type Shelf = 'ON_SALE' | 'OFF_SALE';

/** On sale (ACTIVE, the default plan included) or not (drafts and stopped plans: the API tells them apart only by
 *  whether a draft edit is accepted). */
export const shelfOf = (p: AdminPlan): Shelf => (p.status === 'ACTIVE' ? 'ON_SALE' : 'OFF_SALE');

/** "Tiêu chuẩn · năm" → TIEU_CHUAN_NAM; the same cleaning applies to a code typed by hand. */
export const cleanCode = (v: string) =>
  v
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .toUpperCase()
    .replace(/[^A-Z0-9_]+/g, '_')
    .replace(/_+/g, '_')
    .slice(0, 50);

export const codeFromName = (name: string) => cleanCode(name).replace(/^_+|_+$/g, '');

/** Why a code cannot be used (the server's rule: [A-Z][A-Z0-9_]{1,49}, unique), and a free one to use instead. */
export const codeProblem = (
  code: string,
  taken: Set<string>,
): { error: string; suggestion?: string } | null => {
  if (code.length < 2) return { error: t`Cần ít nhất 2 ký tự` };
  if (!/^[A-Z]/.test(code)) return { error: t`Bắt đầu bằng chữ cái` };
  if (taken.has(code)) {
    for (let n = 2; n < 100; n++) {
      const next = `${code.slice(0, 47)}_${n}`;
      if (!taken.has(next)) return { error: t`Mã này đã có`, suggestion: next };
    }
    return { error: t`Mã này đã có` };
  }
  return null;
};

export const PERIODS = [1, 3, 6, 12] as const;

export const periodText = (months: number | null) =>
  !months ? t`Không thời hạn` : months === 1 ? t`1 tháng` : t`${months} tháng`;

/** "/tháng", "/3 tháng" under a card's price. */
export const perText = (months: number | null) =>
  !months || months === 1 ? t`/tháng` : t`/${months} tháng`;

/** A plan as its price card; under the name, the code. */
export const itemOf = (
  p: AdminPlan,
  name = p.plan.name,
  price = p.plan.price,
  months = p.plan.billingPeriodMonths,
): PriceItem => ({
  id: p.plan.id,
  name,
  sub: p.plan.code,
  price,
  billingPeriodMonths: months,
  limits: limitsOf(p),
  chip: p.plan.defaultPlan ? t`Mặc định` : p.status === 'ACTIVE' ? undefined : t`Chưa bán`,
  muted: p.status !== 'ACTIVE',
});

/** What owners will read on the card's button; in the admin it is only a preview. */
export const previewAction = (item: PriceItem): CardAction => {
  const name = item.name;
  return { label: item.price > 0 ? t`Chọn ${name}` : t`Bắt đầu miễn phí` };
};
