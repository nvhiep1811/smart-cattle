import { useMutation, useQuery, useQueryClient, type QueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useProfile } from '@/hooks/useAuth';
import {
  getLastCheck,
  listTargets,
  photographTarget,
  recordTarget,
  stepPhotos,
  unbindStepPhoto,
} from '@/api/acceptance.api';
import type { Photo } from '@/features/scan';
import { uploadStepPhoto } from '../utils/stepPhotoUpload';
import { localStamp, outbox, sendOrQueue } from '@/sync';
import type { TaskTarget } from '@/api/acceptance.api';

const targetsKey = (farmId: string, id: string) => ['work-tasks', farmId, 'targets', id] as const;
const specKey = (farmId: string, id: string) => ['work-tasks', farmId, 'spec', id] as const;
const photosKey = (farmId: string, id: string) => ['work-tasks', farmId, 'cow-photos', id] as const;

/** The task's cows in order; empty for work not done animal by animal. */
export function useTargets(taskId: string) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: targetsKey(farmId, taskId),
    queryFn: () => listTargets(farmId, taskId),
  });
}

/** Each open task's cows, read ahead while online so the work can be done with no signal. */
export function prefetchTargets(client: QueryClient, farmId: string, taskIds: string[]) {
  for (const id of taskIds)
    void client.prefetchQuery({
      queryKey: targetsKey(farmId, id),
      queryFn: () => listTargets(farmId, id),
      staleTime: 5 * 60_000,
    });
}

/** Records one cow; the task's evidence (values in cow order) comes back and the list refreshes. */
/** Tắm / Cắt móng: one cow's photo, taken now — uploaded and scanned, then the cow's; the cow is done. */
export function useCowPhoto(taskId: string) {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({ cattleId, photo }: { cattleId: string; photo: Photo }) => {
      const attachmentId = await uploadStepPhoto(farmId, taskId, photo);
      return photographTarget(farmId, taskId, cattleId, [attachmentId], Crypto.randomUUID());
    },
    onSuccess: (spec) => {
      client.setQueryData(specKey(farmId, taskId), spec);
      void client.invalidateQueries({ queryKey: targetsKey(farmId, taskId) });
      void client.invalidateQueries({ queryKey: photosKey(farmId, taskId) });
    },
  });
}

/** Tắm / Cắt móng: each cow's photo on the server (its attachment and where to read it), by ear tag. */
export function useCowPhotos(taskId: string, enabled: boolean) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: photosKey(farmId, taskId),
    enabled,
    queryFn: async () => {
      const byCode = new Map<string, { attachmentId: string; downloadPath: string }>();
      for (const step of await stepPhotos(farmId, taskId))
        for (const file of step.files) {
          const code = step.cows?.[file.id];
          if (code) byCode.set(code, { attachmentId: file.id, downloadPath: file.downloadPath });
        }
      return byCode;
    },
  });
}

/** Takes a cow's photo off while the work is open: the cow is back to do, to be taken again. */
export function useUnbindCowPhoto(taskId: string) {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: (attachmentId: string) => unbindStepPhoto(farmId, taskId, attachmentId),
    onSuccess: (spec) => {
      client.setQueryData(specKey(farmId, taskId), spec);
      void client.invalidateQueries({ queryKey: targetsKey(farmId, taskId) });
      void client.invalidateQueries({ queryKey: photosKey(farmId, taskId) });
    },
  });
}

export function useRecordTarget(taskId: string) {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({
      cattleId,
      body,
    }: {
      cattleId: string;
      body: {
        items?: { index: number; value: number }[];
        skipped?: 'NOT_FOUND' | 'SICK' | 'OTHER';
        ok?: boolean;
        note?: string;
      };
    }) => {
      // With no signal the cow is kept and sent later under the same key (sync/outbox); it shows done meanwhile.
      const key = Crypto.randomUUID();
      const targets = client.getQueryData<TaskTarget[]>(targetsKey(farmId, taskId));
      const code = targets?.find((x) => x.cattleId === cattleId)?.code ?? '';
      const sent = await sendOrQueue(
        outbox,
        {
          id: key,
          farmId,
          kind: 'cow-record',
          label: code,
          taskId,
          request: { method: 'POST', path: `/work-tasks/${taskId}/targets/${cattleId}`, body },
        },
        () => recordTarget(farmId, taskId, cattleId, body, key),
      );
      if (!sent.queued) return sent.value;
      client.setQueryData<TaskTarget[]>(targetsKey(farmId, taskId), (rows) =>
        rows?.map((x) =>
          x.cattleId === cattleId
            ? {
                ...x,
                doneAt: localStamp(),
                results: body.items ?? x.results,
                skipped: body.skipped ?? null,
                ok: body.ok ?? false,
                note: body.note ?? null,
              }
            : x,
        ),
      );
      return null;
    },
    onSuccess: (spec) => {
      if (spec) client.setQueryData(specKey(farmId, taskId), spec);
      void client.invalidateQueries({ queryKey: targetsKey(farmId, taskId) });
      void client.invalidateQueries({ queryKey: ['barn-slots', farmId] });
      void client.invalidateQueries({ queryKey: ['cow-health-states', farmId] });
    },
  });
}

/** A cow's last check in its record with its skin set (null when it has none yet); asked once a cow is on the card. */
export function useLastCheck(cattleId: string | null) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: ['cattle-last-check', farmId, cattleId],
    queryFn: () => getLastCheck(farmId, cattleId!),
    enabled: !!cattleId,
    staleTime: 5 * 60_000,
  });
}
