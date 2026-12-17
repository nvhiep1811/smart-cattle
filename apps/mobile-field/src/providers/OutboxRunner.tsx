import { onlineManager, useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect } from 'react';
import { AppState, Platform } from 'react-native';
import { bindStepPhotos, photographTarget } from '@/api/acceptance.api';
import { api, ApiError, ensureFreshSession } from '@/api/client';
import { useSession } from '@/features/auth';
import {
  clearTaskEvidence,
  markStepPhotoFailed,
  markStepPhotoSent,
  uploadStepPhoto,
} from '@/features/tasks';
import {
  isRetryable,
  noteAnswer,
  noteFailure,
  outbox,
  requestFarmSync,
  setOutboxFlusher,
  useOutbox,
  type OutboxItem,
} from '@/sync';

const EVERY_MS = 15_000;

const send = async (item: OutboxItem, isCurrent: () => boolean): Promise<void | 'skipped'> => {
  try {
    if (item.kind === 'step-photo' && item.photo && item.taskId) {
      const { localUri, step, width, height, takenAt } = item.photo;
      let attachmentId = item.photo.attachmentId;
      if (!attachmentId) {
        attachmentId = await uploadStepPhoto(
          item.farmId,
          item.taskId,
          {
            uri: localUri,
            width,
            height,
          },
          {
            scanId: item.photo.scanId,
            isCurrent,
            onUploaded: (id) => outbox.markPhotoScanning(item.id, localUri, id),
          },
        );
        await outbox.updatePhotoAttachment(item.id, attachmentId);
      }
      if (!isCurrent()) return 'skipped';
      await bindStepPhotos(item.farmId, item.taskId, step, [attachmentId], item.id, takenAt);
      markStepPhotoSent(item.taskId, step, localUri, attachmentId);
      noteAnswer();
      return;
    }

    if (item.kind === 'cow-photo' && item.cowPhoto && item.taskId) {
      const attachmentIds: string[] = [];
      for (const p of item.cowPhoto.photos) {
        if (!isCurrent()) return 'skipped';
        let attachmentId = p.attachmentId;
        if (!attachmentId) {
          attachmentId = await uploadStepPhoto(
            item.farmId,
            item.taskId,
            {
              uri: p.localUri,
              width: p.width,
              height: p.height,
            },
            {
              scanId: p.scanId,
              isCurrent,
              onUploaded: (id) => outbox.markPhotoScanning(item.id, p.localUri, id),
            },
          );
          await outbox.updateCowPhotoAttachment(item.id, p.localUri, attachmentId);
        }
        attachmentIds.push(attachmentId);
      }
      if (!isCurrent()) return 'skipped';
      await photographTarget(
        item.farmId,
        item.taskId,
        item.cowPhoto.cattleId,
        attachmentIds,
        item.id,
      );
      noteAnswer();
      return;
    }

    await api(item.request.path, {
      method: item.request.method,
      body: item.request.body,
      farmId: item.farmId,
      headers: { 'Idempotency-Key': item.id },
    });
    if (item.kind === 'hand-in' && item.taskId) {
      clearTaskEvidence(item.taskId);
    }
    noteAnswer();
  } catch (e: unknown) {
    if (!isCurrent()) throw e;
    if (item.kind === 'step-photo' && item.photo && item.taskId && !isRetryable(e)) {
      markStepPhotoFailed(item.taskId, item.photo.step, item.photo.localUri);
    }
    noteFailure(e);
    throw e;
  }
};

const describe = (e: unknown) =>
  e instanceof ApiError ? e.message : e instanceof Error ? e.message : String(e);

/**
 * Sends the work kept with no signal as soon as the phone is back online: every 15 s while some waits, when the app
 * comes back to the front, when the server answers again, and when the browser says it is online (web build). Screens
 * are refreshed after a send.
 */
export function OutboxRunner() {
  const { state } = useSession();
  const client = useQueryClient();
  const farmId = state.status === 'signedIn' ? state.profile.farmId : undefined;
  const userId = state.status === 'signedIn' ? state.profile.userId : undefined;
  const { waiting } = useOutbox(farmId);

  const flush = useCallback(async () => {
    if (!farmId || !userId || !outbox.waiting(farmId)) return;
    const worker = outbox.forWorker(userId, farmId);
    // Renew the session first, then sync: an expired token never costs a refused send.
    try {
      await ensureFreshSession();
    } catch (e) {
      noteFailure(e);
      return; // no answer: tried again later; session ended: the work stays for the same person
    }
    if (!worker.isCurrent()) return;
    const result = await outbox.flush(send, describe);
    if (!worker.isCurrent()) return;
    if (result.sent > 0) {
      void requestFarmSync('OUTBOX_FLUSH', result.sent);
    }
    if (result.sent > 0 || result.failed > 0) void client.invalidateQueries();
  }, [client, farmId, userId]);

  useEffect(() => {
    void outbox.load().then(flush);
    setOutboxFlusher(flush);
    return () => setOutboxFlusher(null);
  }, [flush]);

  useEffect(() => {
    if (!waiting) return;
    const timer = setInterval(() => void flush(), EVERY_MS);
    return () => clearInterval(timer);
  }, [waiting, flush]);

  useEffect(() => {
    const sub = AppState.addEventListener('change', (s) => {
      if (s === 'active') void flush();
    });
    // The app learnt the server answers again (sync/connectivity): send at once.
    const back = onlineManager.subscribe((online) => {
      if (online) void flush();
    });
    let off: (() => void) | undefined;
    if (Platform.OS === 'web' && typeof window !== 'undefined') {
      const online = () => void flush();
      window.addEventListener('online', online);
      off = () => window.removeEventListener('online', online);
    }
    return () => {
      sub.remove();
      back();
      off?.();
    };
  }, [flush]);

  return null;
}
