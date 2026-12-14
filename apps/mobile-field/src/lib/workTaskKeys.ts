/**
 * Pure React Query keys and farm-local date boundary helpers shared by login prefetch and HomeScreen.
 * Kept free of Expo/RN imports so Node's built-in test runner verifies key parity directly.
 */
export const workTaskKeys = {
  all: (farmId: string) => ['work-tasks', farmId] as const,
  /** Names and labels come translated by the server: one catalogue per language, never one standing in for another. */
  types: (farmId: string, locale: string) => ['task-types', farmId, locale] as const,
  daySpecs: (farmId: string, dayKey: string) =>
    ['work-tasks', farmId, 'day-specs', dayKey] as const,
  carrySpecs: (farmId: string, memberId?: string, dayKey?: string) =>
    ['work-tasks', farmId, 'carry-specs', memberId, dayKey] as const,
  spec: (farmId: string, id: string) => ['work-tasks', farmId, 'spec', id] as const,
  today: (farmId: string, memberId?: string, dayKey?: string) =>
    ['work-tasks', farmId, 'today', memberId, dayKey ?? 'current'] as const,
  carry: (farmId: string, memberId?: string, dayKey?: string) =>
    ['work-tasks', farmId, 'carry', memberId, dayKey] as const,
};

export function toLocalDayKey(date: Date): string {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

/** Format date as local ISO string without timezone (e.g. 2026-10-27T00:00:00). */
export function toLocalDayString(date: Date, isEnd = false): string {
  const key = toLocalDayKey(date);
  return isEnd ? `${key}T23:59:59` : `${key}T00:00:00`;
}
