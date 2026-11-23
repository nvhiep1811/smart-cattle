import type { components as Reports } from '@/api/generated/farm-reports';
import type { components as Growth } from '@/api/generated/growth-report';
import { apiRequest, type PageResponse } from '@/api/http';

// Contracts: openapi-farm-reports-v1.yaml (GET /production-batches/{id}/fattening), openapi-growth-report-v1.yaml
// (GET /reports/growth), openapi-fcr-v1.json (POST …/feed-completeness-confirmations). Owner only. Formulas:
// docs/api/phase1d-fcr-contract.md (FCR = feed kg / gain kg) and phase2a4d-growth-report.md (ADG per weigh-in).
export type FatteningSummary = Reports['schemas']['FatteningSummary'];
export type FcrReason = FatteningSummary['fcr']['reasons'][number];
export type Measurement = Growth['schemas']['Measurement'];

/** A lot's feed, gain and FCR over [from, to) (dates, local midnight; to must not be after today). */
export const getFattening = (farmId: string, batchId: string, from: string, to: string) =>
  apiRequest<FatteningSummary>(`/production-batches/${batchId}/fattening`, {
    farmId,
    query: { from: `${from}T00:00:00`, to: `${to}T00:00:00` },
  });

/** Every weigh-in of the farm in [from, to) (dates), oldest first, each with its ADG against the previous one. */
export const listGrowth = async (farmId: string, from: string, to: string) => {
  const items: Measurement[] = [];
  for (let page = 0; page < 40; page++) {
    const res = await apiRequest<{ measurements: PageResponse<Measurement> }>('/reports/growth', {
      farmId,
      query: { from, to, page, size: 50 },
    });
    items.push(...res.measurements.items);
    if (page + 1 >= res.measurements.page.totalPages) break;
  }
  return items;
};

/** Owner states that every feeding of the lot in [from, to) is recorded; FCR may then be computed. */
export const confirmFeed = (
  farmId: string,
  batchId: string,
  from: string,
  to: string,
  idempotencyKey: string,
) =>
  apiRequest<unknown>(`/production-batches/${batchId}/feed-completeness-confirmations`, {
    method: 'POST',
    farmId,
    body: { from: `${from}T00:00:00`, to: `${to}T00:00:00`, confirmed: true },
    idempotencyKey,
  });
