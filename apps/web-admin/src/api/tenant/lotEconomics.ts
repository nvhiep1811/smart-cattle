import type { components } from '@/api/generated/core';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-core-v1.yaml (GET /production-batches/{id}/economics). Owners only.
export type LotEconomics = components['schemas']['LotEconomics'];
export type CowEconomics = components['schemas']['CowEconomics'];
export type LotPricePoint = components['schemas']['LotPricePoint'];
export type LotHerd = components['schemas']['LotHerd'];
export type HerdCow = components['schemas']['HerdCow'];

/** A lot's numbers cow by cow (intake, weighings, sale or exit, costs) and the farm's sale prices by lot. */
export const getLotEconomics = (farmId: string, lotId: string) =>
  apiRequest<LotEconomics>(`/production-batches/${lotId}/economics`, { farmId });

/** A lot's cows without money (intake, weighings, sale weight, exits, illness): open to every plan, Free included. */
export const getLotHerd = (farmId: string, lotId: string) =>
  apiRequest<LotHerd>(`/production-batches/${lotId}/herd`, { farmId });
