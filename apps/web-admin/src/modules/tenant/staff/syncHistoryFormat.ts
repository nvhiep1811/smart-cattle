export type SyncEventKind =
  | 'INITIAL_SYNC'
  | 'APP_OPEN'
  | 'ONLINE_RECOVERY'
  | 'OUTBOX_FLUSH'
  | 'MANUAL_REFRESH';

export type SyncEventLabelKey =
  | 'initial_sync'
  | 'app_open'
  | 'online_recovery'
  | 'outbox_flush_count'
  | 'outbox_flush_generic'
  | 'manual_refresh';

export interface SyncEventPresentation {
  labelKey: SyncEventLabelKey;
  count: number;
}

export type SyncDayBucket = 'today' | 'yesterday' | 'date';

export interface SyncEventDayGroup<T> {
  key: string;
  bucket: SyncDayBucket;
  dayLabel: string;
  items: T[];
}

/**
 * Pure mapping from backend sync event kind to semantic UI presentation key.
 * Localized copy is rendered via Lingui in React components so zero unlocalized strings live here.
 */
export function syncEventPresentation(kind: SyncEventKind, itemsSent = 0): SyncEventPresentation {
  switch (kind) {
    case 'INITIAL_SYNC':
      return { labelKey: 'initial_sync', count: 0 };
    case 'APP_OPEN':
      return { labelKey: 'app_open', count: 0 };
    case 'ONLINE_RECOVERY':
      return { labelKey: 'online_recovery', count: 0 };
    case 'OUTBOX_FLUSH':
      return itemsSent > 0
        ? { labelKey: 'outbox_flush_count', count: itemsSent }
        : { labelKey: 'outbox_flush_generic', count: 0 };
    case 'MANUAL_REFRESH':
      return { labelKey: 'manual_refresh', count: 0 };
  }
}

function dayStampUtc(date: Date): string {
  const y = date.getUTCFullYear();
  const m = String(date.getUTCMonth() + 1).padStart(2, '0');
  const d = String(date.getUTCDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

function dayStampLocal(date: Date): string {
  const y = date.getFullYear();
  const m = String(date.getMonth() + 1).padStart(2, '0');
  const d = String(date.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

/**
 * Groups newest-first sync events by calendar day into `today`, `yesterday`, or `dd/MM`.
 * Uses UTC day stamps when a reference `now` is explicitly passed for deterministic tests,
 * and local calendar days in browser runtime when `now` is omitted.
 */
export function groupSyncEventsByDay<T extends { occurredAt: string }>(
  events: readonly T[],
  now?: Date,
): SyncEventDayGroup<T>[] {
  const useUtc = now !== undefined;
  const ref = now ?? new Date();
  const stampOf = (d: Date) => (useUtc ? dayStampUtc(d) : dayStampLocal(d));

  const todayKey = stampOf(ref);
  const yesterdayDate = new Date(ref.getTime() - 86_400_000);
  const yesterdayKey = stampOf(yesterdayDate);

  const groups: SyncEventDayGroup<T>[] = [];
  const byKey = new Map<string, SyncEventDayGroup<T>>();

  for (const event of events) {
    const parsed = new Date(event.occurredAt);
    if (Number.isNaN(parsed.getTime())) continue;
    const key = stampOf(parsed);
    let group = byKey.get(key);
    if (!group) {
      const bucket: SyncDayBucket =
        key === todayKey ? 'today' : key === yesterdayKey ? 'yesterday' : 'date';
      const dayLabel = `${key.slice(8, 10)}/${key.slice(5, 7)}`;
      group = { key, bucket, dayLabel, items: [] };
      byKey.set(key, group);
      groups.push(group);
    }
    group.items.push(event);
  }
  return groups;
}

/** Formats an ISO timestamp as 24-hour local HH:mm (e.g. "14:05"). */
export function formatSyncClockTime(iso: string): string {
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  const hh = String(d.getHours()).padStart(2, '0');
  const mm = String(d.getMinutes()).padStart(2, '0');
  return `${hh}:${mm}`;
}
