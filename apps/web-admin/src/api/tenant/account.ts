import type { components } from '@/api/generated/core';
import type { components as Payments } from '@/api/generated/payment-history';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-core-v1.yaml (GET /account/overview, POST /subscription/quote). Both name the selected
// farm in X-Farm-Id only to check membership; the answer covers every farm the owner has.
export type AccountOverview = components['schemas']['OwnerAccountOverview'];
export interface AccountCapabilities {
  fcrReport: boolean;
  lotProfit: boolean;
  supportPriority?: boolean;
}
export type AccountMeter = components['schemas']['OwnerAccountMeter'];
export type AccountFarmUsage = components['schemas']['OwnerAccountFarmUsage'];
export type AccountPlan = components['schemas']['OwnerAccountPlan'];
export type PlanQuoteResult = components['schemas']['OwnerSubscriptionQuote'];
export type ScheduledChange = components['schemas']['OwnerScheduledChange'];
export type NextTerm = components['schemas']['OwnerNextPaidTerm'];

export interface QuoteOrScheduleBody {
  planId: string;
  cows?: number | null;
  billingPeriodMonths?: 1 | 12 | null;
}

export const getAccountOverview = (farmId: string) =>
  apiRequest<AccountOverview>('/account/overview', { farmId });

export const getAccountCapabilities = (farmId: string) =>
  apiRequest<AccountCapabilities>('/account/capabilities', { farmId });

export const quoteSubscription = (farmId: string, body: QuoteOrScheduleBody) =>
  apiRequest<PlanQuoteResult>('/subscription/quote', { method: 'POST', farmId, body });


/** A cheaper plan or smaller herd chosen for the next manual renewal; nothing is charged or applied by itself. */
export const scheduleChange = (farmId: string, body: QuoteOrScheduleBody) =>
  apiRequest<ScheduledChange>('/account/scheduled-change', { method: 'PUT', farmId, body });

export const cancelScheduledChange = (farmId: string) =>
  apiRequest<void>('/account/scheduled-change', { method: 'DELETE', farmId });

export type PaymentEntry = Payments['schemas']['PaymentHistoryEntry'];

/** The farm's payment trail, newest first (contract: openapi-payment-history-v1.yaml). */
export const listPayments = (farmId: string, page = 0, size = 20) =>
  apiRequest<PageResponse<PaymentEntry>>(`/farms/${farmId}/subscription/payments`, {
    farmId,
    query: { page, size },
  });
