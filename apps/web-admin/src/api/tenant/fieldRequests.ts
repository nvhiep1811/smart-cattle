import type { components } from '@/api/generated/field-requests';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-field-requests-v1.yaml. Workers send typed requests (move, isolation, supply); only the
// owner decides: hand the move to a person, confirm a move the worker already made, acknowledge a supply, or reject.

type S = components['schemas'];
export type FieldRequest = S['FieldRequest'];
export type FieldRequestStatus = S['Status'];

/** The farm's requests, newest first (the owner sees every request). */
export const listFieldRequests = (farmId: string) =>
  apiRequest<PageResponse<FieldRequest>>('/field-requests', { farmId, query: { size: 50 } });

const decide = <B>(farmId: string, id: string, action: string, body: B, idempotencyKey: string) =>
  apiRequest<FieldRequest>(`/field-requests/${id}/${action}`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** A move handed to the person the owner picks; the cows move when the owner accepts the handed-in work. */
export const assignFieldRequest = (
  farmId: string,
  id: string,
  body: S['AssignRequest'],
  key: string,
) => decide(farmId, id, 'assign', body, key);

/** The worker already moved the cows: the owner confirms it, at the time the worker gave. */
export const recordFieldRequest = (
  farmId: string,
  id: string,
  body: S['RecordRequest'],
  key: string,
) => decide(farmId, id, 'record', body, key);

/** A supply request acknowledged (purchasing happens outside the app). */
export const orderFieldRequest = (
  farmId: string,
  id: string,
  body: S['NoteRequest'],
  key: string,
) => decide(farmId, id, 'order', body, key);

export const rejectFieldRequest = (
  farmId: string,
  id: string,
  body: S['RejectRequest'],
  key: string,
) => decide(farmId, id, 'reject', body, key);
