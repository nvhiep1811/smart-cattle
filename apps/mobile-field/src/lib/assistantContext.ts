import { useSyncExternalStore } from 'react';
import type {
  AssistantScreenContext,
  TodayTaskHint,
} from '@/features/assistant/utils/fieldHandoff';

export interface ActiveCowContext {
  cattleId: string;
  cattleCode: string;
  barnId?: string | null;
  barnName?: string | null;
}

export interface ActiveBarnContext {
  barnId: string;
  barnName: string;
}

interface AssistantContextSnapshot {
  cow: ActiveCowContext | null;
  barn: ActiveBarnContext | null;
  todayTasks: readonly TodayTaskHint[];
}

let snapshot: AssistantContextSnapshot = {
  cow: null,
  barn: null,
  todayTasks: [],
};

const listeners = new Set<() => void>();

function notify() {
  for (const listener of listeners) listener();
}

export function setActiveCowContext(cow: ActiveCowContext | null): void {
  const prev = snapshot.cow;
  if (
    prev?.cattleId === cow?.cattleId &&
    prev?.cattleCode === cow?.cattleCode &&
    prev?.barnId === cow?.barnId &&
    prev?.barnName === cow?.barnName
  ) {
    return;
  }
  snapshot = { ...snapshot, cow };
  notify();
}

export function setActiveBarnContext(barn: ActiveBarnContext | null): void {
  const prev = snapshot.barn;
  if (prev?.barnId === barn?.barnId && prev?.barnName === barn?.barnName) {
    return;
  }
  snapshot = { ...snapshot, barn };
  notify();
}

export function setTodayTasksContext(tasks: readonly TodayTaskHint[]): void {
  if (
    snapshot.todayTasks.length === tasks.length &&
    snapshot.todayTasks.every(
      (t, i) =>
        t.id === tasks[i]?.id &&
        t.status === tasks[i]?.status &&
        t.title === tasks[i]?.title,
    )
  ) {
    return;
  }
  snapshot = { ...snapshot, todayTasks: tasks };
  notify();
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}

function getSnapshot(): AssistantContextSnapshot {
  return snapshot;
}

export function useAssistantScreenSnapshot(): AssistantContextSnapshot {
  return useSyncExternalStore(subscribe, getSnapshot, getSnapshot);
}

/** Resolves the active route's screen context so non-matching tabs do not leak stale cow/barn ids. */
export function resolveRouteScreenContext(
  pathname: string | null | undefined,
  snap: AssistantContextSnapshot,
): AssistantScreenContext | null {
  if (!pathname) return null;
  const clean = pathname.split('?')[0] ?? '';
  if (clean.startsWith('/cow/') && snap.cow) {
    return {
      cattleId: snap.cow.cattleId,
      cattleCode: snap.cow.cattleCode,
      barnId: snap.cow.barnId,
      barnName: snap.cow.barnName,
    };
  }
  if (clean === '/herd' && snap.barn) {
    return {
      barnId: snap.barn.barnId,
      barnName: snap.barn.barnName,
    };
  }
  return null;
}
