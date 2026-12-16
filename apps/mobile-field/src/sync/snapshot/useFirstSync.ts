import { useLingui } from '@lingui/react/macro';
import { useQuery } from '@tanstack/react-query';
import { useState } from 'react';
import { type SyncCounts, type SyncProgress } from './syncEngine';
import { syncEngine } from './syncRuntime';

export type Counts = SyncCounts;

export type FirstSync =
  | { phase: 'running'; loaded: number; total: number | null; counts: Counts }
  | { phase: 'done'; counts: Counts }
  | { phase: 'failed'; message: string };

/**
 * First download of the farm onto the phone; stages all snapshot pages, commits atomically to
 * persistent SQLite storage, and acknowledges the final changesCursor as INITIAL_SYNC.
 */
export function useFirstSync(
  farmId: string,
  userId?: string,
): { sync: FirstSync; retry: () => void } {
  const { t: tr } = useLingui();
  const [progress, setProgress] = useState<SyncProgress>({ loaded: 0, total: null, counts: {} });
  const owner = userId ? `${userId}:${farmId}` : farmId;

  const query = useQuery({
    queryKey: ['first-sync', owner],
    queryFn: async () => {
      setProgress({ loaded: 0, total: null, counts: {} });
      const res = await syncEngine.runBootstrapSync({
        owner,
        farmId,
        trigger: 'INITIAL_SYNC',
        onPage: setProgress,
      });
      if (res.status === 'error') {
        throw res.error instanceof Error ? res.error : new Error(tr`Không tải được dữ liệu trại.`);
      }
      if (res.status === 'revoked') {
        throw new Error(tr`Thiết bị này đã bị chủ trại thu hồi quyền truy cập.`);
      }
      return res.counts ?? {};
    },
    retry: false,
    staleTime: Infinity,
    gcTime: 0,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
  });

  const sync: FirstSync = query.isFetching
    ? { phase: 'running', ...progress }
    : query.isError
      ? {
          phase: 'failed',
          message:
            query.error instanceof Error ? query.error.message : tr`Không tải được dữ liệu trại.`,
        }
      : query.isSuccess
        ? { phase: 'done', counts: query.data }
        : { phase: 'running', ...progress };

  return { sync, retry: () => void query.refetch() };
}
