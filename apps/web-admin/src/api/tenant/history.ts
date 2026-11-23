import type { components } from '@/api/generated/core';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-core-v1.yaml (GET /cattle/{id}/log, GET /production-batches/{id}/log). Owners only.
export type HistoryEvent = components['schemas']['HistoryEvent'];

/** Everything recorded on a cow, newest first. */
export const getCowLog = (farmId: string, cattleId: string) =>
  apiRequest<HistoryEvent[]>(`/cattle/${cattleId}/log`, { farmId });

/** A lot's history, newest first. */
export const getLotLog = (farmId: string, lotId: string) =>
  apiRequest<HistoryEvent[]>(`/production-batches/${lotId}/log`, { farmId });
