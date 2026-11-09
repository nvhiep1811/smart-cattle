import type { components } from '@/api/generated/task-acceptance';
import { fetchWithAuth } from '@/api/apiClient';
import { apiRequest, type PageResponse } from '@/api/http';
import type { WorkTask } from './workTasks';

// Contract: docs/api/openapi-task-acceptance-v1.yaml. One task taxonomy for the portal and the field app, each
// task's evidence, and lots' care plans handed out day by day.
export type TaskCatalog = components['schemas']['Catalog'];
export type TaskType = components['schemas']['TaskType'];
export type TaskGroup = components['schemas']['Group'];
export type Evidence = components['schemas']['Evidence'];
export type EvidenceKind = components['schemas']['EvidenceKind'];
export type ReviewLevel = components['schemas']['ReviewLevel'];
export type TaskSpec = components['schemas']['Spec'];
export type PlanDay = components['schemas']['Day'];
export type PlanDayItem = components['schemas']['DayItem'];
export type CatchUp = components['schemas']['CatchUp'];

export const getTaskTypes = (farmId: string) => apiRequest<TaskCatalog>('/task-types', { farmId });

/** A date's tasks of every lot whose plan covers it, with suggestions and what is handed out already. */
export const getPlanDay = (farmId: string, date: string) =>
  apiRequest<PlanDay>('/care-plans/day', { farmId, query: { date } });

/** Owner only: hand one plan item out to a person as a work task. */
export const assignPlanItem = (
  farmId: string,
  body: { productionBatchId: string; date: string; slot: string; membershipId: string },
  idempotencyKey: string,
) =>
  apiRequest<PlanDayItem>('/care-plans/day/assign', {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** Owner only: the lot vaccine doses sick cows missed that are due by the date (tiêm bù). */
export const getCatchUps = (farmId: string, date: string) =>
  apiRequest<CatchUp[]>('/care-plans/catch-up', { farmId, query: { date } });

/** Owner only: hand the doses due of one vaccine out as one task naming the cows. */
export const assignCatchUps = (
  farmId: string,
  body: { ids: string[]; membershipId: string; at: string },
  idempotencyKey: string,
) =>
  apiRequest<CatchUp[]>('/care-plans/catch-up/assign', {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });

/** Every live work task scheduled on the date (owner sees all), for each person's load; pages of 50. */
export const listDayWork = async (farmId: string, date: string) => {
  const next = new Date(Date.parse(`${date}T00:00:00Z`) + 86_400_000).toISOString().slice(0, 10);
  const all: WorkTask[] = [];
  for (let page = 0; page < 20; page++) {
    const res = await apiRequest<PageResponse<WorkTask>>('/work-tasks', {
      farmId,
      query: { from: `${date}T00:00:00`, to: `${next}T00:00:00`, page, size: 50 },
    });
    all.push(...res.items);
    if (res.items.length < 50) break;
  }
  return all.filter((t) => t.status !== 'CANCELLED');
};

/** Owner only: a task's type, review level and the evidence its worker turns in (replaces what it had). */
/** The specs of some tasks (their review state and a "Không làm được" report). */
export const listTaskSpecs = (farmId: string, taskIds: string[]) =>
  apiRequest<TaskSpec[]>('/work-task-specs', { farmId, query: { taskIds: taskIds.join(',') } });

export const putTaskSpec = (
  farmId: string,
  taskId: string,
  body: { taskType: string; reviewLevel?: ReviewLevel | null; evidence?: Evidence[] | null },
) => apiRequest<TaskSpec>(`/work-tasks/${taskId}/spec`, { method: 'PUT', farmId, body });

export type ReviewState = components['schemas']['Review']['state'];
export type ReviewItem = components['schemas']['ReviewItem'];
export type ReviewEvent = components['schemas']['ReviewEvent'];
export type ReviewRequest = components['schemas']['ReviewRequest'];
export type StepPhotos = components['schemas']['StepPhotos'];

/** Photos bound to a task's photo steps (owner or assignee), each with an authenticated download path. */
export const listStepPhotos = (farmId: string, taskId: string) =>
  apiRequest<StepPhotos[]>(`/work-tasks/${taskId}/evidence-files`, { farmId });

/** A step photo as an object URL; the caller revokes it. */
export const fetchStepPhoto = async (farmId: string, downloadPath: string) => {
  const response = await fetchWithAuth(downloadPath.replace(/^\/api\/v1/, ''), {
    headers: { 'X-Farm-Id': farmId },
  });
  if (!response.ok) throw new Error(String(response.status));
  return URL.createObjectURL(await response.blob());
};

/** Owner only: handed-in work in these review states (waiting: longest first; accepted: latest first). */
export const listReviews = (farmId: string, state: ReviewState) =>
  apiRequest<ReviewItem[]>('/work-task-reviews', { farmId, query: { state } });

/** Owner only: accept (at the hand-in time), accept anyway with a note, or return with a note. */
export const reviewTask = (
  farmId: string,
  taskId: string,
  body: ReviewRequest,
  idempotencyKey: string,
) =>
  apiRequest<TaskSpec>(`/work-tasks/${taskId}/review`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });
