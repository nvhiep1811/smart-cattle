import { useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback } from 'react';
import { ApiError } from '@/api/http';
import { getAccountOnboarding } from '@/api/tenant/farms';
import {
  getActiveSubscription,
  getLifecycle,
  listServicePlans,
  listSubscriptionOrders,
  type ActiveSubscription,
  type Lifecycle,
  type SubscriptionOrder,
} from '@/api/tenant/subscription';
import { getEntitlements, type Entitlements } from '@/api/tenant/workers';
import { isOpenOrder } from '@/modules/tenant/billing/billingModel';

// Billing reads name the farm in the path, so they live outside the ['tenant'] keys that a farm switch drops.
export const billingKeys = {
  all: ['billing'] as const,
  farm: (farmId: string) => ['billing', 'farm', farmId] as const,
  checkout: (orderId: string) => ['billing', 'checkout', orderId] as const,
  order: (farmId: string, orderId: string) => ['billing', 'order', farmId, orderId] as const,
  account: ['billing', 'account'] as const,
  plans: ['service-plans'] as const,
};

export interface FarmBilling {
  farmId: string;
  /** Null for a farm still waiting for its first payment. */
  active: ActiveSubscription | null;
  entitlements: Entitlements;
  lifecycle: Lifecycle | null;
  /** Orders not yet settled and not expired. */
  openOrders: SubscriptionOrder[];
}

const settled = <T>(r: PromiseSettledResult<T>) => (r.status === 'fulfilled' ? r.value : null);

/** One farm's plan, limits, scheduled changes and open orders, read in parallel. */
const loadFarmBilling = async (farmId: string): Promise<FarmBilling> => {
  const [active, entitlements, lifecycle, orders] = await Promise.allSettled([
    getActiveSubscription(farmId),
    getEntitlements(farmId),
    getLifecycle(farmId),
    listSubscriptionOrders(farmId),
  ]);
  // Entitlements carry the access state every row needs; the rest only add detail.
  // Entitlements carry the access state every row needs; active subscription 404 is expected while unpaid/expired,
  // but any non-404 error must surface instead of silently rendering a paid farm as "no plan".
  if (entitlements.status === 'rejected') throw entitlements.reason;
  if (active.status === 'rejected') {
    const err = active.reason;
    if (!(err instanceof ApiError && err.status === 404)) throw err;
  }
  return {
    farmId,
    active: settled(active),
    entitlements: entitlements.value,
    lifecycle: settled(lifecycle),
    // Still waiting: not expired locally, not ended unpaid by PayOS, and not already settled.
    openOrders: (settled(orders)?.items ?? []).filter(isOpenOrder),
  };
};

const STALE_MS = 60_000;

/** Billing of every farm the account owns, keyed by farm id. */
export const useFarmsBilling = (farmIds: string[]) =>
  useQueries({
    queries: farmIds.map((id) => ({
      queryKey: billingKeys.farm(id),
      queryFn: () => loadFarmBilling(id),
      staleTime: STALE_MS,
    })),
    combine: (results) => ({
      byFarm: new Map(results.flatMap((r) => (r.data ? [[r.data.farmId, r.data] as const] : []))),
      isLoading: results.some((r) => r.isLoading),
      error: results.find((r) => r.error)?.error ?? null,
      refetch: () => Promise.all(results.map((r) => r.refetch())),
    }),
  });

export const useServicePlans = () =>
  useQuery({ queryKey: billingKeys.plans, queryFn: listServicePlans, staleTime: STALE_MS });

/** The account's farm cap and unused Free allocation; null when the server does not offer it yet. */
export const useAccountOnboarding = () =>
  useQuery({
    queryKey: billingKeys.account,
    queryFn: () => getAccountOnboarding().catch(() => null),
    staleTime: STALE_MS,
  });

/** After a payment, a cancellation, a conflict or a new farm: re-read billing, catalog versions and the sidebar's upgrade card. */
export const useRefreshBilling = () => {
  const client = useQueryClient();
  return useCallback(
    (farmId?: string) =>
      Promise.all([
        client.invalidateQueries({ queryKey: farmId ? billingKeys.farm(farmId) : billingKeys.all }),
        client.invalidateQueries({ queryKey: billingKeys.plans }),
        client.invalidateQueries({ queryKey: ['billing', 'checkout'] }),
        client.invalidateQueries({ queryKey: ['billing', 'order'] }),
        client.invalidateQueries({ queryKey: billingKeys.account }),
        client.invalidateQueries({ queryKey: ['tenant', 'subscription'] }),
      ]),
    [client],
  );
};
