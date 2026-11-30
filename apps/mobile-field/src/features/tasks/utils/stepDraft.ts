import type { EvidenceKind, EvidenceValue, TaskReview } from '../../../api/acceptance.api';
import { parseEvidence } from './taxonomy.ts';

// Pure draft logic for step-based run screens (FeedRunScreen, StepRunScreen). A draft keeps what the worker entered
// so far and which step they are on, keyed by the hand-in timestamp it started from so a newer hand-in on another
// device discards stale local values.

export const DRAFT_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000;

export interface StepDraft {
  v: 1;
  taskId: string;
  /** Step index open on the screen (from 0). */
  at: number;
  /** Values by evidence index (spec.evidence[i]): 'LEFT' | 'EMPTY', number, text, true… */
  values: Record<number, EvidenceValue>;
  /** Reason when bags poured differ from ration (Cho ăn). */
  why?: string;
  /** review.handedInAt when the draft started; a change means a newer hand-in happened elsewhere. */
  baseHandedInAt: string | null;
  savedAt: string;
}

export interface DraftSpec {
  workTaskId?: string;
  evidence: readonly { kind: EvidenceKind; label?: string; optional?: boolean }[];
  submitted: readonly { index: number; value: EvidenceValue }[];
  review?: Pick<TaskReview, 'state' | 'handedInAt'> | null;
}

/** Starts an empty draft anchored to the task's current hand-in timestamp. */
export function emptyDraft(
  taskId: string,
  spec: Pick<DraftSpec, 'review'>,
  at = 0,
  now = new Date().toISOString(),
): StepDraft {
  return {
    v: 1,
    taskId,
    at: Math.max(0, Math.trunc(at)),
    values: {},
    baseHandedInAt: spec.review?.handedInAt ?? null,
    savedAt: now,
  };
}

/** True when a draft is missing a valid timestamp or older than `maxAgeMs` (default 7 days). */
export function draftExpired(
  draft: Pick<StepDraft, 'savedAt'>,
  nowMs = Date.now(),
  maxAgeMs = DRAFT_MAX_AGE_MS,
): boolean {
  const saved = Date.parse(draft.savedAt);
  return !Number.isFinite(saved) || nowMs - saved > maxAgeMs;
}

/** True when the draft belongs to open work, is within its TTL, and no newer hand-in has occurred. */
export function draftUsable(
  draft: StepDraft | null | undefined,
  spec: Pick<DraftSpec, 'workTaskId' | 'review'>,
  taskStatus?: string | null,
  nowMs = Date.now(),
): draft is StepDraft {
  if (!draft || draft.v !== 1) return false;
  if (spec.workTaskId && draft.taskId !== spec.workTaskId) return false;
  if (typeof draft.at !== 'number' || !Number.isFinite(draft.at) || draft.at < 0) return false;
  if (!draft.values || typeof draft.values !== 'object' || Array.isArray(draft.values))
    return false;
  if (draftExpired(draft, nowMs)) return false;
  if (taskStatus !== 'PLANNED' && taskStatus !== 'IN_PROGRESS') return false;
  const state = spec.review?.state ?? 'OPEN';
  if (state !== 'OPEN' && state !== 'RETURNED') return false;
  return (draft.baseHandedInAt ?? null) === (spec.review?.handedInAt ?? null);
}

/** True when a stored draft should be pruned (corrupt, expired, or task is no longer open for this worker). */
export function shouldPruneDraft(
  taskId: string,
  draft: StepDraft | null | undefined,
  openTaskIds: ReadonlySet<string>,
  nowMs = Date.now(),
): boolean {
  if (!draft || draft.v !== 1) return true;
  if (draftExpired(draft, nowMs)) return true;
  return !openTaskIds.has(taskId);
}

/** Server submitted values with the draft's own values laid on top (never lets false overwrite a server true). */
export function mergeValues(
  draft: Pick<StepDraft, 'values'> | null | undefined,
  submitted: readonly { index: number; value: EvidenceValue }[],
): Record<number, EvidenceValue> {
  const merged: Record<number, EvidenceValue> = {};
  for (const item of submitted) merged[item.index] = item.value;
  if (draft?.values) {
    for (const [key, value] of Object.entries(draft.values)) {
      if (value === undefined) continue;
      const idx = Number(key);
      if (value === false && merged[idx] === true) continue;
      merged[idx] = value;
    }
  }
  return merged;
}

/** Delegates typed validation to `parseEvidence`, adding array-tag support for values already split into arrays. */
export function validDraftValue(
  kind: EvidenceKind,
  raw: EvidenceValue | undefined,
): EvidenceValue | null {
  if (raw === undefined || raw === null) return null;
  if (Array.isArray(raw)) {
    if (kind !== 'tag') return null;
    const parts = raw.map((x) => String(x).trim()).filter(Boolean);
    return parts.length > 0 ? parts : null;
  }
  return parseEvidence(kind, typeof raw === 'number' ? String(raw) : raw);
}

const sameValue = (a: EvidenceValue, b: EvidenceValue | undefined): boolean => {
  if (b === undefined) return false;
  if (Array.isArray(a) && Array.isArray(b)) {
    return a.length === b.length && a.every((v, i) => Object.is(v, b[i]));
  }
  return Object.is(a, b);
};

/** Valid typed items in the draft that differ from what the server already holds. */
export function toSend(
  draft: Pick<StepDraft, 'values'> | null | undefined,
  spec: Pick<DraftSpec, 'evidence' | 'submitted'>,
): { index: number; value: EvidenceValue }[] {
  if (!draft?.values) return [];
  const sent = new Map(spec.submitted.map((s) => [s.index, s.value] as const));
  const items: { index: number; value: EvidenceValue }[] = [];
  const indices = Object.keys(draft.values)
    .map(Number)
    .filter((i) => Number.isInteger(i) && i >= 0 && i < spec.evidence.length)
    .sort((a, b) => a - b);

  for (const index of indices) {
    const value = validDraftValue(spec.evidence[index].kind, draft.values[index]);
    if (value === null) continue;
    if (!sameValue(value, sent.get(index))) items.push({ index, value });
  }
  return items;
}
