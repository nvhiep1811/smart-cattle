import type { components } from '@/api/generated/health';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-health-v1.json /medications (owner). withdrawalPeriodDays: days after a dose before the
// cow may be sold (thời gian phân rã thuốc); a sale is blocked until the latest dose has cleared.
export type Medication = components['schemas']['Medication'];
export type MedicationRequest = components['schemas']['MedicationRequest'];

const PAGE = 50;

/** Every drug of the farm: the server pages at most 50, so read page after page. */
export const listMedications = async (farmId: string): Promise<Medication[]> => {
  const all: Medication[] = [];
  for (let page = 0; ; page += 1) {
    const res = await apiRequest<PageResponse<Medication>>('/medications', {
      farmId,
      query: { page, size: PAGE },
    });
    all.push(...res.items);
    if (res.items.length < PAGE) return all;
  }
};

export const createMedication = (farmId: string, body: MedicationRequest, idempotencyKey: string) =>
  apiRequest<Medication>('/medications', { method: 'POST', farmId, body, idempotencyKey });

export const patchMedication = (
  farmId: string,
  id: string,
  /** confirmPriceJump: the owner confirmed a > 3× / < ⅓ reference price change (else 409 PRICE_JUMP_UNCONFIRMED). */
  body: MedicationRequest & { confirmPriceJump?: boolean },
  idempotencyKey: string,
) =>
  apiRequest<Medication>(`/medications/${id}`, { method: 'PATCH', farmId, body, idempotencyKey });
