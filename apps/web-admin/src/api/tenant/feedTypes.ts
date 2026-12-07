import type { components } from '@/api/generated/operations';
import type { components as Health } from '@/api/generated/health';
import { apiRequest } from '@/api/http';

// Contracts: docs/api/openapi-operations-v1 (/feed-types, owner) and openapi-health-v1.json (/medications, owner).
// referencePrice is the price of one unit (one bao, one ml…). A feeding or a treatment copies it when it is recorded,
// so changing it prices what is recorded from then on; past records keep the price they were recorded at.
export type FeedTypeRequest = components['schemas']['FeedTypeRequest'];
export type FeedTypePatch = components['schemas']['FeedTypePatch'] & {
  confirmPriceJump?: boolean;
};
export type FeedType = components['schemas']['FeedType'];
type MedicationPatch = Health['schemas']['MedicationPatch'] & {
  confirmPriceJump?: boolean;
};

export interface RepriceFeedLogsRequest {
  from: string;
  to: string;
  unitPrice: number;
  reason: string;
  productionBatchId?: string;
}

export interface RepriceFeedLogsResponse {
  replacedCount: number;
  oldTotalCost: number;
  newTotalCost: number;
}

export const createFeedType = (farmId: string, body: FeedTypeRequest, idempotencyKey: string) =>
  apiRequest<FeedType>('/feed-types', { method: 'POST', farmId, body, idempotencyKey });

export const patchFeedType = (
  farmId: string,
  id: string,
  body: FeedTypePatch,
  idempotencyKey: string,
) => apiRequest<FeedType>(`/feed-types/${id}`, { method: 'PATCH', farmId, body, idempotencyKey });

export const repriceFeedLogs = (
  farmId: string,
  feedTypeId: string,
  body: RepriceFeedLogsRequest,
  idempotencyKey: string,
) =>
  apiRequest<RepriceFeedLogsResponse>(`/feed-types/${feedTypeId}/reprice-logs`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

export const voidFeedLog = (
  farmId: string,
  logId: string,
  reason: string,
  idempotencyKey: string,
) =>
  apiRequest<unknown>(`/daily-feed-logs/${logId}/void`, {
    method: 'POST',
    farmId,
    body: { reason },
    idempotencyKey,
  });

/** Sets the price a drug is costed at from now on (PATCH keeps the other fields). */
export const setMedicationPrice = (
  farmId: string,
  id: string,
  referencePrice: number,
  idempotencyKey: string,
  confirmPriceJump?: boolean,
) =>
  apiRequest<unknown>(`/medications/${id}`, {
    method: 'PATCH',
    farmId,
    body: {
      referencePrice,
      ...(confirmPriceJump ? { confirmPriceJump: true } : {}),
    } satisfies MedicationPatch,
    idempotencyKey,
  });
