import { onlineManager, useQueryClient } from '@tanstack/react-query';
import { usePathname } from 'expo-router';
import { useCallback, useEffect, useRef } from 'react';
import { AppState } from 'react-native';
import { useSession } from '@/features/auth';
import {
  noteAnswer,
  noteFailure,
  outbox,
  setFarmSyncHandler,
  syncEngine,
  type SyncEventKind,
} from '@/sync';

/**
 * Coordinates background farm sync across app opens, online recovery, outbox flushes, and manual
 * refreshes. Always yields to ReadyScreen on /ready and yields ONLINE_RECOVERY to OutboxRunner
 * when queued offline work is waiting so the owner sees one clear activity entry.
 */
export function SyncRunner() {
  const { state } = useSession();
  const pathname = usePathname();
  const queryClient = useQueryClient();
  const wasOfflineRef = useRef(!onlineManager.isOnline());
  const inReady = pathname === '/ready';

  const userId = state.status === 'signedIn' ? state.profile.userId : null;
  const farmId = state.status === 'signedIn' ? state.profile.farmId : null;
  const owner = userId && farmId ? `${userId}:${farmId}` : null;

  const run = useCallback(
    async (trigger: SyncEventKind, itemsSent = 0) => {
      if (!owner || !farmId) return;
      if (!onlineManager.isOnline() && trigger !== 'MANUAL_REFRESH') return;
      const res = await syncEngine.syncFarmNow({
        owner,
        farmId,
        trigger,
        itemsSent,
        force: trigger === 'MANUAL_REFRESH' || trigger === 'OUTBOX_FLUSH',
      });
      if (res.status === 'synced' || res.status === 'partial') {
        noteAnswer();
        if (res.appliedChanges > 0) {
          void queryClient.invalidateQueries();
        }
      } else if (res.status === 'error' && res.error) {
        noteFailure(res.error);
      }
      return res;
    },
    [farmId, owner, queryClient],
  );

  useEffect(() => {
    if (!owner) {
      setFarmSyncHandler(null);
      return;
    }
    setFarmSyncHandler(run);
    void syncEngine.hydrateLastSyncAt(owner);
    return () => setFarmSyncHandler(null);
  }, [owner, run]);

  // Initial sync upon entering signed-in state (normal LoginScreen sign-in; /ready owns INITIAL_SYNC).
  useEffect(() => {
    if (!owner || inReady) return;
    void run('APP_OPEN');
  }, [inReady, owner, run]);

  // Foreground resume & offline -> online transition.
  useEffect(() => {
    if (!owner || !farmId) return;
    const appSub = AppState.addEventListener('change', (nextState) => {
      if (nextState === 'active' && !inReady) {
        void run('APP_OPEN');
      }
    });
    const onlineSub = onlineManager.subscribe((online) => {
      if (!online) {
        wasOfflineRef.current = true;
        return;
      }
      if (wasOfflineRef.current) {
        wasOfflineRef.current = false;
        // If offline work is waiting, OutboxRunner will flush first and report OUTBOX_FLUSH.
        if (!inReady && !outbox.waiting(farmId)) {
          void run('ONLINE_RECOVERY');
        }
      }
    });
    return () => {
      appSub.remove();
      onlineSub();
    };
  }, [farmId, inReady, owner, run]);

  return null;
}
