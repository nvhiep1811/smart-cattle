import type { components } from '@/api/generated/core';
import type { components as AcceptanceComponents } from '@/api/generated/task-acceptance';
import { fetchWithAuth } from '@/api/apiClient';
import { apiRequest } from '@/api/http';
import { readPhoto } from '../imageLine';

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
export const fetchScanImage = (farmId: string, scanId: string, edge?: 160 | 480) =>
  readPhoto(
    () =>
      fetchWithAuth(`/diagnoses/${scanId}/image${edge ? `?w=${edge}` : ''}`, {
        headers: { 'X-Farm-Id': farmId },
      }),
    'diagnosis',
  );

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

export type OwnerReadingRequest = AcceptanceComponents['schemas']['OwnerReadingRequest'];
export type OwnerReadingResult = AcceptanceComponents['schemas']['OwnerReadingResult'];

/** Owner only: record weight, temperature, and condition directly (strictly no photos). */
export const recordOwnerReading = (
  farmId: string,
  cattleId: string,
  body: OwnerReadingRequest,
  idempotencyKey: string,
) =>
  apiRequest<OwnerReadingResult>(`/cattle/${cattleId}/owner-readings`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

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
