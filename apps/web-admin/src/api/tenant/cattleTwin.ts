import type { components } from '@/api/generated/core';
import { fetchWithAuth } from '@/api/apiClient';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-core-v1.yaml (GET /cattle/{cattleId}/twin, GET /diagnoses/{id}/image). Owners and
// field workers of the farm. Skin scans, their photos and body locations come from the field app.
export type CattleTwin = components['schemas']['CattleTwin'];
export type TwinScan = CattleTwin['scans'][number];
export type TwinLesion = CattleTwin['lesions'][number];
export type TwinCase = CattleTwin['cases'][number];
export type LesionLocation = components['schemas']['LesionLocation'];

export const getCattleTwin = (farmId: string, cattleId: string) =>
  apiRequest<CattleTwin>(`/cattle/${cattleId}/twin`, { farmId });

/** A scan photo as an object URL; the caller revokes it. */
export const fetchScanImage = async (farmId: string, scanId: string) => {
  const response = await fetchWithAuth(`/diagnoses/${scanId}/image`, {
    headers: { 'X-Farm-Id': farmId },
  });
  if (!response.ok) throw new Error(String(response.status));
  return URL.createObjectURL(await response.blob());
};

/** The key is made once per dialog, so a retried submit records one weigh-in. */
export const recordWeight = (
  farmId: string,
  cattleId: string,
  measuredAt: string,
  weightKg: number,
  idempotencyKey: string,
) =>
  apiRequest<unknown>(`/cattle/${cattleId}/growth-records`, {
    method: 'POST',
    farmId,
    body: { measuredAt, weightKg },
    idempotencyKey,
  });

export interface HealthInput {
  observedAt: string;
  symptoms: string;
  severity: 'MILD' | 'MODERATE' | 'SEVERE';
  temperature?: number;
  followUp?: string;
}

export const recordHealth = (
  farmId: string,
  cattleId: string,
  body: HealthInput,
  idempotencyKey: string,
) =>
  apiRequest<unknown>('/health-records', {
    method: 'POST',
    farmId,
    body: { cattleId, ...body },
    idempotencyKey,
  });
