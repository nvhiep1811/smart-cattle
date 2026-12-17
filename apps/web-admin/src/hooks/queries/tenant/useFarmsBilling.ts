import { useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { useCallback } from 'react';
import {
  listServicePlans,
  listSubscriptionOrders,
  type SubscriptionOrder,
} from '@/api/tenant/subscription';
import { isOpenOrder } from '@/modules/tenant/billing/billingModel';
import { accountKeys } from './useAccount';

// Billing reads name the farm in the path, so they live outside the ['tenant'] keys that a farm switch drops.
export const billingKeys = {
  all: ['billing'] as const,
  orders: (farmId: string) => ['billing', 'orders', farmId] as const,
  checkout: (orderId: string) => ['billing', 'checkout', orderId] as const,
  order: (farmId: string, orderId: string) => ['billing', 'order', farmId, orderId] as const,
  plans: ['service-plans'] as const,
};

export interface FarmOrder {
  farmId: string;
  order: SubscriptionOrder;
}

const STALE_MS = 60_000;

/**
 * Orders still waiting for payment across the given farms (the owner's plan is paid through one of them). Used to
 * offer "Tiếp tục thanh toán" instead of a second order, and by the PayOS return page to find the order it came for.
 */
export const useOpenOrders = (farmIds: string[]) =>
  useQueries({
    queries: farmIds.map((id) => ({
      queryKey: billingKeys.orders(id),
      queryFn: async () =>
        (await listSubscriptionOrders(id)).items
          .filter(isOpenOrder)
          .map((order): FarmOrder => ({ farmId: id, order })),
      staleTime: STALE_MS,
    })),
    combine: (results) => ({
      orders: results.flatMap((r) => r.data ?? []),
      isLoading: results.some((r) => r.isLoading),
    }),
  });

export const useServicePlans = () =>
  useQuery({ queryKey: billingKeys.plans, queryFn: listServicePlans, staleTime: STALE_MS });

/** After a payment, a cancellation or a conflict: re-read orders, catalog versions and the owner's plan. */
export const useRefreshBilling = () => {
  const client = useQueryClient();
  return useCallback(
    (farmId?: string) =>
      Promise.all([
        client.invalidateQueries({
          queryKey: farmId ? billingKeys.orders(farmId) : billingKeys.all,
        }),
        client.invalidateQueries({ queryKey: billingKeys.plans }),
        client.invalidateQueries({ queryKey: ['billing', 'checkout'] }),
        client.invalidateQueries({ queryKey: ['billing', 'order'] }),
        client.invalidateQueries({ queryKey: accountKeys.all }),
        client.invalidateQueries({ queryKey: ['tenant', 'subscription'] }),
      ]),
    [client],
  );
};
