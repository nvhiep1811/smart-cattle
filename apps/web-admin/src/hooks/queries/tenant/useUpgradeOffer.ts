import { useQuery } from '@tanstack/react-query';
import {
  getActiveSubscription,
  listServicePlans,
  type ServicePlan,
} from '@/api/tenant/subscription';

const STALE_MS = 10 * 60_000;

export interface UpgradeOffer {
  currentPlanName: string;
  plan: ServicePlan;
  /** Up to three feature lines from the plan's metadata. */
  highlights: string[];
}

/** The next paid plan above the farm's current one, or null when there is nothing to upgrade to. */
export const useUpgradeOffer = (farmId: string | null) => {
  const active = useQuery({
    queryKey: ['tenant', 'subscription', farmId],
    queryFn: () => getActiveSubscription(farmId!),
    enabled: !!farmId,
    staleTime: STALE_MS,
  });
  const plans = useQuery({
    queryKey: ['service-plans'],
    queryFn: listServicePlans,
    staleTime: STALE_MS,
  });

  const current = plans.data?.find((p) => p.id === active.data?.planId);
  const next =
    active.data && plans.data
      ? plans.data
          .filter((p) => p.price > (current?.price ?? 0) && p.billingPeriodMonths !== null)
          .sort((a, b) => a.price - b.price)[0]
      : undefined;

  const offer: UpgradeOffer | null =
    active.data && next
      ? {
          currentPlanName: active.data.planName,
          plan: next,
          highlights: next.features.filter((f): f is string => typeof f === 'string').slice(0, 3),
        }
      : null;
  return offer;
};
