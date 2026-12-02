import { usePhoto } from '@/hooks/usePhoto';
import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import { useMemo } from 'react';
import { newIdempotencyKey } from '@/api/http';
import {
  excuseLate,
  fetchStepPhoto,
  getStockReceipt,
  getTaskReadings,
  getWorkerPoints,
  listReviews,
  listTaskTargets,
  listStepPhotos,
  reviewTask,
  type LateExcuseRequest,
  type ReviewRequest,
  type ReviewState,
} from '@/api/tenant/taskAcceptance';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const reviewKeys = {
  all: (farmId: string) => ['tenant', 'task-reviews', farmId] as const,
  list: (farmId: string, state: ReviewState) => [...reviewKeys.all(farmId), state] as const,
  photos: (farmId: string, taskId: string) => ['tenant', 'task-photos', farmId, taskId] as const,
  readings: (farmId: string, taskId: string) =>
    [...reviewKeys.all(farmId), 'readings', taskId] as const,
  targets: (farmId: string, taskId: string) =>
    [...reviewKeys.all(farmId), 'targets', taskId] as const,
  receipt: (farmId: string, taskId: string) =>
    [...reviewKeys.all(farmId), 'receipt', taskId] as const,
  points: (farmId: string, month: string) => ['tenant', 'worker-points', farmId, month] as const,
};

/** The farm's points book for a month (yyyy-MM). Decisions on work change it, so it is read fresh. */
export const useWorkerPoints = (month: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: reviewKeys.points(farmId, month),
    queryFn: () => getWorkerPoints(farmId, month),
    enabled: !!farmId,
  });
};

/** Several months of the points book at once (yyyy-MM each), sharing the single-month cache. */
export const useWorkerPointsMonths = (months: string[]) => {
  const farmId = useFarmId();
  return useQueries({
    queries: months.map((month) => ({
      queryKey: reviewKeys.points(farmId, month),
      queryFn: () => getWorkerPoints(farmId, month),
      enabled: !!farmId,
    })),
  });
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** One review queue; waiting work is checked every 15 s so a fresh hand-in (urgent readings above all) shows up. */
export const useReviews = (state: ReviewState, enabled = true, include?: string | null) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: include
      ? [...reviewKeys.list(farmId, state), include]
      : reviewKeys.list(farmId, state),
    queryFn: () => listReviews(farmId, state, include),
    enabled: !!farmId && enabled,
    refetchInterval: state === 'SUBMITTED' ? 15_000 : false,
  });
};

/** The photos a worker sent for a task's steps; bound photos never change, so they are fetched once. */
export const useStepPhotos = (taskId: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: reviewKeys.photos(farmId, taskId),
    queryFn: () => listStepPhotos(farmId, taskId),
    enabled: !!farmId && !!taskId,
    staleTime: 60_000,
  });
};

/** The readings (and skin scan) a worker sent for review; work holding none answers 404, read as none. */
export const useTaskReadings = (taskId: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: reviewKeys.readings(farmId, taskId),
    queryFn: () => getTaskReadings(farmId, taskId),
    enabled: !!farmId && !!taskId,
    retry: false,
  });
};

/** The cows of work done cow by cow (Kiểm tra đàn), each with what became of it. */
/** A Nhập kho task's ordered lines with their prices (owner only). */
export const useStockReceipt = (taskId: string, enabled: boolean) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: reviewKeys.receipt(farmId, taskId),
    queryFn: () => getStockReceipt(farmId, taskId),
    enabled: enabled && !!farmId && !!taskId,
  });
};

export const useTaskTargets = (taskId: string) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: reviewKeys.targets(farmId, taskId),
    queryFn: () => listTaskTargets(farmId, taskId),
    enabled: !!farmId && !!taskId,
  });
};

/** One step photo, kept for the session (hooks/usePhoto). */
export const usePhotoUrl = (downloadPath: string | null | undefined) => {
  const farmId = useFarmId();
  const key = downloadPath && farmId ? `${farmId}|step|${downloadPath}` : null;
  return usePhoto(key, () => fetchStepPhoto(farmId!, downloadPath!));
};

/** A decision refreshes the queues, the bell and the day's work (an accepted task completes). */
export const useReviewTask = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ taskId, body }: { taskId: string; body: ReviewRequest }) =>
      reviewTask(farmId, taskId, body, newIdempotencyKey()),
    onSettled: () =>
      Promise.all([
        client.invalidateQueries({ queryKey: reviewKeys.all(farmId) }),
        client.invalidateQueries({ queryKey: ['tenant', 'notifications', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
        // An accepted move or culling changes where cows stand, or whether they are still on the farm.
        client.invalidateQueries({ queryKey: ['tenant', 'pending-moves', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'barns'] }),
        client.invalidateQueries({ queryKey: ['tenant', 'health-cases'] }),
        // Accepted readings and skin scans enter the cow's record.
        client.invalidateQueries({ queryKey: ['tenant', 'cattle-twin', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'worker-points', farmId] }),
        // An accepted intake brings its cows into the herd (and a new lot), its tags onto them.
        client.invalidateQueries({ queryKey: ['tenant', 'ear-tags', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'running-lots', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'lots'] }),
      ]),
  });
};

/** Owner: a late work excused refreshes the day's work (its specs) and the points book. */
export const useExcuseLate = () => {
  const farmId = useFarmId();
  const client = useQueryClient();
  return useMutation({
    mutationFn: ({ taskId, body }: { taskId: string; body: LateExcuseRequest }) =>
      excuseLate(farmId, taskId, body),
    onSettled: () =>
      Promise.all([
        client.invalidateQueries({ queryKey: ['tenant', 'day-work', farmId] }),
        client.invalidateQueries({ queryKey: ['tenant', 'worker-points', farmId] }),
      ]),
  });
};

/** Owner: which tasks are handed in (waiting) or sent back, from the two review queues, by task id. */
export const useReviewStates = (enabled: boolean) => {
  const submitted = useReviews('SUBMITTED', enabled);
  const returned = useReviews('RETURNED', enabled);
  return useMemo(() => {
    const map = new Map<string, 'SUBMITTED' | 'RETURNED'>();
    for (const i of submitted.data ?? []) map.set(i.workTaskId, 'SUBMITTED');
    for (const i of returned.data ?? []) map.set(i.workTaskId, 'RETURNED');
    return map;
  }, [submitted.data, returned.data]);
};

/**
 * One handed-in task as the review queues have it (waiting, sent back or accepted), for reading its work again
 * elsewhere (a health case). Shares the queues' cache; null while loading or when it is past the accepted list's
 * newest 50.
 */
export const useReviewItem = (taskId: string) => {
  const on = !!taskId;
  const submitted = useReviews('SUBMITTED', on);
  const returned = useReviews('RETURNED', on);
  const accepted = useReviews('ACCEPTED', on);
  return useMemo(
    () =>
      [submitted.data, returned.data, accepted.data]
        .flatMap((l) => l ?? [])
        .find((i) => i.workTaskId === taskId) ?? null,
    [submitted.data, returned.data, accepted.data, taskId],
  );
};
