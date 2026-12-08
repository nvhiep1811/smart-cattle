import { useMemo } from 'react';
import type { ServicePlan } from '@/api/tenant/subscription';
import { useAuth } from '@/hooks/useAuth';
import { formulaQuote, gainLines, herdFor } from '@/modules/tenant/account/components/planItems';
import { useAccountOverview, usePlanQuote } from './useAccount';
import { useOpenOrders, useServicePlans } from './useFarmsBilling';

export type UpgradeOffer =
  /** The next plan on sale above the owner's, priced for the herd they have now. */
  | {
      kind: 'upgrade';
      key: string;
      currentPlanName: string;
      plan: ServicePlan;
      /** Yearly price for the herd the owner keeps (the server's quote). */
      price: number;
      highlights: string[];
    }
  /** An order the owner started and has not paid yet: finish it, do not sell another plan on top. */
  | { kind: 'pending'; key: string; farmId: string; planName: string; price: number };

/**
 * What the sidebar card suggests, read from the owner's account (the plan covers every farm):
 * - an order waiting for payment on any owned farm → "continue paying" it;
 * - otherwise the cheapest plan on sale above the current one, with only what it adds;
 * - nothing on the top plan, while a cheaper plan is booked for the renewal, or in the grace week (renewing comes
 *   first; the server refuses an upgrade then), and nothing until the server has priced it for the owner's herd.
 */
export const useUpgradeOffer = (farmId: string | null): UpgradeOffer | null => {
  const { apiUser } = useAuth();
  const ownedIds = useMemo(
    () =>
      (apiUser?.memberships ?? [])
        .filter((m) => m.status === 'ACTIVE' && m.role === 'FARM_OWNER')
        .map((m) => m.farmId),
    [apiUser],
  );
  const open = useOpenOrders(ownedIds);
  const overview = useAccountOverview(farmId).data;
  const plans = useServicePlans().data;

  const current = plans?.find((p) => p.id === overview?.plan.id);
  const next =
    overview && plans && !overview.scheduledChange && overview.plan.state !== 'GRACE'
      ? plans
          .filter((p) => p.purchasable && p.formula && p.price > (current?.price ?? 0))
          .sort((a, b) => a.price - b.price)[0]
      : undefined;
  // Priced for the herd the owner keeps now (over-limit owners keep more than their plan), rounded up to a size the
  // next plan sells.
  const kept = Math.max(
    overview?.plan.cows ?? 0,
    overview?.meters.find((m) => m.key === 'cows')?.used ?? 0,
  );
  const cows = next ? herdFor(next, kept) : null;
  const quote = usePlanQuote(farmId, next?.id ?? null, cows).data;

  const pending = open.orders[0];
  if (pending)
    return {
      kind: 'pending',
      key: pending.order.id,
      farmId: pending.farmId,
      planName: pending.order.offer.name,
      price: pending.order.offer.price,
    };
  if (!overview || !next || !quote) return null;
  const nextQuote = formulaQuote(next, cows);
  return {
    kind: 'upgrade',
    key: next.id,
    currentPlanName: overview.plan.name,
    plan: next,
    price: quote.quote.priceVnd,
    highlights: nextQuote
      ? gainLines(nextQuote, current ? formulaQuote(current, cows) : null).slice(0, 3)
      : [],
  };
};
