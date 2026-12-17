import type { QueryClient } from '@tanstack/react-query';
import { i18n, matchLocale } from '@smartcattle/i18n';
import { getTaskTypes, listTaskSpecs, listWorkLinks, type TaskSpec } from '@/api/acceptance.api';
import { getFarm, getWorkSchedule } from '@/api/farm.api';
import { getTaskPhases, listWorkTasks, type WorkTask } from '@/api/tasks.api';
import { withTimeout } from './timeout';
import { toLocalDayKey, toLocalDayString, workTaskKeys } from './workTaskKeys';

export { toLocalDayKey, toLocalDayString, workTaskKeys };

/** How far back the week strip marks days with work still open. */
export const CARRY_DAYS = 7;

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

/** Fetches open carry-over tasks from the past week and seeds their specs in parallel. */
export async function fetchCarryTasksBundle(
  queryClient: QueryClient,
  farmId: string,
  membershipId: string | undefined,
  todayKey: string,
  sinceStart: string,
  todayStart: string,
): Promise<WorkTask[]> {
  const pages = await Promise.all(
    (['PLANNED', 'IN_PROGRESS'] as const).map((status) =>
      listWorkTasks(farmId, {
        assignedMembershipId: membershipId,
        status,
        from: sinceStart,
        to: todayStart,
        size: 50,
      }),
    ),
  );
  const open = pages.flatMap((p) => p.items);
  if (open.length === 0) {
    queryClient.setQueryData(workTaskKeys.carrySpecs(farmId, membershipId, todayKey), [], {
      updatedAt: Date.now(),
    });
    return [];
  }
  const openIds = [...new Set(open.map((t) => t.id))];
  const [links, freshSpecs] = await Promise.all([
    listWorkLinks(farmId, openIds).catch(() => []),
    listAllTaskSpecs(farmId, openIds).catch(() => null),
  ]);
  const parts = new Set(links.filter((l) => l.partOfTaskId).map((l) => l.workTaskId));
  const kept = (parts.size ? open.filter((t) => !parts.has(t.id)) : open).sort((a, b) =>
    a.scheduledAt.localeCompare(b.scheduledAt),
  );
  const keptSet = new Set(kept.map((t) => t.id));
  const stamp = Date.now();
  if (freshSpecs) {
    const keptSpecs = freshSpecs.filter((sp) => keptSet.has(sp.workTaskId));
    queryClient.setQueryData(workTaskKeys.carrySpecs(farmId, membershipId, todayKey), keptSpecs, {
      updatedAt: stamp,
    });
    for (const sp of keptSpecs) {
      const existing = queryClient.getQueryState(workTaskKeys.spec(farmId, sp.workTaskId));
      if (!existing || existing.dataUpdatedAt < stamp) {
        queryClient.setQueryData(workTaskKeys.spec(farmId, sp.workTaskId), sp, {
          updatedAt: stamp,
        });
      }
    }
  }
  return kept;
}

/**
 * Pre-warms every query HomeScreen needs on Frame 0 (today's tasks + specs + phases, 7-day carry-over
 * badges, farm metadata for sunrise/sunset, shift schedule, and task taxonomy) in parallel behind
 * BrandLaunchOverlay. Bounded by `timeoutMs` so a slow or offline network never stalls navigation.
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
  const since = new Date(now);
  since.setDate(since.getDate() - CARRY_DAYS);
  const carryFrom = toLocalDayString(since, false);

  const warm = Promise.allSettled([
    queryClient.prefetchQuery({
      queryKey: workTaskKeys.today(farmId, membershipId, dayKey),
      queryFn: () =>
        fetchDayTasksBundle(queryClient, farmId, membershipId, dayKey, dayStart, dayEnd),
      staleTime: 10_000,
    }),
    queryClient.prefetchQuery({
      queryKey: workTaskKeys.carry(farmId, membershipId, dayKey),
      queryFn: () =>
        fetchCarryTasksBundle(queryClient, farmId, membershipId, dayKey, carryFrom, dayStart),
      staleTime: 30_000,
    }),
    queryClient.prefetchQuery({
      queryKey: ['work-schedule', farmId],
      queryFn: () => getWorkSchedule(farmId),
      staleTime: 10 * 60_000,
    }),
    queryClient.prefetchQuery({
      queryKey: ['farm', farmId],
      queryFn: () => getFarm(farmId),
      staleTime: 60 * 60_000,
    }),
    queryClient.prefetchQuery({
      // The language its request is sent in (the API client's Accept-Language).
      queryKey: workTaskKeys.types(farmId, matchLocale(i18n.locale) ?? 'vi'),
      queryFn: () => getTaskTypes(farmId),
      staleTime: Infinity,
    }),
  ]).then(() => undefined);

  await withTimeout(warm, timeoutMs, undefined, 'Home prefetch');
}
