import { useSyncExternalStore } from 'react';

export interface MascotReminder {
  message: string;
  suppress: boolean;
}

const DEFAULT_REMINDER: MascotReminder = { message: '', suppress: true };

let currentReminder: MascotReminder = DEFAULT_REMINDER;
const reminderListeners = new Set<() => void>();
const collapseListeners = new Set<() => void>();

/** Publishes HomeScreen's current day reminder to the persistent TabsLayout mascot without prop drilling. */
export function setMascotReminder(next: MascotReminder): void {
  if (
    currentReminder.message === next.message &&
    currentReminder.suppress === next.suppress
  ) {
    return;
  }
  currentReminder = next;
  for (const listener of reminderListeners) listener();
}

/** Collapses the floating speech bubble immediately (e.g. when a screen's ScrollView starts scrolling). */
export function collapseMascotBubble(): void {
  for (const listener of collapseListeners) listener();
}

export function subscribeMascotCollapse(listener: () => void): () => void {
  collapseListeners.add(listener);
  return () => {
    collapseListeners.delete(listener);
  };
}

function subscribeReminder(listener: () => void): () => void {
  reminderListeners.add(listener);
  return () => {
    reminderListeners.delete(listener);
  };
}

function getReminderSnapshot(): MascotReminder {
  return currentReminder;
}

export function useMascotReminder(): MascotReminder {
  return useSyncExternalStore(subscribeReminder, getReminderSnapshot, getReminderSnapshot);
}
