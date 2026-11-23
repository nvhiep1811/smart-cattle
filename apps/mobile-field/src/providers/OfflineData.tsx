import { useQueryClient } from '@tanstack/react-query';
import { useEffect } from 'react';
import { useSession } from '@/features/auth';
import { keepQueriesOffline, outbox, queryStore, watchConnectivity } from '@/sync';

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

  useEffect(() => watchConnectivity(), []);

  useEffect(() => {
    outbox.setOwner(owner);
    if (owner) return keepQueriesOffline(client, queryStore, owner);
  }, [client, owner]);

  useEffect(() => {
    if (!signedOut) return;
    client.clear();
    void queryStore.clear().catch(() => undefined);
  }, [client, signedOut]);

  return null;
}
