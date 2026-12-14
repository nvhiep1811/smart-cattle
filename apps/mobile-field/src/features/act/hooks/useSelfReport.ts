import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import * as Crypto from 'expo-crypto';
import { useProfile } from '@/hooks/useAuth';
import { useI18n } from '@/i18n';
import { workTaskKeys } from '@/lib/workTaskKeys';
import {
  bindStepPhotos,
  getTaskTypes,
  handInTask,
  selfReport,
  type SelfReport,
} from '@/api/acceptance.api';
import { uploadStepPhoto } from '@/features/tasks';
import {
  OTHER_WORK_DURATION_MINUTES,
  otherWorkCreation,
  type OtherWorkCreation,
  type OtherWorkStage,
} from '../utils/otherWork';

/** The shared task taxonomy (same cache as the task screens). */
export function useTaskCatalog() {
  const { farmId } = useProfile();
  const { locale } = useI18n();
  return useQuery({
    queryKey: workTaskKeys.types(farmId, locale),
    queryFn: () => getTaskTypes(farmId),
    staleTime: Infinity,
  });
}

/** Sends the report; hands it in at once when nothing is left to add (no photo step, no cow to go through). */
export function useSelfReport() {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({ body, handIn }: { body: SelfReport; handIn: boolean }) => {
      const spec = await selfReport(farmId, body, Crypto.randomUUID());
      return handIn ? handInTask(farmId, spec.workTaskId, Crypto.randomUUID(), null) : spec;
    },
    onSuccess: () => void client.invalidateQueries({ queryKey: ['work-tasks', farmId] }),
  });
}

export interface OtherWorkDraftPhoto {
  uri: string;
  width: number;
  height: number;
  takenAt: string;
}

export interface OtherWorkCheckpoint {
  taskId: string | null;
  /** Reused on retry: the server may have created the task although its response never arrived. */
  creation?: OtherWorkCreation;
  uploadedByUri: Map<string, string>;
}

/**
 * Atomic-feeling 1-tap submission for "Việc khác":
 * 1) Creates the self-report (reusing checkpoint.taskId on retry so no duplicate ghost tasks are created)
 * 2) Uploads each 1280px compressed photo (skipping already-uploaded URIs on retry)
 * 3) Binds photos to step 0 and hands the work in immediately (SUBMITTED -> owner review queue)
 */
export function useSubmitOtherWork() {
  const { farmId } = useProfile();
  const client = useQueryClient();
  return useMutation({
    mutationFn: async ({
      title,
      note,
      photos,
      cattleIds,
      checkpoint,
      onStage,
    }: {
      title: string;
      note: string;
      photos: readonly OtherWorkDraftPhoto[];
      cattleIds?: string[];
      checkpoint: OtherWorkCheckpoint;
      onStage?: (stage: OtherWorkStage) => void;
    }) => {
      const trimmedNote = note.trim();
      let taskId = checkpoint.taskId;
      if (!taskId) {
        onStage?.({ kind: 'creating' });
        const creation = otherWorkCreation(checkpoint, Crypto.randomUUID);
        const spec = await selfReport(
          farmId,
          {
            taskType: 'other',
            title,
            note: trimmedNote,
            doneAt: creation.doneAt,
            durationMinutes: OTHER_WORK_DURATION_MINUTES,
            items: [],
            cattleIds: cattleIds?.length ? cattleIds : undefined,
          },
          creation.key,
        );
        taskId = spec.workTaskId;
        checkpoint.taskId = taskId;
      }

      const attachmentIds: string[] = [];
      for (let i = 0; i < photos.length; i += 1) {
        const photo = photos[i];
        let attachmentId = checkpoint.uploadedByUri.get(photo.uri);
        if (!attachmentId) {
          onStage?.({ kind: 'uploading', done: i + 1, total: photos.length });
          attachmentId = await uploadStepPhoto(farmId, taskId, {
            uri: photo.uri,
            width: photo.width,
            height: photo.height,
          });
          checkpoint.uploadedByUri.set(photo.uri, attachmentId);
        }
        attachmentIds.push(attachmentId);
      }

      onStage?.({ kind: 'handing-in' });
      const lastTakenAt = photos.at(-1)?.takenAt ?? new Date().toISOString();
      await bindStepPhotos(farmId, taskId, 0, attachmentIds, Crypto.randomUUID(), lastTakenAt);
      return handInTask(farmId, taskId, Crypto.randomUUID(), trimmedNote, new Date().toISOString());
    },
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['work-tasks', farmId] });
    },
  });
}
