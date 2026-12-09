import type { components } from '@/api/generated/core';
import type { components as MultiFarm } from '@/api/generated/multi-farm';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-core-v1.yaml. A member only reads farms they belong to.
export type Farm = components['schemas']['Farm'];
export type Province = components['schemas']['Province'];
export type NewFarm = MultiFarm['schemas']['FarmCreationEnvelope']['data'];

export const getFarm = (id: string) => apiRequest<Farm>(`/farms/${id}`, { farmId: id });

/** A farm whose full read is refused (403) still shows its setup (name, address, place, status) to the switcher. */
export const getFarmSetup = (id: string) => apiRequest<Farm>(`/farms/${id}/setup`, { farmId: id });

/** Public 34-province catalog, cached by the server for a day. */
export const listProvinces = () => apiRequest<Province[]>('/provinces', { anonymous: true });

/**
 * Creates a farm owned by the signed-in account (openapi-multi-farm). Within the farm count of the owner's plan the
 * farm is ACTIVE at once; a full count (or an account over its Free limits) answers 409 FARM_LIMIT_REACHED
 * with `{ limit, planName }`.
 */
export const createFarm = (
  body: { name: string; address: string | null; countryCode: string; provinceCode: string | null },
  idempotencyKey: string,
) =>
  apiRequest<NewFarm>('/farms', {
    method: 'POST',
    body,
    idempotencyKey,
  });
