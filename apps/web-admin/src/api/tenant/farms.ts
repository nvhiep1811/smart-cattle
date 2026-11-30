import type { components as Accounts } from '@/api/generated/account-farm-onboarding';
import type { components } from '@/api/generated/core';
import type { components as MultiFarm } from '@/api/generated/multi-farm';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-core-v1.yaml. A member only reads farms they belong to.
export type Farm = components['schemas']['Farm'];
export type Province = components['schemas']['Province'];
export type AccountOnboarding = Accounts['schemas']['AccountOnboarding'];
export type NewFarm = MultiFarm['schemas']['FarmCreationEnvelope']['data'];

export const getFarm = (id: string) => apiRequest<Farm>(`/farms/${id}`, { farmId: id });

/**
 * A farm still waiting for its first payment (PENDING_ACTIVATION) refuses the full read (403) but still shows its
 * setup (name, address, place, status), which is all the billing board and the farm switcher need.
 */
export const getFarmSetup = (id: string) => apiRequest<Farm>(`/farms/${id}/setup`, { farmId: id });

/** Public 34-province catalog, cached by the server for a day. */
export const listProvinces = () => apiRequest<Province[]>('/provinces', { anonymous: true });

/** The account's farm cap and whether its one Free allocation is still unused (openapi-account-farm-onboarding). */
export const getAccountOnboarding = () => apiRequest<AccountOnboarding>('/account/onboarding');

/**
 * Creates a farm owned by the signed-in account (openapi-multi-farm). AUTO spends the account's Free allocation
 * when it is unused; otherwise the farm waits for its first payment (PENDING_ACTIVATION).
 */
export const createFarm = (
  body: { name: string; address: string | null; countryCode: string; provinceCode: string | null },
  idempotencyKey: string,
) =>
  apiRequest<NewFarm>('/farms', {
    method: 'POST',
    body: { ...body, activationMode: 'AUTO' },
    idempotencyKey,
  });
