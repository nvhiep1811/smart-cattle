import { onlineManager, useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect } from 'react';
import { AppState, Platform } from 'react-native';
import { api, ApiError, ensureFreshSession } from '@/api/client';
import { useSession } from '@/features/auth';
import {
  noteAnswer,
  noteFailure,
  outbox,
  setOutboxFlusher,
  useOutbox,
  type OutboxItem,
} from '@/sync';

const EVERY_MS = 15_000;

const send = (item: OutboxItem) =>
  api(item.request.path, {
    method: item.request.method,
    body: item.request.body,
    farmId: item.farmId,
    headers: { 'Idempotency-Key': item.id },
  }).then(
    () => noteAnswer(),
    (e: unknown) => {
      noteFailure(e);
      throw e;
    },
  );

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
  const { waiting } = useOutbox(farmId);

  const flush = useCallback(async () => {
    if (!farmId || !outbox.waiting(farmId)) return;
    // Renew the session first, then sync: an expired token never costs a refused send.
    try {
      await ensureFreshSession();
    } catch (e) {
      noteFailure(e);
      return; // no answer: tried again later; session ended: the work stays for the same person
    }
    const result = await outbox.flush(send, describe);
    if (result.sent > 0 || result.failed > 0) void client.invalidateQueries();
  }, [client, farmId]);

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
