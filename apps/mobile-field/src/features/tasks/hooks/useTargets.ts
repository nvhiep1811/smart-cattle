import {
  onlineManager,
  useMutation,
  useQuery,
  useQueryClient,
  type QueryClient,
} from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { ApiError } from '@/api/errors';
import { useProfile } from '@/hooks/useAuth';
import {
  getLastCheck,
  listTargets,
  photographTarget,
  recordTarget,
  stepPhotos,
  unbindStepPhoto,
} from '@/api/acceptance.api';
import type { StepFile } from './useStepFiles';
import type { Photo } from '@/features/scan';
import { keepCowPhoto } from '../utils/evidencePhotos';
import { PhotoUploadPaused, uploadStepPhoto } from '@/features/evidence';
import { isOffline, localStamp, outbox, sendOrQueue } from '@/sync';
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

/** Each open task's cows, read ahead in small batches while online so Home stays smooth and work works offline. */
export function prefetchTargets(client: QueryClient, farmId: string, taskIds: string[]) {
  const missing = taskIds.filter((id) => !client.getQueryData(targetsKey(farmId, id)));
  if (missing.length === 0) return;
  const BATCH = 3;
  void (async () => {
    for (let i = 0; i < missing.length; i += BATCH) {
      await Promise.allSettled(
        missing.slice(i, i + BATCH).map((id) =>
          client.prefetchQuery({
            queryKey: targetsKey(farmId, id),
            queryFn: () => listTargets(farmId, id),
            staleTime: 5 * 60_000,
          }),
        ),
      );
    }
  })();
}

/** Records one cow; the task's evidence (values in cow order) comes back and the list refreshes. */
/** Tắm / Cắt móng: one cow's photo, taken now — uploaded and scanned, then the cow's; the cow is done. */
export function useCowPhoto(taskId: string) {
  const { farmId, userId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    // One photo (Tắm, Cắt móng) or several taken of the cow (Tiêm phòng): uploaded & bound, or queued in Outbox when offline.
    mutationFn: async ({
      cattleId,
      photo,
      photos,
    }: {
      cattleId: string;
      photo?: Photo;
      photos?: Photo[];
    }) => {
      const all = photos ?? (photo ? [photo] : []);
      const worker = outbox.forWorker(userId, farmId);
      const key = Crypto.randomUUID();
      const targets = client.getQueryData<TaskTarget[]>(targetsKey(farmId, taskId));
      const code = targets?.find((x) => x.cattleId === cattleId)?.code ?? '';

      const pending: (string | undefined)[] = [];
      const enqueue = async (uploadedIds: (string | undefined)[]) => {
        const durable = all.map((p, idx) => ({
          localUri: keepCowPhoto(taskId, cattleId, p),
          width: p.width,
          height: p.height,
          attachmentId: uploadedIds[idx],
          scanId: pending[idx],
        }));
        await outbox.add({
          id: key,
          owner: worker.owner,
          farmId,
          kind: 'cow-photo',
          label: code,
          taskId,
          request: {
            method: 'POST',
            path: `/work-tasks/${taskId}/targets/${cattleId}/photos`,
            body: {},
          },
          cowPhoto: { cattleId, photos: durable },
        });
        if (!worker.isCurrent()) return null;
        client.setQueryData<TaskTarget[]>(targetsKey(farmId, taskId), (rows) =>
          rows?.map((x) =>
            x.cattleId === cattleId ? { ...x, doneAt: localStamp(), ok: true, skipped: null } : x,
          ),
        );
        return null;
      };

      await outbox.load();
      if (!worker.isCurrent() || !onlineManager.isOnline() || outbox.waiting(farmId)) {
        return enqueue([]);
      }

      const ids: string[] = [];
      try {
        for (const [index, p] of all.entries()) {
          if (!worker.isCurrent()) return enqueue(ids);
          ids.push(
            await uploadStepPhoto(farmId, taskId, p, {
              isCurrent: worker.isCurrent,
              onUploaded: (id) => {
                pending[index] = id;
              },
            }),
          );
          pending[index] = undefined;
        }
        if (!worker.isCurrent()) return enqueue(ids);
        const spec = await photographTarget(farmId, taskId, cattleId, ids, key);
        return worker.isCurrent() ? spec : null;
      } catch (err) {
        if (
          err instanceof PhotoUploadPaused ||
          isOffline(err) ||
          (err instanceof ApiError && err.code === 'PHOTO_SCAN_TIMEOUT')
        ) {
          return enqueue(ids);
        }
        throw err;
      }
    },
    onSuccess: (spec) => {
      if (spec) {
        client.setQueryData(specKey(farmId, taskId), spec);
        void client.invalidateQueries({ queryKey: targetsKey(farmId, taskId) });
        void client.invalidateQueries({ queryKey: photosKey(farmId, taskId) });
      }
    },
  });
}

/** Each cow's photos on the server by ear tag, every one of them (Tiêm phòng: a cow may have several). */
export function useCowPhotoLists(taskId: string, enabled: boolean) {
  const { farmId } = useProfile();
  return useQuery({
    queryKey: [...photosKey(farmId, taskId), 'lists'] as const,
    enabled,
    queryFn: async () => {
      const byCode = new Map<string, StepFile[]>();
      for (const step of await stepPhotos(farmId, taskId))
        for (const file of step.files) {
          const code = step.cows?.[file.id];
          if (code)
            byCode.set(code, [
              ...(byCode.get(code) ?? []),
              { id: file.id, downloadPath: file.downloadPath },
            ]);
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
