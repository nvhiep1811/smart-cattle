import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { readSnapshotPage, registerDevice, startSnapshot, type EntityType } from './api';
import { localStore } from './localStore';

export type Counts = Partial<Record<EntityType, number>> & { todayTasks?: number };

export type FirstSync =
  | { phase: 'running'; loaded: number; total: number | null; counts: Counts }
  | { phase: 'done'; counts: Counts }
  | { phase: 'failed'; message: string };

type Progress = { loaded: number; total: number | null; counts: Counts };

/** Local calendar day as the server writes farm-local dates: "2026-10-05". */
function today(): string {
  const d = new Date();
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

/** A work task due or scheduled today that is still on the list. */
function isTodayTask(data: Record<string, unknown>, day: string): boolean {
  if (data.status === 'CANCELLED') return false;
  const when = [data.scheduledAt, data.dueAt].find((v): v is string => typeof v === 'string');
  return when?.slice(0, 10) === day;
}

/** Register the device, take a snapshot, stage items, and commit atomically upon completion. */
async function downloadFarm(farmId: string, onPage: (p: Progress) => void): Promise<Counts> {
  await localStore.init(farmId);
  const staging = localStore.createStagingSession();
  const device = await registerDevice(farmId);
  let cursor: string | null = (await startSnapshot(farmId, device.id)).snapshotCursor;
  const counts: Counts = {};
  const day = today();
  let loaded = 0;
  while (cursor) {
    const page = await readSnapshotPage(farmId, device.id, cursor);
    staging.putBatch(page.items);
    for (const item of page.items) {
      counts[item.entityType] = (counts[item.entityType] ?? 0) + 1;
      if (item.entityType === 'WORK_TASK' && isTodayTask(item.data, day))
        counts.todayTasks = (counts.todayTasks ?? 0) + 1;
    }
    loaded += page.items.length;
    onPage({ loaded, total: page.totalItems, counts: { ...counts } });
    cursor = page.hasMore ? page.nextPageCursor : null;
  }
  // Transactional swap to active cache upon complete pagination
  await staging.commit();
  return counts;
}

/**
 * First download of the farm onto the phone; the counts drive the "Sẵn sàng" checklist.
 *
 * Items are only counted for now. The local SQLite cache lands next; it will store each page in
 * staging, swap atomically after the last one and only then ACK `changesCursor`, as the sync
 * contract requires — so nothing is acknowledged here.
 */
export function useFirstSync(farmId: string): { sync: FirstSync; retry: () => void } {
  const [progress, setProgress] = useState<Progress>({ loaded: 0, total: null, counts: {} });
  const query = useQuery({
    queryKey: ['first-sync', farmId],
    queryFn: () => {
      setProgress({ loaded: 0, total: null, counts: {} });
      return downloadFarm(farmId, setProgress);
    },
    retry: false,
    staleTime: Infinity,
    gcTime: 0,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  });

  // A retry keeps the error status until it settles, so an in-flight fetch wins.
  const sync: FirstSync = query.isFetching
    ? { phase: 'running', ...progress }
    : query.isError
      ? {
          phase: 'failed',
          message:
            query.error instanceof Error ? query.error.message : 'Không tải được dữ liệu trại.',
        }
      : query.isSuccess
        ? { phase: 'done', counts: query.data }
        : { phase: 'running', ...progress };

  return { sync, retry: () => void query.refetch() };
}
