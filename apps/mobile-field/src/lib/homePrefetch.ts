import type { QueryClient } from '@tanstack/react-query';
import { getTaskTypes, listTaskSpecs, listWorkLinks, type TaskSpec } from '@/api/acceptance.api';
import { getWorkSchedule } from '@/api/farm.api';
import { getTaskPhases, listWorkTasks, type WorkTask } from '@/api/tasks.api';
import { withTimeout } from './timeout';
import { toLocalDayKey, toLocalDayString, workTaskKeys } from './workTaskKeys';

export { toLocalDayKey, toLocalDayString, workTaskKeys };

/** Specs for any number of task IDs in parallel batches of 50 (the server's per-call cap). */
export async function listAllTaskSpecs(farmId: string, taskIds: string[]): Promise<TaskSpec[]> {
  if (taskIds.length === 0) return [];
  const chunks: string[][] = [];
  for (let i = 0; i < taskIds.length; i += 50) chunks.push(taskIds.slice(i, i + 50));
  const pages = await Promise.all(chunks.map((ids) => listTaskSpecs(farmId, ids)));
  return pages.flat();
}

/**
 * Fetches one day's tasks together with run-part links, review specs, and server phases in two parallel hops,
 * seeding the dependent caches atomically before returning so Home renders once with accurate statuses.
 */
export async function fetchDayTasksBundle(
  queryClient: QueryClient,
  farmId: string,
  membershipId: string | undefined,
  dayKey: string,
  dayStart: string,
  dayEnd: string,
): Promise<WorkTask[]> {
  const page = await listWorkTasks(farmId, {
    assignedMembershipId: membershipId,
    from: dayStart,
    to: dayEnd,
    size: 50,
  });
  if (page.items.length === 0) {
    queryClient.setQueryData(workTaskKeys.daySpecs(farmId, dayKey), [], { updatedAt: Date.now() });
    return [];
  }
  const rawIds = page.items.map((t) => t.id);
  const [links, freshSpecs, freshPhases] = await Promise.all([
    listWorkLinks(farmId, rawIds).catch(() => []),
    listAllTaskSpecs(farmId, rawIds).catch(() => null),
    getTaskPhases(farmId, rawIds).catch(() => null),
  ]);
  const parts = new Set(links.filter((l) => l.partOfTaskId).map((l) => l.workTaskId));
  const kept = parts.size ? page.items.filter((t) => !parts.has(t.id)) : page.items;
  const keptSet = new Set(kept.map((t) => t.id));
  const stamp = Date.now();
  if (freshSpecs) {
    const keptSpecs = freshSpecs.filter((sp) => keptSet.has(sp.workTaskId));
    queryClient.setQueryData(workTaskKeys.daySpecs(farmId, dayKey), keptSpecs, {
      updatedAt: stamp,
    });
    for (const sp of keptSpecs) {
      queryClient.setQueryData(workTaskKeys.spec(farmId, sp.workTaskId), sp, { updatedAt: stamp });
    }
  }
  if (freshPhases) {
    const phaseKey = [...keptSet].sort().slice(0, 200).join(',');
    queryClient.setQueryData(
      ['work-tasks', farmId, 'phases', phaseKey],
      {
        serverTime: freshPhases.serverTime,
        items: freshPhases.items.filter((i) => keptSet.has(i.taskId)),
      },
      { updatedAt: stamp },
    );
  }
  return kept;
}

/**
 * Pre-warms today's work tasks, specs, phases, shift schedule, and task taxonomy immediately after login
 * so HomeScreen mounts with live data on Frame 0 (no empty-state flash, no manual pull-to-refresh).
 * Bounded by `timeoutMs` so a slow network never stalls sign-in navigation.
 */
export async function prefetchHomeData(
  queryClient: QueryClient,
  profile: { farmId: string; membershipId?: string },
  { timeoutMs = 2200, now = new Date() }: { timeoutMs?: number; now?: Date } = {},
): Promise<void> {
  const { farmId, membershipId } = profile;
  if (!farmId || !membershipId) return;
  const dayKey = toLocalDayKey(now);
  const dayStart = toLocalDayString(now, false);
  const dayEnd = toLocalDayString(now, true);

  const warm = Promise.allSettled([
    queryClient.prefetchQuery({
      queryKey: workTaskKeys.today(farmId, membershipId, dayKey),
      queryFn: () =>
        fetchDayTasksBundle(queryClient, farmId, membershipId, dayKey, dayStart, dayEnd),
      staleTime: 10_000,
    }),
    queryClient.prefetchQuery({
      queryKey: ['work-schedule', farmId],
      queryFn: () => getWorkSchedule(farmId),
      staleTime: 10 * 60_000,
    }),
    queryClient.prefetchQuery({
      queryKey: workTaskKeys.types(farmId),
      queryFn: () => getTaskTypes(farmId),
      staleTime: Infinity,
    }),
  ]).then(() => undefined);

  await withTimeout(warm, timeoutMs, undefined, 'Home prefetch');
}
