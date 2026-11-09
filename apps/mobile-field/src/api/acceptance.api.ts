import { api } from './client';

// Contract: docs/api/openapi-task-acceptance-v1.yaml. One task taxonomy for the portal and this app, and the
// evidence each work task needs to be accepted.
export type EvidenceKind = 'cam' | 'vid' | 'doc' | 'num' | 'kg' | 'temp' | 'tag' | 'ok';
export type ReviewLevel = 'auto' | 'light' | 'verify' | 'strict';

export interface Evidence {
  kind: EvidenceKind;
  label: string;
  optional: boolean;
}

export interface TaskType {
  key: string;
  group: string;
  name: string;
  target: string;
  reviewLevel: ReviewLevel;
  evidence: Evidence[];
}

export interface TaskCatalog {
  groups: { key: string; name: string; color: string }[];
  types: TaskType[];
  evidenceKinds: EvidenceKind[];
  reviewLevels: ReviewLevel[];
}

export type EvidenceValue = number | string | boolean | (number | string)[];

/** Where the owner's review stands; handedInAt / redoDueAt are local business date-times. */
export interface TaskReview {
  state: 'OPEN' | 'SUBMITTED' | 'RETURNED' | 'ACCEPTED';
  handedInAt?: string | null;
  decision?: 'ACCEPT' | 'ACCEPT_ANYWAY' | 'RETURN' | null;
  decisionNote?: string | null;
  redoDueAt?: string | null;
  blockedReason?: BlockedReason | null;
  blockedNote?: string | null;
  blockedAt?: string | null;
}

export type BlockedReason = 'MISSING_SUPPLY' | 'NO_CATTLE' | 'EQUIPMENT' | 'OTHER';

export interface TaskSpec {
  workTaskId: string;
  taskType: string;
  reviewLevel: ReviewLevel;
  evidence: Evidence[];
  submitted: { index: number; value: EvidenceValue }[];
  submittedBy?: string | null;
  submittedAt?: string | null;
  requiredDone: number;
  requiredTotal: number;
  /** Missing only on data cached before reviews existed. */
  review?: TaskReview;
  /** A feeding handed out from a lot's plan: its ration in bags (by half a bag). */
  rationBags?: number | null;
  /** The plan day (lot or case) it was handed out for; null for work given on its own. */
  planDate?: string | null;
}

export const getTaskTypes = (farmId: string) => api<TaskCatalog>('/task-types', { farmId });

/** Specs of up to 50 of my tasks (the server only returns those assigned to me). */
export const listTaskSpecs = (farmId: string, taskIds: string[]) =>
  api<TaskSpec[]>('/work-task-specs', {
    farmId,
    query: { taskIds: taskIds.slice(0, 50).join(',') },
  });

/** Turn in typed evidence while the work is open; each item replaces the one at its index. */
export const submitEvidence = (
  farmId: string,
  taskId: string,
  items: { index: number; value: EvidenceValue }[],
  key: string,
) =>
  api<TaskSpec>(`/work-tasks/${taskId}/evidence`, {
    method: 'POST',
    farmId,
    body: { items },
    headers: { 'Idempotency-Key': key },
  });

/**
 * Hand the started task in: evidence locks and the owner reviews it (an automatic review accepts it at once).
 * Pressing again changes nothing, so a retry after a lost answer is safe. A feeding poured off its ration needs a
 * note saying why.
 */
export const handInTask = (farmId: string, taskId: string, key: string, note?: string | null) =>
  api<TaskSpec>(`/work-tasks/${taskId}/hand-in`, {
    method: 'POST',
    farmId,
    body: { note: note || null },
    headers: { 'Idempotency-Key': key },
  });

/** The work cannot be done: why, and a line for the owner. Handing the task in later clears the report. */
export const reportBlocked = (
  farmId: string,
  taskId: string,
  body: { reason: BlockedReason; note?: string | null },
  key: string,
) =>
  api<TaskSpec>(`/work-tasks/${taskId}/blocked`, {
    method: 'POST',
    farmId,
    body,
    headers: { 'Idempotency-Key': key },
  });

/**
 * Bind scanned photos (WORK_TASK_EVIDENCE uploads for this task) to one photo step; the step then lists every photo
 * bound to it. Only the assignee, while the work is open.
 */
export const bindStepPhotos = (
  farmId: string,
  taskId: string,
  index: number,
  attachmentIds: string[],
  key: string,
) =>
  api<TaskSpec>(`/work-tasks/${taskId}/evidence-files`, {
    method: 'POST',
    farmId,
    body: { index, attachmentIds },
    headers: { 'Idempotency-Key': key },
  });

/** A cow of a task done animal by animal, with what was recorded and its last numbers. */
export interface TaskTarget {
  cattleId: string;
  code: string;
  position: number;
  results: { index: number; value: EvidenceValue }[];
  skipped: 'NOT_FOUND' | 'SICK' | 'OTHER' | null;
  doneAt: string | null;
  lastWeightKg: number | null;
  lastTemperature: number | null;
}

/** The task's cows in order (owner or assignee); work from a lot's plan or a case lists them on first read. */
export const listTargets = (farmId: string, taskId: string) =>
  api<TaskTarget[]>(`/work-tasks/${taskId}/targets`, { farmId });

/** One cow, once, while the work is under way: its values by evidence index, or why it was skipped. */
export const recordTarget = (
  farmId: string,
  taskId: string,
  cattleId: string,
  body: { items?: { index: number; value: number }[]; skipped?: 'NOT_FOUND' | 'SICK' | 'OTHER' },
  key: string,
) =>
  api<TaskSpec>(`/work-tasks/${taskId}/targets/${cattleId}`, {
    method: 'POST',
    farmId,
    body,
    headers: { 'Idempotency-Key': key },
  });

export interface SelfReport {
  taskType: string;
  title?: string;
  note?: string | null;
  /** Farm-local date-time the work ended, within the last 24 hours. */
  doneAt: string;
  durationMinutes: number;
  items?: { index: number; value: EvidenceValue }[];
  cattleIds?: string[];
}

/** Work done on one's own ("Làm rồi gửi duyệt"): becomes the worker's own started task, then photos and hand-in as usual. */
export const selfReport = (farmId: string, body: SelfReport, key: string) =>
  api<TaskSpec>('/work-tasks/self-reports', {
    method: 'POST',
    farmId,
    body,
    headers: { 'Idempotency-Key': key },
  });
