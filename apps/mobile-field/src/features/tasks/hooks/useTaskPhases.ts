import { useQuery } from '@tanstack/react-query';
import { clockOffset } from '@smartcattle/task-core';
import { useMemo } from 'react';
import { getTaskPhases } from '@/api/tasks.api';
import { useProfile } from '@/features/auth';

/**
 * The server's phase and lateness of these tasks, kept with the work tasks (it refreshes when they do) and asked again
 * every 30 seconds. `offset` sets the phone's clock right by the server's, so offline cards move on at the server's time.
 */
export function useTaskPhases(ids: string[]) {
  const { farmId } = useProfile();
  const key = useMemo(() => [...new Set(ids)].sort().slice(0, 200), [ids]);
  const query = useQuery({
    queryKey: ['work-tasks', farmId, 'phases', key.join(',')] as const,
    queryFn: () => getTaskPhases(farmId, key),
    enabled: !!farmId && key.length > 0,
    staleTime: 10_000,
    refetchInterval: 30_000,
  });
  return useMemo(
    () => ({
      byId: new Map((query.data?.items ?? []).map((i) => [i.taskId, i] as const)),
      offset: query.data ? clockOffset(query.data.serverTime, query.dataUpdatedAt) : 0,
      refetch: query.refetch,
    }),
    [query.data, query.dataUpdatedAt, query.refetch],
  );
}
