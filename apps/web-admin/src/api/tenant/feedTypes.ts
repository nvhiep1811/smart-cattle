import type { components } from '@/api/generated/operations';
import type { components as Health } from '@/api/generated/health';
import { apiRequest } from '@/api/http';

// Contracts: docs/api/openapi-operations-v1 (/feed-types, owner) and openapi-health-v1.json (/medications, owner).
// referencePrice is the price of one unit (one bao, one ml…). A feeding or a treatment copies it when it is recorded,
// so changing it prices what is recorded from then on; past records keep the price they were recorded at.
export type FeedTypeRequest = components['schemas']['FeedTypeRequest'];
export type FeedTypePatch = components['schemas']['FeedTypePatch'];
export type FeedType = components['schemas']['FeedType'];
type MedicationPatch = Health['schemas']['MedicationPatch'];

export const createFeedType = (farmId: string, body: FeedTypeRequest, idempotencyKey: string) =>
  apiRequest<FeedType>('/feed-types', { method: 'POST', farmId, body, idempotencyKey });

export const patchFeedType = (
  farmId: string,
  id: string,
  body: FeedTypePatch,
  idempotencyKey: string,
) => apiRequest<FeedType>(`/feed-types/${id}`, { method: 'PATCH', farmId, body, idempotencyKey });

/** Sets the price a drug is costed at from now on (PATCH keeps the other fields). */
export const setMedicationPrice = (
  farmId: string,
  id: string,
  referencePrice: number,
  idempotencyKey: string,
) =>
  apiRequest<unknown>(`/medications/${id}`, {
    method: 'PATCH',
    farmId,
    body: { referencePrice } satisfies MedicationPatch,
    idempotencyKey,
  });
