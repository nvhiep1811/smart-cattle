import type { components as Plans } from '@/api/generated/sale-plans';
import type { components as Sales } from '@/api/generated/sale-transactions';
import type { components as Tasks } from '@/api/generated/task-acceptance';
import { apiRequest, type PageResponse } from '@/api/http';

// Contracts: docs/api/openapi-sale-plans-v1.yaml, openapi-sale-transactions-v1.yaml, openapi-task-acceptance-v1.yaml.
// Phiếu xuất bán: a sale plan of a lot's cows, its weighing handed to a worker, then the sale at their weights.
export type SalePlanHeader = Plans['schemas']['Header'];
export type SalePlanItem = Plans['schemas']['Item'];
export type WeighTask = Plans['schemas']['WeighTask'];
export type SaleLine = Sales['schemas']['LineRequest'];
export type TaskTarget = Tasks['schemas']['Target'];

export interface SalePlan extends SalePlanHeader {
  items: SalePlanItem[];
}

export const listSalePlans = (farmId: string) =>
  apiRequest<PageResponse<SalePlanHeader>>('/sale-plans', { farmId, query: { page: 0, size: 50 } });

export const getSalePlan = (farmId: string, id: string) =>
  apiRequest<SalePlan>(`/sale-plans/${id}`, { farmId });

export const createSalePlan = (
  farmId: string,
  body: {
    name: string;
    expectedSaleDate: string;
    note?: string | null;
    items: {
      cattleId: string;
      expectedWeightKg: number;
      expectedPricePerKg: number;
      preparationStatus: 'PLANNED';
    }[];
  },
  idempotencyKey: string,
) => apiRequest<SalePlan>('/sale-plans', { method: 'POST', farmId, body, idempotencyKey });

/** The plan's weighing task; null when none was handed out yet. */
export const getWeighTask = async (farmId: string, planId: string) => {
  try {
    return await apiRequest<WeighTask>(`/sale-plans/${planId}/weigh-task`, { farmId });
  } catch (e) {
    if ((e as { status?: number }).status === 404) return null;
    throw e;
  }
};

export const giveWeighTask = (
  farmId: string,
  planId: string,
  body: { membershipId: string; at: string },
  idempotencyKey: string,
) =>
  apiRequest<WeighTask>(`/sale-plans/${planId}/weigh-task`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** The cows named on a task with what was recorded for each. */
export const getTaskTargets = (farmId: string, taskId: string) =>
  apiRequest<TaskTarget[]>(`/work-tasks/${taskId}/targets`, { farmId });

/** Sells at the weighed weights: a preview, then its confirmation. */
export const sellAtWeights = async (
  farmId: string,
  body: {
    soldAt: string;
    buyerInfo: string | null;
    documentCode: string | null;
    items: SaleLine[];
  },
  key: string,
) => {
  const preview = await apiRequest<{ id: string }>('/sale-transactions/preview', {
    method: 'POST',
    farmId,
    body,
    idempotencyKey: `${key}-preview`,
  });
  return apiRequest<{ id: string; totalAmount: number }>('/sale-transactions/confirm', {
    method: 'POST',
    farmId,
    body: { previewId: preview.id },
    idempotencyKey: `${key}-confirm`,
  });
};
