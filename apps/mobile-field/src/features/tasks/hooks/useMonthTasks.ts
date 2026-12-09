import { useQuery } from '@tanstack/react-query';
import { useCallback, useMemo } from 'react';
import { useProfile } from '@/features/auth';
import { listTaskSpecs, withoutRunParts } from '@/api/acceptance.api';
import { listWorkTasks, type WorkTask } from '@/api/tasks.api';
import { indexTaskSpecs } from '../utils/taskSpecs';

const pad = (n: number) => String(n).padStart(2, '0');
const SPEC_BATCH = 50;

/**
 * The worker's work of one month (0-based), every page of it (a month can hold more than the 50 rows a page caps at),
 * with each task's review (handed in, sent back) and plan day from its spec.
 */
export function useMonthTasks(year: number, month: number) {
  const { farmId, membershipId } = useProfile();
  const from = `${year}-${pad(month + 1)}-01T00:00:00`;
  const next = new Date(year, month + 1, 1);
  const to = `${next.getFullYear()}-${pad(next.getMonth() + 1)}-01T00:00:00`;

  const tasks = useQuery({
    queryKey: ['work-tasks', farmId, 'month', membershipId, from],
    queryFn: async () => {
      const all: WorkTask[] = [];
      for (let page = 0; ; page++) {
        const res = await listWorkTasks(farmId, {
          assignedMembershipId: membershipId,
          from,
          to,
          page,
          size: 50,
        });
        all.push(...res.items);
        if (page + 1 >= res.page.totalPages) break;
      }
      return (await withoutRunParts(farmId, all)).sort((a, b) =>
        a.scheduledAt.localeCompare(b.scheduledAt),
      );
    },
    enabled: !!membershipId,
    staleTime: 0,
  });

  const ids = useMemo(() => (tasks.data ?? []).map((t) => t.id), [tasks.data]);
  const specs = useQuery({
    queryKey: ['work-tasks', farmId, 'month-specs', ids.join(',')],
    queryFn: async () => {
      const batches = [];
      for (let i = 0; i < ids.length; i += SPEC_BATCH)
        batches.push(listTaskSpecs(farmId, ids.slice(i, i + SPEC_BATCH)));
      return (await Promise.all(batches)).flat();
    },
    enabled: ids.length > 0,
    staleTime: 0,
  });

  const refetch = useCallback(async () => {
    await Promise.all([tasks.refetch(), ids.length > 0 ? specs.refetch() : Promise.resolve()]);
  }, [tasks, specs, ids.length]);

  const missing = !tasks.data ? tasks : ids.length > 0 && !specs.data ? specs : null;
  const status: 'ready' | 'loading' | 'offline' | 'error' = !missing
    ? 'ready'
    : missing.fetchStatus === 'paused'
      ? 'offline'
      : missing.isFetching
        ? 'loading'
        : 'error';

  return useMemo(() => {
    const review = new Map<string, 'SUBMITTED' | 'RETURNED'>();
    const plan = new Map<string, string | null>();
    const handedInAt = new Map<string, string | null>();
    // Work the owner accepted (Đạt), apart from work done with no review.
    const accepted = new Set<string>();
    for (const sp of indexTaskSpecs(specs.data ?? []).values()) {
      const state = sp.review?.state;
      if (state === 'SUBMITTED' || state === 'RETURNED') review.set(sp.workTaskId, state);
      if (state === 'ACCEPTED') accepted.add(sp.workTaskId);
      plan.set(sp.workTaskId, sp.planDate ?? null);
      handedInAt.set(sp.workTaskId, sp.review?.handedInAt ?? null);
    }
    return {
      tasks: tasks.data ?? [],
      review,
      accepted,
      plan,
      handedInAt,
      status,
      isRefetching: tasks.isRefetching || specs.isRefetching,
      refetch,
    };
  }, [tasks.data, tasks.isRefetching, specs.data, specs.isRefetching, refetch, status]);
}
