import { useCallback, useEffect, useRef, useSyncExternalStore } from 'react';
import { Platform } from 'react-native';
import { Directory, File, Paths } from 'expo-file-system';
import type { EvidenceValue } from '@/api/acceptance.api';
import { useProfile } from '@/features/auth';
import {
  draftUsable,
  emptyDraft,
  shouldPruneDraft,
  type DraftSpec,
  type StepDraft,
} from '../utils/stepDraft';

// Keeps one task's step draft per signed-in worker: in memory for instant UI updates, debounced 300 ms to
// Paths.document/drafts/<userId>/<taskId>.json on native (sessionStorage on web preview, for the tab's session only),
// and flushed immediately on step transitions or blur/unmount.

const DEBOUNCE_MS = 300;
const WEB = Platform.OS === 'web';
const WEB_PREFIX = 'smartcattle:step-draft:';

const memory = new Map<string, StepDraft | null>();
const listeners = new Map<string, Set<() => void>>();
const timers = new Map<string, ReturnType<typeof setTimeout>>();

const storeKey = (userId: string, taskId: string) => `${userId}/${taskId}`;
const webStorageKey = (userId: string, taskId: string) => `${WEB_PREFIX}${userId}:${taskId}`;
const draftFolder = (userId: string) => new Directory(Paths.document, 'drafts', userId);
const draftFile = (userId: string, taskId: string) =>
  new File(draftFolder(userId), `${taskId}.json`);

function readPersisted(userId: string, taskId: string): StepDraft | null {
  if (WEB) {
    try {
      const raw =
        typeof sessionStorage !== 'undefined'
          ? sessionStorage.getItem(webStorageKey(userId, taskId))
          : null;
      return raw ? (JSON.parse(raw) as StepDraft) : null;
    } catch {
      return null;
    }
  }
  try {
    const file = draftFile(userId, taskId);
    if (!file.exists) return null;
    return JSON.parse(file.textSync()) as StepDraft;
  } catch {
    return null;
  }
}

function writePersisted(userId: string, taskId: string, draft: StepDraft | null) {
  const key = storeKey(userId, taskId);
  const timer = timers.get(key);
  if (timer !== undefined) {
    clearTimeout(timer);
    timers.delete(key);
  }
  if (WEB) {
    try {
      if (typeof sessionStorage === 'undefined') return;
      if (draft === null) sessionStorage.removeItem(webStorageKey(userId, taskId));
      else sessionStorage.setItem(webStorageKey(userId, taskId), JSON.stringify(draft));
    } catch {
      // Session only.
    }
    return;
  }
  try {
    const file = draftFile(userId, taskId);
    if (draft === null) {
      if (file.exists) file.delete();
      return;
    }
    draftFolder(userId).create({ intermediates: true, idempotent: true });
    file.writeSync(JSON.stringify(draft));
  } catch {
    // Session only if disk write is unavailable.
  }
}

function scheduleWrite(userId: string, taskId: string) {
  const key = storeKey(userId, taskId);
  const prev = timers.get(key);
  if (prev !== undefined) clearTimeout(prev);
  timers.set(
    key,
    setTimeout(() => {
      timers.delete(key);
      writePersisted(userId, taskId, memory.get(key) ?? null);
    }, DEBOUNCE_MS),
  );
}

function notify(key: string) {
  listeners.get(key)?.forEach((fn) => fn());
}

function dropDraft(userId: string, taskId: string) {
  const key = storeKey(userId, taskId);
  memory.set(key, null);
  writePersisted(userId, taskId, null);
  notify(key);
}

function readSnapshot(userId: string, taskId: string): StepDraft | null {
  if (!userId || !taskId) return null;
  const key = storeKey(userId, taskId);
  if (!memory.has(key)) memory.set(key, readPersisted(userId, taskId));
  return memory.get(key) ?? null;
}

/**
 * Removes drafts belonging to `userId` that are expired (>7 days) or whose task is no longer open for this worker
 * (cancelled, completed, handed in, or reassigned/handed over). Called once today's task list and carry-over load.
 */
export function pruneStepDrafts(
  userId: string,
  openTaskIds: ReadonlySet<string>,
  nowMs = Date.now(),
) {
  if (!userId) return;
  const seen = new Set<string>();
  const prefix = `${userId}/`;

  for (const [key, draft] of memory.entries()) {
    if (!key.startsWith(prefix)) continue;
    const taskId = key.slice(prefix.length);
    seen.add(taskId);
    if (draft && shouldPruneDraft(taskId, draft, openTaskIds, nowMs)) dropDraft(userId, taskId);
  }

  if (WEB) {
    try {
      if (typeof sessionStorage === 'undefined') return;
      const webPrefix = `${WEB_PREFIX}${userId}:`;
      const keysToCheck: string[] = [];
      for (let i = 0; i < sessionStorage.length; i += 1) {
        const k = sessionStorage.key(i);
        if (k && k.startsWith(webPrefix)) keysToCheck.push(k);
      }
      for (const k of keysToCheck) {
        const taskId = k.slice(webPrefix.length);
        if (seen.has(taskId)) continue;
        const draft = readPersisted(userId, taskId);
        if (shouldPruneDraft(taskId, draft, openTaskIds, nowMs)) dropDraft(userId, taskId);
      }
    } catch {
      // Ignore storage errors on web preview.
    }
    return;
  }

  try {
    const dir = draftFolder(userId);
    if (!dir.exists) return;
    for (const entry of dir.list()) {
      if (!(entry instanceof File) || !entry.name.endsWith('.json')) continue;
      const taskId = entry.name.slice(0, -'.json'.length);
      if (seen.has(taskId)) continue;
      const draft = readPersisted(userId, taskId);
      if (shouldPruneDraft(taskId, draft, openTaskIds, nowMs)) dropDraft(userId, taskId);
    }
  } catch {
    // Ignore filesystem errors during background cleanup.
  }
}

export function useStepDraft(
  taskId: string,
  spec: DraftSpec | undefined,
  taskStatus: string | undefined,
  readOnly: boolean,
) {
  const { userId } = useProfile();
  const key = userId && taskId ? storeKey(userId, taskId) : '';

  const subscribe = useCallback(
    (listener: () => void) => {
      if (!key || readOnly) return () => undefined;
      const set = listeners.get(key) ?? new Set();
      set.add(listener);
      listeners.set(key, set);
      return () => {
        set.delete(listener);
      };
    },
    [key, readOnly],
  );

  const stored = useSyncExternalStore(subscribe, () =>
    !key || readOnly ? null : readSnapshot(userId, taskId),
  );

  const usable =
    !readOnly && spec && stored && draftUsable(stored, spec, taskStatus) ? stored : null;

  // Discard stale/invalid drafts on open (but never touch storage in read-only mode).
  useEffect(() => {
    if (readOnly || !userId || !taskId || !spec || !taskStatus || !stored) return;
    if (!draftUsable(stored, spec, taskStatus)) dropDraft(userId, taskId);
  }, [readOnly, spec, stored, taskId, taskStatus, userId]);

  const ctxRef = useRef({ userId, taskId, key, spec, taskStatus, readOnly });
  useEffect(() => {
    ctxRef.current = { userId, taskId, key, spec, taskStatus, readOnly };
  }, [userId, taskId, key, spec, taskStatus, readOnly]);

  const setValue = useCallback((index: number, value: EvidenceValue, atNow?: number) => {
    const {
      userId: uid,
      taskId: tid,
      key: k,
      spec: sp,
      taskStatus: st,
      readOnly: ro,
    } = ctxRef.current;
    if (ro || !uid || !tid || !k || !sp) return;
    // "Đã làm" (ok) is one-way and can never be undone on the server; never write false into the draft.
    if (sp.evidence[index]?.kind === 'ok' && value !== true) return;
    const cur = readSnapshot(uid, tid);
    const base = cur && draftUsable(cur, sp, st) ? cur : emptyDraft(tid, sp, atNow ?? 0);
    const next: StepDraft = {
      ...base,
      at: atNow !== undefined ? Math.max(0, Math.trunc(atNow)) : base.at,
      values: { ...base.values, [index]: value },
      savedAt: new Date().toISOString(),
    };
    memory.set(k, next);
    scheduleWrite(uid, tid);
    notify(k);
  }, []);

  const setWhy = useCallback((text: string, atNow?: number) => {
    const {
      userId: uid,
      taskId: tid,
      key: k,
      spec: sp,
      taskStatus: st,
      readOnly: ro,
    } = ctxRef.current;
    if (ro || !uid || !tid || !k || !sp) return;
    const cur = readSnapshot(uid, tid);
    const base = cur && draftUsable(cur, sp, st) ? cur : emptyDraft(tid, sp, atNow ?? 0);
    const next: StepDraft = {
      ...base,
      at: atNow !== undefined ? Math.max(0, Math.trunc(atNow)) : base.at,
      why: text,
      savedAt: new Date().toISOString(),
    };
    memory.set(k, next);
    scheduleWrite(uid, tid);
    notify(k);
  }, []);

  const setAt = useCallback((at: number) => {
    const {
      userId: uid,
      taskId: tid,
      key: k,
      spec: sp,
      taskStatus: st,
      readOnly: ro,
    } = ctxRef.current;
    if (ro || !uid || !tid || !k || !sp) return;
    const cur = readSnapshot(uid, tid);
    const base = cur && draftUsable(cur, sp, st) ? cur : emptyDraft(tid, sp, at);
    const next: StepDraft = {
      ...base,
      at: Math.max(0, Math.trunc(at)),
      savedAt: new Date().toISOString(),
    };
    memory.set(k, next);
    writePersisted(uid, tid, next);
    notify(k);
  }, []);

  const flush = useCallback((): StepDraft | null => {
    const {
      userId: uid,
      taskId: tid,
      key: k,
      spec: sp,
      taskStatus: st,
      readOnly: ro,
    } = ctxRef.current;
    if (ro || !uid || !tid || !k) return null;
    const cur = memory.has(k) ? (memory.get(k) ?? null) : readSnapshot(uid, tid);
    if (timers.has(k)) writePersisted(uid, tid, cur);
    return cur && sp && draftUsable(cur, sp, st) ? cur : null;
  }, []);

  const clear = useCallback(() => {
    const { userId: uid, taskId: tid } = ctxRef.current;
    if (!uid || !tid) return;
    dropDraft(uid, tid);
  }, []);

  return { draft: usable, setValue, setWhy, setAt, flush, clear };
}
