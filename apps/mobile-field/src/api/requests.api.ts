import { api } from './client';
import type { Page } from './support.api';

// Contract: core-service domain/fieldrequest (POST/GET /field-requests). The owner decides on the web portal.

export type RequestType = 'CATTLE_MOVE' | 'ISOLATION' | 'SUPPLY';
export type RequestStatus = 'PENDING' | 'ASSIGNED' | 'COMPLETED' | 'REJECTED' | 'CANCELLED';
export type Urgency = 'NORMAL' | 'HIGH' | 'URGENT';

export interface NewFieldRequest {
  type: RequestType;
  urgency: Urgency;
  reason: string;
  cattleIds?: string[];
  toBarnId?: string;
  /** Farm-local date-time when the worker already moved the cow (an emergency), within the last 7 days. */
  alreadyMovedAt?: string;
  supplyName?: string;
  supplyQuantity?: number;
  supplyUnit?: string;
}

export interface FieldRequest {
  id: string;
  type: RequestType;
  status: RequestStatus;
  urgency: Urgency;
  reason: string;
  cattle: { cattleId: string; code: string; fromBarnName: string | null }[];
  toBarnName: string | null;
  supplyName: string | null;
  supplyQuantity: number | null;
  supplyUnit: string | null;
  decisionNote: string | null;
  workTaskId: string | null;
  createdAt: string;
  updatedAt: string;
  version: number;
}

export const createFieldRequest = (farmId: string, body: NewFieldRequest, key: string) =>
  api<FieldRequest>('/field-requests', {
    method: 'POST',
    farmId,
    body,
    headers: { 'Idempotency-Key': key },
  });

/** The worker's own requests, newest first. */
export const listMyRequests = (farmId: string) =>
  api<Page<FieldRequest>>('/field-requests', {
    farmId,
    query: { mine: 'true', page: 0, size: 50 },
  });

export const cancelFieldRequest = (farmId: string, id: string, expectedVersion: number) =>
  api<FieldRequest>(`/field-requests/${id}/cancel`, {
    method: 'POST',
    farmId,
    body: { expectedVersion },
  });
