import type { components } from '@/api/generated/inventory';
import { apiRequest } from '@/api/http';

// Contract: docs/api/openapi-inventory-v1.yaml (kho thẻ tai). A tag's status is read from the herd by code: free, being
// issued by an intake, worn by a cow in the herd, to be put back (fell off a cow still here), gone with its cow, or lost.
export type EarTag = components['schemas']['EarTag'];
export type EarTagStatus = EarTag['status'];
export type EarTagStock = components['schemas']['EarTagStock'];

export const listEarTags = (farmId: string, status?: EarTagStatus) =>
  apiRequest<EarTagStock>('/ear-tags', { farmId, query: status ? { status } : undefined });

/** Owner only: tags bought in; codes already in the stock are left as they are. */
export const addEarTags = (farmId: string, codes: string[]) =>
  apiRequest<{ added: number }>('/ear-tags', { method: 'POST', farmId, body: { codes } });

/** Owner only: a free tag written off as lost or damaged. */
export const writeOffEarTag = (farmId: string, id: string, note: string | null) =>
  apiRequest<EarTag>(`/ear-tags/${id}/lost`, { method: 'POST', farmId, body: { note } });

/** Owner only: the tag of a cow still in the herd fell off or broke; it waits to be put back with the same number. */
export const reportFallenEarTag = (farmId: string, id: string, note: string | null) =>
  apiRequest<EarTag>(`/ear-tags/${id}/fell`, { method: 'POST', farmId, body: { note } });

/** Owner only: the cow wears the same number again. */
export const retagEarTag = (farmId: string, id: string) =>
  apiRequest<EarTag>(`/ear-tags/${id}/retagged`, { method: 'POST', farmId });
