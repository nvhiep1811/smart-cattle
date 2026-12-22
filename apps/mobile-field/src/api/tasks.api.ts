import type { Phases } from '@smartcattle/task-core';
import { api, ApiError } from './client';

export type WorkTaskStatus = 'PLANNED' | 'IN_PROGRESS' | 'COMPLETED' | 'CANCELLED';
export type WorkTaskSourceType = 'STANDALONE' | 'FEEDING' | 'CARE' | 'VACCINATION';
export type WorkTaskPriority = 'LOW' | 'NORMAL' | 'HIGH' | 'URGENT';

export interface WorkTask {
  id: string;
  farmId: string;
  feedingScheduleId?: string | null;
  careScheduleId?: string | null;
  vaccinationScheduleId?: string | null;
  scheduledAt: string;
  assignedMembershipId: string;
  status: WorkTaskStatus;
  sourceType: WorkTaskSourceType;
  title?: string | null;
  description?: string | null;
  dueAt?: string | null;
  priority?: WorkTaskPriority | null;
  progressPercent: number;
  progressNote?: string | null;
  result?: string | null;
  cancellationReason?: string | null;
  startedAt?: string | null;
  completedAt?: string | null;
  version: number;
}

export interface PageResponse<T> {
  items: T[];
  page: { page: number; size: number; totalElements: number; totalPages: number };
}

export const listWorkTasks = (
  farmId: string,
  params: {
    assignedMembershipId?: string;
    from?: string;
    to?: string;
    status?: WorkTaskStatus;
    page?: number;
    size?: number;
  },
) =>
  api<PageResponse<WorkTask>>('/work-tasks', {
    farmId,
    query: {
      assignedMembershipId: params.assignedMembershipId,
      from: params.from,
      to: params.to,
      status: params.status,
      page: params.page ?? 0,
      // The contract caps a page at 50 rows (backend PageResponse.validate rejects more with 400).
      size: params.size ?? 50,
    },
  });

/** Each task's phase and lateness at the server's time (spec 2026-11-29-trang-thai-viec); at most 200 ids a read. */
export const getTaskPhases = (farmId: string, ids: string[]) =>
  api<Phases>('/work-tasks/phases', { farmId, query: { ids: ids.join(',') } });

/** One task by id, whatever its day (a late one opened from its own day). */
export const getWorkTask = (farmId: string, id: string) =>
  api<WorkTask>(`/work-tasks/${id}`, { farmId });

export const startWorkTask = (farmId: string, id: string, version: number, key: string) =>
  api<WorkTask>(`/work-tasks/${id}/start`, {
    method: 'POST',
    farmId,
    body: { expectedVersion: version },
    headers: { 'Idempotency-Key': key },
  });

export const updateTaskProgress = async (
  farmId: string,
  id: string,
  data: { expectedVersion: number; progressPercent: number; progressNote?: string },
  key: string,
) => {
  const receipt = await api<WorkTask>(`/work-tasks/${id}/progress`, {
    method: 'PATCH',
    farmId,
    body: data,
    headers: { 'Idempotency-Key': key },
  });
  if (receipt?.id !== id || receipt.farmId !== farmId)
    throw new ApiError(0, 'NETWORK', 'Missing or mismatched progress receipt');
  return receipt;
};

export const completeWorkTask = (
  farmId: string,
  id: string,
  data: { expectedVersion: number; result?: string },
  key: string,
) =>
  api<WorkTask>(`/work-tasks/${id}/complete`, {
    method: 'POST',
    farmId,
    body: data,
    headers: { 'Idempotency-Key': key },
  });
