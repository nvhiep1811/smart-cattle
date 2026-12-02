import type { components } from '@/api/generated/core';
import type { components as Lifecycles } from '@/api/generated/subscription-lifecycle';
import type { components as Orders } from '@/api/generated/subscription-orders';
import { apiRequest, type PageResponse } from '@/api/http';

// Contracts: docs/api/openapi-core-v1.yaml (subscription read + public plan catalog),
// openapi-subscription-orders-v1.yaml and openapi-subscription-lifecycle-v1.yaml. Every route names its farm in
// the path, so an owner can read and pay for any of their farms without switching the portal to it.
export type ActiveSubscription = components['schemas']['ActiveSubscription'];
export type ServicePlan = components['schemas']['ServicePlan'];
export type SubscriptionOrder = Orders['schemas']['Order'];
export type Checkout = Orders['schemas']['Checkout'];
export type OrderOperation = SubscriptionOrder['operation'];
export type Lifecycle = Lifecycles['schemas']['Lifecycle'];

export const getActiveSubscription = (farmId: string) =>
  apiRequest<ActiveSubscription>(`/farms/${farmId}/subscription/active`, { farmId });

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
  body: { planId: string; expectedPlanVersion: number; operation: OrderOperation },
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

export const getLifecycle = (farmId: string) =>
  apiRequest<Lifecycle>(`/farms/${farmId}/subscription/lifecycle`, { farmId });

/** Stops renewal at the end of the paid term; nothing is refunded. */
export const scheduleCancellation = (
  farmId: string,
  active: ActiveSubscription,
  idempotencyKey: string,
) =>
  apiRequest<Lifecycles['schemas']['Cancellation']>(`/farms/${farmId}/subscription/cancellation`, {
    method: 'POST',
    farmId,
    body: { subscriptionId: active.id, expectedExpiresAt: active.expiresAt },
    idempotencyKey,
  });
