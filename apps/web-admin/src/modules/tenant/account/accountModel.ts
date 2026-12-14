import type { components } from '../../../api/generated/core.ts';

type AccountMeter = components['schemas']['OwnerAccountMeter'];
type AccountPlan = components['schemas']['OwnerAccountPlan'];
type ServicePlan = components['schemas']['ServicePlan'];

// The pure side of the Tài khoản page: how a meter reads, and which herd sizes or billing periods the buyer may pick.

/** Herd sizes are bought in steps; the public catalogue does not carry the step, so the page assumes the standard 50. */
export const COW_STEP = 50;
export const MAX_SELF_BUY_COWS = 1000;

export const METER_ORDER: AccountMeter['key'][] = ['cows', 'staff', 'scan', 'bot', 'farms'];

export type MeterTone = 'ok' | 'warn' | 'full';
export type BillingPeriodMonths = 1 | 12;

/** used / limit, 0 when unlimited or the limit is zero. */
export const meterRatio = (m: Pick<AccountMeter, 'used' | 'limit'>) =>
  m.limit && m.limit > 0 ? Math.min(1, m.used / m.limit) : 0;

/** Amber from 85% (a farm count at its limit is normal, not an alarm); red only once the limit is passed. */
export const meterTone = (m: Pick<AccountMeter, 'used' | 'limit'>): MeterTone => {
  if (!m.limit || m.limit <= 0) return 'ok';
  if (m.used > m.limit) return 'full';
  return m.used / m.limit >= 0.85 ? 'warn' : 'ok';
};

/** A meter with limit 0 is not part of this plan (shown as "Có ở gói …"); null limit means unlimited. */
export const meterIncluded = (m: Pick<AccountMeter, 'limit'>) => m.limit === null || m.limit > 0;

/** The meters in canvas order, ignoring any key the page does not know. */
export const orderedMeters = (meters: AccountMeter[]) =>
  METER_ORDER.flatMap((key) => meters.filter((m) => m.key === key));

/** Smallest herd size the buyer may pick: what is kept today, rounded up to the step. */
export const minCows = (kept: number) => Math.max(COW_STEP, Math.ceil(kept / COW_STEP) * COW_STEP);

export const clampCows = (cows: number, kept: number) =>
  Math.min(MAX_SELF_BUY_COWS, Math.max(minCows(kept), cows));

/** A price at the current herd size is free when nothing is payable. */
export const isFreePlan = (plan: Pick<AccountPlan, 'priceVnd'>) => plan.priceVnd <= 0;

/** ≈ price per month, to the nearest thousand (the plans are paid once a year). */
export const monthlyOf = (priceVnd: number) =>
  priceVnd > 0 ? Math.round(priceVnd / 12 / 1000) * 1000 : 0;

// Free is assigned automatically. Only paid offers can be quoted or selected.
export const canChangeToPlan = (plan: Pick<ServicePlan, 'defaultPlan' | 'purchasable'>) =>
  !plan.defaultPlan && plan.purchasable;

/** True when a catalog plan uses fixed monthly/yearly pricing instead of legacy per-cow formulas. */
export const isFixedPlan = (plan: Pick<ServicePlan, 'pricingModel'> | null | undefined) =>
  plan?.pricingModel === 'FIXED_PERIOD';

/** True when the active catalog exposes fixed-period plans. */
export const isFixedCatalog = (plans: Pick<ServicePlan, 'pricingModel'>[]) =>
  plans.some((p) => p.pricingModel === 'FIXED_PERIOD');

type PlanSelection = {
  planId: string;
  cows?: number | null;
  billingPeriodMonths?: BillingPeriodMonths | null;
};

export const planQuoteInput = (
  plan: Pick<ServicePlan, 'id' | 'pricingModel'>,
  cows: number | null,
  billingPeriodMonths: BillingPeriodMonths,
): PlanSelection =>
  isFixedPlan(plan) ? { planId: plan.id, billingPeriodMonths } : { planId: plan.id, cows };

export const matchesSchedule = (scheduled: PlanSelection | null, choice: PlanSelection) =>
  scheduled?.planId === choice.planId &&
  (scheduled.billingPeriodMonths ?? null) === (choice.billingPeriodMonths ?? null) &&
  (scheduled.cows ?? null) === (choice.cows ?? null);

export const renewalInput = (
  current: Pick<AccountPlan, 'id' | 'cows' | 'billingPeriodMonths'>,
  scheduled: PlanSelection | null,
  currentOffer?: Pick<ServicePlan, 'pricingModel'>,
): PlanSelection => {
  // Legacy terms are annual. Preserve that period if the same plan has moved to fixed pricing.
  if (!scheduled && current.billingPeriodMonths == null && isFixedPlan(currentOffer)) {
    return { planId: current.id, billingPeriodMonths: 12 };
  }
  const planId = scheduled?.planId ?? current.id;
  const target = scheduled ?? current;
  return target.billingPeriodMonths != null
    ? { planId, billingPeriodMonths: target.billingPeriodMonths }
    : { planId, cows: target.cows };
};

/** Finds the server-published price entry for 1 month or 12 months. */
export const periodPriceOf = (
  plan: Pick<ServicePlan, 'billingPeriods'> | null | undefined,
  months: BillingPeriodMonths,
) => plan?.billingPeriods?.find((p) => p.billingPeriodMonths === months) ?? null;

/** True when an AI meter uses a fixed N-hour window (e.g. WINDOW_5H) rather than a UTC monthly bucket. */
export const isWindowMeter = (m: Pick<AccountMeter, 'resets'>) =>
  typeof m.resets === 'string' && /^WINDOW_\d+H$/.test(m.resets);

/** Window length in hours parsed from WINDOW_<N>H (defaults to 5). */
export const windowHoursOf = (m: Pick<AccountMeter, 'resets'>): number => {
  const match = typeof m.resets === 'string' ? /^WINDOW_(\d+)H$/.exec(m.resets) : null;
  const parsed = match ? Number(match[1]) : 5;
  return Number.isFinite(parsed) && parsed > 0 ? parsed : 5;
};

/** Wake up only when the displayed minute changes or a window expires. */
export const nextMeterTick = (resets: (string | null | undefined)[], now: number) => {
  let next: number | null = null;
  for (const reset of resets) {
    if (!reset) continue;
    const remaining = Date.parse(reset) - now;
    if (remaining > 0) next = Math.min(next ?? 60_000, remaining % 60_000 || 60_000);
  }
  return next;
};

/** Remaining hours/minutes until an active AI window resets; null when inactive or already expired. */
export const windowCountdown = (
  resetsAt: string | null | undefined,
  nowMs: number,
): { hours: number; minutes: number } | null => {
  if (!resetsAt) return null;
  const targetMs = Date.parse(resetsAt);
  if (!Number.isFinite(targetMs) || targetMs <= nowMs) return null;
  const totalMinutes = Math.max(1, Math.ceil((targetMs - nowMs) / 60_000));
  return { hours: Math.floor(totalMinutes / 60), minutes: totalMinutes % 60 };
};

/** Formats a server-computed savings percentage (e.g. 16.67 -> "16,67%", 20 -> "20%"). */
export const formatSavingsPercent = (pct: number | null | undefined): string | null => {
  if (pct == null || !Number.isFinite(pct) || pct <= 0) return null;
  const rounded = Math.round(pct * 100) / 100;
  const text = Number.isInteger(rounded)
    ? String(rounded)
    : rounded.toFixed(2).replace(/0+$/, '').replace('.', ',');
  return `${text}%`;
};
