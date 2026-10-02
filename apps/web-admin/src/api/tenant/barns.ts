import type { components } from '@/api/generated/core';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-core-v1.yaml (GET /barns/overview). Scoped by X-Farm-Id; owners and workers read it.
export type BarnOverview = components['schemas']['BarnOverview'];
export type BarnOverviewFarm = components['schemas']['BarnOverviewFarm'];
export type BarnSummary = components['schemas']['BarnSummary'];
export type BarnAttention = BarnSummary['attention'][number];

/** Health counts cover the last `days` days including today (server default 14). */
export const getBarnOverview = (farmId: string, days?: number) =>
  apiRequest<BarnOverview>('/barns/overview', { farmId, query: { days } });

export type Barn = components['schemas']['Barn'];
export type BarnLayout = components['schemas']['BarnLayout'];
export type BarnLayoutType = BarnLayout['layoutType'];
export type BarnPurpose = NonNullable<BarnLayout['purpose']>;
export type AreaNorm = components['schemas']['AreaNorm'];
export type BarnInput = components['schemas']['UpdateBarnRequest'];

/** Suggested floor area per head by barn purpose. */
export const listAreaNorms = (farmId: string) =>
  apiRequest<AreaNorm[]>('/barns/area-norms', { farmId });

/** Owner only. GROUP needs capacity; TIE_STALL and PEN derive it from rows × slots. */
export const createBarn = (farmId: string, body: BarnInput & { name: string }) =>
  apiRequest<Barn>('/barns', { method: 'POST', farmId, body });

/** Owner only. layout replaces the whole setup when sent. */
export const updateBarn = (farmId: string, id: string, body: BarnInput) =>
  apiRequest<Barn>(`/barns/${id}`, { method: 'PATCH', farmId, body });
