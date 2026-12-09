import { API_URL } from '@/config';
import { api } from './client';

// Contract: docs/api/openapi-task-acceptance-v1.yaml. One task taxonomy for the portal and this app, and the
// evidence each work task needs to be accepted.
/** trough: the feeding trough, LEFT (Còn) or EMPTY (Hết). */
export type EvidenceKind = 'cam' | 'vid' | 'doc' | 'num' | 'kg' | 'temp' | 'tag' | 'ok' | 'trough';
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
export const listTaskSpecs = async (farmId: string, taskIds: string[]): Promise<TaskSpec[]> => {
  const specs = await api<(TaskSpec | null)[]>('/work-task-specs', {
    farmId,
    query: { taskIds: taskIds.slice(0, 50).join(',') },
  });
  return specs.filter((spec): spec is TaskSpec => !!spec?.workTaskId);
};

/** Where a task belongs: the run it is one cow's part of (its readings ticket), its lot, its type. */
export interface WorkLink {
  workTaskId: string;
  partOfTaskId: string | null;
  lotId: string | null;
  taskType: string | null;
}

/** The tasks' links, 50 ids a call (the server's limit), side by side. */
export const listWorkLinks = async (farmId: string, taskIds: string[]) => {
  const chunks: string[][] = [];
  for (let i = 0; i < taskIds.length; i += 50) chunks.push(taskIds.slice(i, i + 50));
  const pages = await Promise.all(
    chunks.map((ids) =>
      api<WorkLink[]>('/work-task-links', { farmId, query: { taskIds: ids.join(',') } }),
    ),
  );
  return pages.flat();
};

/** A run's per-cow readings tickets live inside the run, so a list of work shows the run alone. */
export const withoutRunParts = async <T extends { id: string }>(farmId: string, tasks: T[]) => {
  if (tasks.length === 0) return tasks;
  const links = await listWorkLinks(
    farmId,
    tasks.map((t) => t.id),
  );
  const parts = new Set(links.filter((l) => l.partOfTaskId).map((l) => l.workTaskId));
  return parts.size ? tasks.filter((t) => !parts.has(t.id)) : tasks;
};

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
export const handInTask = (
  farmId: string,
  taskId: string,
  key: string,
  note?: string | null,
  /** When Nộp was pressed (ISO, the phone's clock); the server corrects it by X-Device-Time. */
  doneAt?: string,
) =>
  api<TaskSpec>(`/work-tasks/${taskId}/hand-in`, {
    method: 'POST',
    farmId,
    body: { note: note || null, ...(doneAt ? { doneAt } : {}) },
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
  /** When the photos were taken (ISO, the phone's clock). */
  takenAt?: string,
) =>
  api<TaskSpec>(`/work-tasks/${taskId}/evidence-files`, {
    method: 'POST',
    farmId,
    body: { index, attachmentIds, ...(takenAt ? { takenAt } : {}) },
    headers: { 'Idempotency-Key': key },
  });

/**
 * Takes a photo off its step while the work is open (the assignee): taken by mistake, or to take it again. A cow's
 * photo (Tắm, Cắt móng) puts the cow back to do.
 */
export const unbindStepPhoto = (farmId: string, taskId: string, attachmentId: string) =>
  api<TaskSpec>(`/work-tasks/${taskId}/evidence-files/${attachmentId}`, {
    method: 'DELETE',
    farmId,
  });

/**
 * The photos bound to one photo step of a task; downloadPath is read with the person's token. cows: on work done cow
 * by cow, each photo's id to its cow's ear tag.
 */
export interface StepPhotos {
  index: number;
  files: { id: string; fileName: string; mediaType: string | null; downloadPath: string }[];
  cows?: Record<string, string>;
}

/** A step photo's address, read with the person's token (useProtectedImage). */
export const stepPhotoUrl = (downloadPath: string) =>
  `${API_URL}${downloadPath.replace(/^\/api\/v\d+/, '')}`;

/** The photos of a task's photo steps (the assignee and the owners). */
export const stepPhotos = (farmId: string, taskId: string) =>
  api<StepPhotos[]>(`/work-tasks/${taskId}/evidence-files`, { farmId });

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
  /** Kiểm tra đàn: the cow looked over and fine. */
  ok: boolean;
  /** Work done cow by cow (Cập nhật thông số, Kiểm tra đàn): the cow's own readings sent for it. */
  readingsTaskId: string | null;
  /** Why the cow was skipped (required with skipped on that work). */
  note: string | null;
  /** Cân & giao bò: when the cow went on the truck (its readings showed nothing); a cow showing signs is held back. */
  boardedAt?: string | null;
}

/** A cow's last full check in its record (accepted readings, else its intake), with its skin set. */
export interface LastCheck {
  source: 'READINGS' | 'INTAKE';
  at: string;
  temperature: number | null;
  weightKg: number | null;
  /** The four sides in order (LEFT, FRONT, RIGHT, REAR), then the AI close-ups; each image read with the token. */
  shots: {
    kind: 'SIDE' | 'AI';
    angle: 'LEFT' | 'FRONT' | 'RIGHT' | 'REAR' | null;
    label: 'LSD' | 'HEALTHY' | null;
    confidence: number | null;
    imagePath: string;
  }[];
}

/** Null when the cow has no check in its record yet. */
export const getLastCheck = (farmId: string, cattleId: string) =>
  api<LastCheck | null>(`/cattle/${cattleId}/last-check`, { farmId });

/** The task's cows in order (owner or assignee); work from a lot's plan or a case lists them on first read. */
export const listTargets = (farmId: string, taskId: string) =>
  api<TaskTarget[]>(`/work-tasks/${taskId}/targets`, { farmId });

/** One cow, once, while the work is under way: its values by evidence index, or why it was skipped. */
/** Tắm / Cắt móng: the cow's photos, taken now and scanned, are its own; the cow is done. */
export const photographTarget = (
  farmId: string,
  taskId: string,
  cattleId: string,
  attachmentIds: string[],
  key: string,
) =>
  api<TaskSpec>(`/work-tasks/${taskId}/targets/${cattleId}/photos`, {
    method: 'POST',
    farmId,
    body: { attachmentIds },
    headers: { 'Idempotency-Key': key },
  });

export const recordTarget = (
  farmId: string,
  taskId: string,
  cattleId: string,
  body: {
    items?: { index: number; value: number }[];
    skipped?: 'NOT_FOUND' | 'SICK' | 'OTHER';
    /** Kiểm tra đàn: the cow is fine. */
    ok?: boolean;
    note?: string;
  },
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

/**
 * A cow walked to another barn by handed-in work that waits for the owner. The app shows it in the new barn at once;
 * the farm's record keeps it in the old one until the owner accepts, and a refusal shows it where it was again.
 */
export interface PendingMove {
  workTaskId: string;
  cattleId: string;
  cattleCode: string;
  fromBarnId: string | null;
  fromBarnName: string | null;
  toBarnId: string;
  toBarnName: string;
  handedInAt: string | null;
  handedInBy: string | null;
}

export const listPendingMoves = (farmId: string) =>
  api<PendingMove[]>('/work-tasks/pending-moves', { farmId });

/** One hand-in or decision on a task, newest first; `attempt` numbers the hand-ins (Nộp lần 1, 2…). */
export interface HistoryEntry {
  event:
    'HAND_IN' | 'AUTO_ACCEPT' | 'ACCEPT' | 'ACCEPT_ANYWAY' | 'RETURN' | 'SELF_REPORT' | 'BLOCKED';
  attempt: number;
  actorName?: string | null;
  note?: string | null;
  /** What was handed in that time (HAND_IN). */
  submitted?: { index: number; value: EvidenceValue }[] | null;
  at: string;
}

/** The task's history: the owner any task, a worker work given to or shared with them. */
export const getTaskHistory = (farmId: string, id: string) =>
  api<HistoryEntry[]>(`/work-tasks/${id}/history`, { farmId });
