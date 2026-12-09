import type { components } from '@/api/generated/task-acceptance';
import { fetchWithAuth } from '@/api/apiClient';
import type { Phases } from '@smartcattle/task-core';
import { apiRequest, type PageResponse } from '@/api/http';
import type { WorkTask } from './workTasks';
import { readPhoto } from '../imageLine';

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

/**
 * Owner only: hand the lots' plans out to their keepers for the coming days (each item one task for the primary keeper,
 * shared with the other). Items already handed out or called off are left alone, so asking again is safe.
 */
export type HandOut = components['schemas']['HandOut'];
export const handOutPlans = (farmId: string, from: string, days: number) =>
  apiRequest<HandOut>('/care-plans/hand-out', { method: 'POST', farmId, body: { from, days } });

/** A lot's keepers (người phụ trách) over time, oldest first; toDate null while they keep it. */
export type LotKeeper = components['schemas']['Keeper'];
export const listLotKeepers = (farmId: string, lotId: string) =>
  apiRequest<LotKeeper[]>(`/production-batches/${lotId}/keepers`, { farmId });

/** A lot handover (bàn giao lô): what became, or would become, of each of the lot's tasks. */
export type LotHandover = components['schemas']['Handover'];
export type LotHandoverItem = LotHandover['items'][number];
export type KeepersRequest = components['schemas']['KeepersRequest'];
/** Who keeps each running lot (one worker, one lot). */
export type LotKeeping = components['schemas']['LotKeeping'];

/**
 * Owner only: hand the lot over to one or two keepers from a date, done whole or not at all. The same idempotency key
 * answers the same handover again (a retry).
 */
export const setLotKeepers = (
  farmId: string,
  lotId: string,
  body: KeepersRequest,
  idempotencyKey: string,
) =>
  apiRequest<LotHandover>(`/production-batches/${lotId}/keepers`, {
    method: 'PUT',
    farmId,
    body,
    idempotencyKey,
  });

/** Owner only: what the handover would do; nothing is written. */
export const previewLotKeepers = (farmId: string, lotId: string, body: KeepersRequest) =>
  apiRequest<LotHandover>(`/production-batches/${lotId}/keepers/preview`, {
    method: 'POST',
    farmId,
    body,
  });

/** Owner only: who keeps each running lot from today on. */
export const listRunningLotKeepers = (farmId: string) =>
  apiRequest<LotKeeping[]>('/lot-keepers', { farmId });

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

/**
 * The specs of some tasks (their review state and a "Không làm được" report). The server takes 50 ids a call, so a
 * busy day is read 50 at a time, side by side.
 */
export const listTaskSpecs = async (farmId: string, taskIds: string[]) => {
  const chunks: string[][] = [];
  for (let i = 0; i < taskIds.length; i += 50) chunks.push(taskIds.slice(i, i + 50));
  const pages = await Promise.all(
    chunks.map((ids) =>
      apiRequest<TaskSpec[]>('/work-task-specs', { farmId, query: { taskIds: ids.join(',') } }),
    ),
  );
  return pages.flat();
};

/** Owner only: a task's type, review level and the evidence its worker turns in (replaces what it had). */

export const putTaskSpec = (
  farmId: string,
  taskId: string,
  body: {
    taskType: string;
    reviewLevel?: ReviewLevel | null;
    evidence?: Evidence[] | null;
    /** A move only: where the task's named cows go once the owner accepts the work. */
    toBarnId?: string | null;
    /** Tiêm phòng / Tẩy giun only: the drug given, so each cow's withdrawal is known when it is sold. */
    medicationId?: string | null;
  },
) => apiRequest<TaskSpec>(`/work-tasks/${taskId}/spec`, { method: 'PUT', farmId, body });

/** Owner only: the cows a task is done to (replaces the list). */
export const putTaskTargets = (farmId: string, taskId: string, cattleIds: string[]) =>
  apiRequest<unknown>(`/work-tasks/${taskId}/targets`, {
    method: 'PUT',
    farmId,
    body: { cattleIds },
  });

/**
 * Cows walked to another barn whose move waits for the owner: the worker's app already shows them in the new barn,
 * the herd record keeps them in the old one until the owner accepts; a refusal leaves them there.
 */
export type PendingMove = components['schemas']['PendingMove'];
export const listPendingMoves = (farmId: string) =>
  apiRequest<PendingMove[]>('/work-tasks/pending-moves', { farmId });

export type ReviewState = components['schemas']['Review']['state'];
export type ReviewItem = components['schemas']['ReviewItem'];
export type ReviewEvent = components['schemas']['ReviewEvent'];
export type ReviewRequest = components['schemas']['ReviewRequest'];
export type StepPhotos = components['schemas']['StepPhotos'];

/** Photos bound to a task's photo steps (owner or assignee), each with an authenticated download path. */
export const listStepPhotos = (farmId: string, taskId: string) =>
  apiRequest<StepPhotos[]>(`/work-tasks/${taskId}/evidence-files`, { farmId });

/** A step photo as an object URL; the caller revokes it. */
export const fetchStepPhoto = (farmId: string, downloadPath: string) =>
  readPhoto(() =>
    fetchWithAuth(downloadPath.replace(/^\/api\/v1/, ''), { headers: { 'X-Farm-Id': farmId } }),
  );

/** A side photo of readings (its skin set), whole or as a thumbnail of a long edge; for the owner and the work's people. */
export const fetchSidePhoto = (farmId: string, id: string, edge?: 160 | 480) =>
  readPhoto(() =>
    fetchWithAuth(`/reading-side-photos/${id}/image${edge ? `?w=${edge}` : ''}`, {
      headers: { 'X-Farm-Id': farmId },
    }),
  );

export type SidePhoto = components['schemas']['SidePhoto'];
export type SkinScan = components['schemas']['SkinScan'];
export type Readings = components['schemas']['Readings'];
export type ReadingSignal = components['schemas']['ReadingSignal'];
export type MemberPoints = components['schemas']['MemberPoints'];
export type PointLine = components['schemas']['PointLine'];

/** A month of the workers' points book (yyyy-MM): an owner sees every worker, a worker only themselves. */
export const getWorkerPoints = (farmId: string, month: string) =>
  apiRequest<MemberPoints[]>('/worker-points', { farmId, query: { month } });

/**
 * A cow of work done cow by cow, as recorded: Kiểm tra đàn marks it fine (ok); a cow showing signs, or each cow of a
 * lot's Cập nhật thông số, has its own readings ticket (readingsTaskId); a cow not done is skipped with a note.
 */
export interface TaskTarget {
  cattleId: string;
  code: string;
  position: number;
  skipped: 'NOT_FOUND' | 'SICK' | 'OTHER' | null;
  doneAt: string | null;
  lastWeightKg: number | null;
  lastTemperature: number | null;
  ok: boolean;
  readingsTaskId: string | null;
  note: string | null;
}

/** Owner or assignee: the task's cows in order. */
export const listTaskTargets = (farmId: string, taskId: string) =>
  apiRequest<TaskTarget[]>(`/work-tasks/${taskId}/targets`, { farmId });

/** What a worker measured of a cow on their own (held out of the cow's record until the owner accepts it). */
export const getTaskReadings = (farmId: string, taskId: string) =>
  apiRequest<Readings>(`/work-tasks/${taskId}/readings`, { farmId });

/** Owner only: handed-in work in these review states (waiting: longest first; accepted: latest first). */
export const listReviews = (farmId: string, state: ReviewState, include?: string | null) =>
  apiRequest<ReviewItem[]>('/work-task-reviews', {
    farmId,
    // include: a task opened from a link comes first, so the 50-row list never cuts it off.
    query: include ? { state, include } : { state },
  });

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

export type LateExcuseRequest = components['schemas']['LateExcuseRequest'];
export type LateExcuse = LateExcuseRequest['reason'];

/** Owner only, once: the work's lateness is excused with why, and its late points come back. */
export const excuseLate = (farmId: string, taskId: string, body: LateExcuseRequest) =>
  apiRequest<TaskSpec>(`/work-tasks/${taskId}/late-excuse`, { method: 'POST', farmId, body });

export type LotDocument = components['schemas']['LotDocument'];
export type LotDocumentCreateRequest = components['schemas']['LotDocumentCreateRequest'];

/** An intake's purchase papers (the owner, or the people doing it). */
export const getIntakeDocuments = (farmId: string, taskId: string) =>
  apiRequest<LotDocument[]>(`/work-tasks/${taskId}/intake/documents`, { farmId });

/** Owner: the lot's papers (tủ hồ sơ), from the intakes accepted into it. */
export const getLotDocuments = (farmId: string, lotId: string) =>
  apiRequest<LotDocument[]>(`/production-batches/${lotId}/documents`, { farmId });

/** Owner: attach purchase or sale papers (images or PDF) directly into a lot's cabinet. */
export const createLotDocument = (
  farmId: string,
  lotId: string,
  body: LotDocumentCreateRequest,
  key: string,
) =>
  apiRequest<LotDocument>(`/production-batches/${lotId}/documents`, {
    method: 'POST',
    farmId,
    body,
    idempotencyKey: key,
  });

/** Owner: a paper renamed (who and when are kept). */
export const renameLotDocument = (farmId: string, id: string, name: string, key: string) =>
  apiRequest<LotDocument>(`/lot-documents/${id}`, {
    method: 'PATCH',
    farmId,
    body: { name },
    idempotencyKey: key,
  });

/** Where a task belongs: the run it is a cow's part of, its lot, its type. */
export type WorkLink = components['schemas']['WorkLink'];

/** The tasks' links, 50 ids a call (the server's limit), side by side. */
export const listWorkLinks = async (farmId: string, taskIds: string[]) => {
  const chunks: string[][] = [];
  for (let i = 0; i < taskIds.length; i += 50) chunks.push(taskIds.slice(i, i + 50));
  const pages = await Promise.all(
    chunks.map((ids) =>
      apiRequest<WorkLink[]>('/work-task-links', { farmId, query: { taskIds: ids.join(',') } }),
    ),
  );
  return pages.flat();
};

/** Nhập kho: what a task receives (owner only; the worker counts blind). */
export interface StockReceiptRequest {
  lines: { kind: 'FEED' | 'MEDICATION'; itemId: string; quantity: number; unitPrice: number }[];
}

/** One ordered line of a Nhập kho task, as the server keeps it (movementId once it is in the store). */
export interface StockReceiptLine {
  line: number;
  kind: 'FEED' | 'MEDICATION';
  itemId: string;
  itemName: string | null;
  unit: string | null;
  quantity: number;
  unitPrice: number;
  movementId: string | null;
}

export const getStockReceipt = (farmId: string, taskId: string) =>
  apiRequest<StockReceiptLine[]>(`/work-tasks/${taskId}/stock-receipt`, { farmId });

export const putStockReceipt = (farmId: string, taskId: string, body: StockReceiptRequest) =>
  apiRequest<unknown>(`/work-tasks/${taskId}/stock-receipt`, { method: 'PUT', farmId, body });

/** Each task's phase and lateness at the server's time (spec 2026-11-29-trang-thai-viec): at most 200 ids a read. */
export const getTaskPhases = (farmId: string, ids: string[]) =>
  apiRequest<Phases>('/work-tasks/phases', { farmId, query: { ids: ids.join(',') } });
