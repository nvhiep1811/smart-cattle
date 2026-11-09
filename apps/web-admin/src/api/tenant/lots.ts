import type { components } from '@/api/generated/core';
import { apiRequest } from '@/api/http';
import type { ProductionBatch } from './herd';

// Contracts: docs/api/openapi-core-v1.yaml (POST /production-batches), openapi-scoped-financial-v1.yaml
// (owner only, [from, to) dates, at most 366 days) and openapi-fcr-v1.json (owners and workers, [from, to)
// local date-times). Both reports answer 200 with what is identified; FCR is null with reasons when ineligible.
export type NewProductionBatch = components['schemas']['CreateProductionBatchRequest'];
export type BatchFinancial = components['schemas']['Report'];
export type FcrAssessment = components['schemas']['FcrAssessment'];

/** Owner only. A new lot, ACTIVE unless stated. */
export const createProductionBatch = (
  farmId: string,
  body: NewProductionBatch,
  idempotencyKey: string,
) =>
  apiRequest<ProductionBatch>('/production-batches', {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** Revenue, identified expenses and their difference for one lot over [from, to). */
export const getBatchFinancial = (farmId: string, batchId: string, from: string, to: string) =>
  apiRequest<BatchFinancial>(`/reports/production-batches/${batchId}/financial`, {
    farmId,
    query: { from, to },
  });

/** Feed kg per gain kg for one lot over [from, to) (dates; sent as local midnights). */
export const getBatchFcr = (farmId: string, batchId: string, from: string, to: string) =>
  apiRequest<FcrAssessment>(`/production-batches/${batchId}/fcr`, {
    farmId,
    query: { from: `${from}T00:00:00`, to: `${to}T00:00:00` },
  });
