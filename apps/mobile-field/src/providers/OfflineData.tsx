import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useRef } from 'react';
import { useSession } from '@/features/auth';
import { keepQueriesOffline, noteAnswer, outbox, queryStore, watchConnectivity } from '@/sync';

/**
 * What the phone keeps for working with no signal, tied to who is signed in and in which farm: their screens' last
 * answers (SQLite) and their queue. Signing out (or a session the server ended) takes the farm's data off the phone; queued work stays,
 * sent once the same person signs in again.
 */
export function OfflineData() {
  const { state } = useSession();
  const client = useQueryClient();
  // What the phone keeps is per account and farm: another farm of the same person never sees it.
  const owner =
    state.status === 'signedIn' ? `${state.profile.userId}:${state.profile.farmId}` : null;
  const signedOut = state.status === 'signedOut';
  const clearingRef = useRef<Promise<void>>(Promise.resolve());
  const wasSignedOutRef = useRef(false);

  useEffect(() => watchConnectivity(), []);

  useEffect(() => {
    if (!signedOut) return;
    wasSignedOutRef.current = true;
    client.clear();
    clearingRef.current = queryStore.clear().catch(() => undefined);
  }, [client, signedOut]);

  useEffect(() => {
    outbox.setOwner(owner);
    if (!owner) return;
    // Reaching signedIn from signedOut means a live login() just succeeded: never leave queries paused as offline.
    if (wasSignedOutRef.current) {
      wasSignedOutRef.current = false;
      noteAnswer();
    }
    let stop: (() => void) | undefined;
    let cancelled = false;
    void clearingRef.current.then(() => {
      if (!cancelled) stop = keepQueriesOffline(client, queryStore, owner);
    });
    return () => {
      cancelled = true;
      stop?.();
    };
  }, [client, owner]);

  return null;
}
