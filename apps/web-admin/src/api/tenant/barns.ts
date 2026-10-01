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
