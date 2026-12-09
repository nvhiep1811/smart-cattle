import type { components } from '../../../api/generated/core.ts';

type AccountMeter = components['schemas']['OwnerAccountMeter'];
type AccountPlan = components['schemas']['OwnerAccountPlan'];

// The pure side of the Tài khoản page: how a meter reads, and which herd sizes the buyer may pick.

/** Herd sizes are bought in steps; the public catalogue does not carry the step, so the page assumes the standard 50. */
export const COW_STEP = 50;
export const MAX_SELF_BUY_COWS = 1000;

export const METER_ORDER: AccountMeter['key'][] = ['cows', 'staff', 'scan', 'bot', 'farms'];

export type MeterTone = 'ok' | 'warn' | 'full';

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
