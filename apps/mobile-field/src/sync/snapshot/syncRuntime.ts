import { useSyncExternalStore } from 'react';
import { ensureFreshSession } from '@/api/client';
import { rotateInstallationId } from '@/lib/device';
import { kvStorage } from '../storage/offlineDb';
import {
  acknowledgeSync,
  readChangesPage,
  readSnapshotPage,
  registerDevice,
  startSnapshot,
  type SyncEventKind,
} from './api';
import { localStore } from './localStore';
import { createSyncEngine, type SyncResult } from './syncEngine';

localStore.setStorageAdapter(kvStorage);

export const syncEngine = createSyncEngine({
  kv: kvStorage,
  local: localStore,
  ensureFreshSession: async () => {
    await ensureFreshSession();
  },
  rotateInstallationId,
  registerDevice,
  startSnapshot,
  readSnapshotPage,
  readChangesPage,
  acknowledgeSync,
});

type SyncRequestHandler = (trigger: SyncEventKind, itemsSent?: number) => Promise<SyncResult | void>;
let activeSyncHandler: SyncRequestHandler | null = null;

/** Registered by SyncRunner while a worker is signed in. */
export function setFarmSyncHandler(handler: SyncRequestHandler | null): void {
  activeSyncHandler = handler;
}

/** Triggers a farm sync (e.g. from OutboxRunner after flushing offline work, or HomeScreen pull-to-refresh). */
export function requestFarmSync(
  trigger: SyncEventKind,
  itemsSent = 0,
): Promise<SyncResult | void> {
  if (!activeSyncHandler) return Promise.resolve();
  return activeSyncHandler(trigger, itemsSent);
}

/** Live sync status (syncing spinner + lastSyncAt ISO timestamp) for worker UI. */
export function useSyncStatus() {
  return useSyncExternalStore(
    syncEngine.subscribeStatus,
    syncEngine.getStatus,
    syncEngine.getStatus,
  );
}
