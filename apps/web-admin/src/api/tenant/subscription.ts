import type { components } from '@/api/generated/core';
import type { components as Orders } from '@/api/generated/subscription-orders';
import { apiRequest, type PageResponse } from '@/api/http';

// Contracts: docs/api/openapi-core-v1.yaml (subscription read + public plan catalog),
// and openapi-subscription-orders-v1.yaml. Orders name one of the owner's farms in
// the path; the plan they pay for covers the whole account.
export type ServicePlan = components['schemas']['ServicePlan'];
export type SubscriptionOrder = Orders['schemas']['Order'];
export type Checkout = Orders['schemas']['Checkout'];
export type OrderOperation = SubscriptionOrder['operation'];


export const listServicePlans = () =>
  apiRequest<ServicePlan[]>('/service-plans', { anonymous: true });

/** Orders still open (prepared, dispatched or awaiting reconciliation); paid ones leave the list. */
export const listSubscriptionOrders = (farmId: string) =>
  apiRequest<PageResponse<SubscriptionOrder>>(`/farms/${farmId}/subscription/orders`, {
    farmId,
    query: { size: 20 },
  });

/** Read one local order without calling PayOS; reflects webhook settlement and background reconciliation. */
export const getSubscriptionOrder = (farmId: string, orderId: string) =>
  apiRequest<SubscriptionOrder>(`/farms/${farmId}/subscription/orders/${orderId}`, { farmId });

export const prepareSubscriptionOrder = (
  farmId: string,
  body: {
    planId: string;
    expectedPlanVersion: number;
    operation: OrderOperation;
    /** Legacy v3 owner-account purchase: the herd size the plan is bought for. */
    herdSize?: number | null;
    /** Fixed-period v4 purchase/renew/upgrade: 1 (monthly) or 12 (yearly). */
    billingPeriodMonths?: 1 | 12 | null;
    /** Optimistic lock on the selected fixed period price revision. */
    expectedPriceRevision?: number | null;
  },
  idempotencyKey: string,
) =>
  apiRequest<SubscriptionOrder>(`/farms/${farmId}/subscription/orders`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** Creates (or returns) the PayOS link and QR for an order; the amount is the server's. */
export const startCheckout = (farmId: string, orderId: string) =>
  apiRequest<Checkout>(`/farms/${farmId}/subscription/orders/${orderId}/checkout`, {
    method: 'POST',
    farmId,
  });

/** Asks PayOS for the order's state. The server allows one call per 30 s and answers 429 inside it. */
export const reconcileOrder = (farmId: string, orderId: string) =>
  apiRequest<Checkout>(`/farms/${farmId}/subscription/orders/${orderId}/reconcile`, {
    method: 'POST',
    farmId,
  });

/**
 * Ends an open order the owner no longer wants. Without a QR yet it ends at once; with one, PayOS is asked to cancel the
 * link and the order ends only if PayOS confirms nothing was paid (a payment that arrived meanwhile still counts).
 */
export const cancelOrder = (farmId: string, orderId: string) =>
  apiRequest<SubscriptionOrder>(`/farms/${farmId}/subscription/orders/${orderId}/cancel`, {
    method: 'POST',
    farmId,
  });
