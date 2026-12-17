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

/** Live farm-scoped cattle code probe (returns 200 with empty list when absent, never 404). */
export const searchCattleByCode = async (
  farmId: string,
  search: string,
  status?: 'ACTIVE',
): Promise<{ items: Cattle[]; truncated: boolean }> => {
  const res = await apiRequest<PageResponse<Cattle>>('/cattle', {
    farmId,
    query: { search, status, page: 0, size: 10 },
  });
  return { items: res.items, truncated: res.page.totalElements > res.items.length };
};

/** The barns a lot stands in, its first barn first (a lot may need several barns; a barn holds one running lot). */
export const lotBarnIds = (lot: Pick<ProductionBatch, 'barnId' | 'barnIds'>): string[] =>
  lot.barnIds?.length ? lot.barnIds : lot.barnId ? [lot.barnId] : [];

/** Owner only: one more barn for a running lot; animals standing there join it. */
export const addLotBarn = (farmId: string, lotId: string, barnId: string) =>
  apiRequest<ProductionBatch>(`/production-batches/${lotId}/barns/${barnId}`, {
    method: 'PUT',
    farmId,
  });

/** Owner only: a barn the running lot no longer uses (none of its animals there, and not its only barn). */
export const removeLotBarn = (farmId: string, lotId: string, barnId: string) =>
  apiRequest<ProductionBatch>(`/production-batches/${lotId}/barns/${barnId}`, {
    method: 'DELETE',
    farmId,
  });

/** Every production batch (lot) of the farm. */
export const listProductionBatches = (farmId: string) =>
  allPages<ProductionBatch>('/production-batches', farmId);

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
