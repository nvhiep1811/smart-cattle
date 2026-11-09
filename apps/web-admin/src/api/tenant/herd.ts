import type { components } from '@/api/generated/core';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-core-v1.yaml (GET /cattle, GET /production-batches). Scoped by X-Farm-Id;
// owners and workers read them. The server caps a page at 50 rows.
export type Cattle = components['schemas']['Cattle'];
export type ProductionBatch = components['schemas']['ProductionBatch'];

const PAGE_SIZE = 50;

/** Every page of a farm list endpoint, read one after another. */
export const allPages = async <T>(
  path: string,
  farmId: string,
  query: Record<string, string> = {},
) => {
  const items: T[] = [];
  for (let page = 0; ; page++) {
    const res = await apiRequest<PageResponse<T>>(path, {
      farmId,
      query: { ...query, page, size: PAGE_SIZE },
    });
    items.push(...res.items);
    if (page + 1 >= res.page.totalPages) return items;
  }
};

/** Every active animal of the farm with its barn and lot. */
export const listActiveCattle = (farmId: string) =>
  allPages<Cattle>('/cattle', farmId, { status: 'ACTIVE' });

/** Every animal of the farm whatever its status, so a lot also counts those already sold or exited. */
export const listAllCattle = (farmId: string) => allPages<Cattle>('/cattle', farmId);

/** Every production batch (lot) of the farm. */
export const listProductionBatches = (farmId: string) =>
  allPages<ProductionBatch>('/production-batches', farmId);

export type NewCattle = components['schemas']['CreateCattleRequest'];

/** Owner only. Registers an animal with its intake (and optionally its barn and lot) in one command. */
export const createCattle = (farmId: string, body: NewCattle, idempotencyKey: string) =>
  apiRequest<Cattle>('/cattle', { method: 'POST', farmId, body, idempotencyKey });

type HistoryPage = NonNullable<components['schemas']['HistoryPageEnvelope']['data']>;
export type HistoryEvent = NonNullable<HistoryPage['items']>[number];
export type IntakeRecord = components['schemas']['IntakeRecord'];
export type MovementRecord = components['schemas']['MovementRecord'];
export type GrowthRecord = components['schemas']['GrowthRecord'];

/** Intake, barn moves and weigh-ins of one animal, every page, newest first. */
export const getCattleHistory = async (farmId: string, cattleId: string) => {
  const items: HistoryEvent[] = [];
  for (let page = 0; ; page++) {
    const res = await apiRequest<HistoryPage>(`/cattle/${cattleId}/history`, {
      farmId,
      query: { page, size: PAGE_SIZE },
    });
    items.push(...(res.items ?? []));
    if (!res.page || page + 1 >= res.page.totalPages) break;
  }
  return items.sort((a, b) => (b.occurredAt ?? '').localeCompare(a.occurredAt ?? ''));
};
