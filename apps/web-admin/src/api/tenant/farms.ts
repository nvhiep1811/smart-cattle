import type { components } from '@/api/generated/core';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-core-v1.yaml. A member only reads farms they belong to.
export type Farm = components['schemas']['Farm'];
export type Province = components['schemas']['Province'];

export const getFarm = (id: string) => apiRequest<Farm>(`/farms/${id}`, { farmId: id });

/** Public 34-province catalog, cached by the server for a day. */
export const listProvinces = () => apiRequest<Province[]>('/provinces', { anonymous: true });
