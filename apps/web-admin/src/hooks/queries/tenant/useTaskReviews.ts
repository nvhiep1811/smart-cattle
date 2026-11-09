import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useMemo, useState } from 'react';
import { newIdempotencyKey } from '@/api/http';
import {
  fetchStepPhoto,
  listReviews,
  listStepPhotos,
  reviewTask,
  type ReviewRequest,
  type ReviewState,
} from '@/api/tenant/taskAcceptance';
import { useFarmSession } from '@/hooks/useFarmSession';

// Keys start with 'tenant' so switching farm drops them (FarmSessionContext.selectFarm).
export const reviewKeys = {
  all: (farmId: string) => ['tenant', 'task-reviews', farmId] as const,
  list: (farmId: string, state: ReviewState) => [...reviewKeys.all(farmId), state] as const,
  photos: (farmId: string, taskId: string) => ['tenant', 'task-photos', farmId, taskId] as const,
};

const useFarmId = () => useFarmSession().currentFarmId ?? '';

/** One review queue; waiting work is checked every 30 s so a fresh hand-in shows up. */
export const useReviews = (state: ReviewState, enabled = true) => {
  const farmId = useFarmId();
  return useQuery({
    queryKey: reviewKeys.list(farmId, state),
    queryFn: () => listReviews(farmId, state),
    enabled: !!farmId && enabled,
    refetchInterval: state === 'SUBMITTED' ? 30_000 : false,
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

/** Object URL of one step photo; revoked when the photo changes or the view unmounts. */
export const usePhotoUrl = (downloadPath: string | null | undefined) => {
  const farmId = useFarmId();
  const [state, setState] = useState<{ path: string; url: string | null } | null>(null);
  useEffect(() => {
    if (!downloadPath || !farmId) return;
    let live = true;
    let url: string | null = null;
    fetchStepPhoto(farmId, downloadPath).then(
      (u) => {
        url = u;
        if (live) setState({ path: downloadPath, url: u });
        else URL.revokeObjectURL(u);
      },
      () => {
        if (live) setState({ path: downloadPath, url: null });
      },
    );
    return () => {
      live = false;
      if (url) URL.revokeObjectURL(url);
    };
  }, [farmId, downloadPath]);
  const current = state?.path === downloadPath ? state : null;
  return { url: current?.url ?? null, loading: !!downloadPath && !current };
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
