import type { ServicePlan } from '@/api/tenant/subscription';
import { useFarmsBilling, useServicePlans } from './useFarmsBilling';

export type UpgradeOffer =
  /** A plan above the farm's current one that is on sale. */
  | {
      kind: 'upgrade';
      key: string;
      currentPlanName: string;
      plan: ServicePlan;
      highlights: string[];
    }
  /** An order the farm started and has not paid yet: finish it, do not sell another plan on top. */
  | { kind: 'pending'; key: string; planName: string; price: number; billingPeriodMonths: number };

/**
 * What the sidebar card suggests, from the same billing reads as the Gói cước page (shared cache):
 * - an open order → "continue paying" for that plan;
 * - otherwise the cheapest plan on sale above the current one, or nothing when the farm is already on the top plan.
 * The current plan is matched by id, then by code (plans are versioned, so an older subscription's id is not in
 * today's catalog). When it cannot be matched at all, nothing is suggested rather than guessing "free".
 */
export const useUpgradeOffer = (farmId: string | null): UpgradeOffer | null => {
  const billing = useFarmsBilling(farmId ? [farmId] : []).byFarm.get(farmId ?? '');
  const plans = useServicePlans().data;
  if (!billing || !plans) return null;

  const order = billing.openOrders[0];
  if (order)
    return {
      kind: 'pending',
      key: order.id,
      planName: order.offer.name,
      price: order.offer.price,
      billingPeriodMonths: order.offer.billingPeriodMonths,
    };

  const active = billing.active;
  if (!active) return null;
  const current =
    plans.find((p) => p.id === active.planId) ?? plans.find((p) => p.code === active.planCode);
  if (!current) return null;

  const next = plans
    .filter((p) => p.purchasable && p.billingPeriodMonths !== null && p.price > current.price)
    .sort((a, b) => a.price - b.price)[0];
  if (!next) return null;
  return {
    kind: 'upgrade',
    key: next.id,
    currentPlanName: active.planName,
    plan: next,
    highlights: next.features.filter((f): f is string => typeof f === 'string').slice(0, 3),
  };
};
