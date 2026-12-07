import * as Crypto from 'expo-crypto';
import {
  getNoticePreferences,
  saveNoticePreferences,
  type NoticePreferences,
} from '@/api/notifications.api';
import * as pushApi from '@/api/push.api';
import { getStorageItem, removeStorageItem, setStorageItem } from '@/lib/auth/token-storage';
import {
  clearSyncedRegistrationState,
  revokeSyncedRegistration,
  syncPushRegistration,
  type Deps,
  type Device,
  type Saved,
  type SyncDeps,
  type SyncState,
} from './pushInstallation';

const KEY = 'smartcattle_push_installation';
const SYNC_KEY = 'smartcattle_push_registration_state';

let savedCache: { loaded: boolean; value: Saved | null } = { loaded: false, value: null };
let syncStateCache: { loaded: boolean; value: SyncState | null } = {
  loaded: false,
  value: null,
};

async function readJson<T>(key: string): Promise<T | null> {
  const raw = await getStorageItem(key);
  if (!raw) return null;
  try {
    return JSON.parse(raw) as T;
  } catch {
    return null;
  }
}

/** This phone's installation in SecureStore, and the server calls, for pushInstallation. */
const deps: Deps = {
  load: async () => {
    if (savedCache.loaded) return savedCache.value;
    const value = await readJson<Saved>(KEY);
    savedCache = { loaded: true, value };
    return value;
  },
  save: async (saved) => {
    savedCache = { loaded: true, value: saved };
    await setStorageItem(KEY, JSON.stringify(saved));
  },
  newId: () => Crypto.randomUUID(),
  register: pushApi.registerInstallation,
  read: pushApi.readInstallation,
  rotate: pushApi.rotateInstallationSecret,
  revoke: pushApi.revokeInstallation,
};

const syncDeps: SyncDeps<NoticePreferences> = {
  installation: deps,
  loadSyncState: async () => {
    if (syncStateCache.loaded) return syncStateCache.value;
    const value = await readJson<SyncState>(SYNC_KEY);
    syncStateCache = { loaded: true, value };
    return value;
  },
  saveSyncState: async (state) => {
    syncStateCache = { loaded: true, value: state };
    if (state) {
      await setStorageItem(SYNC_KEY, JSON.stringify(state));
    } else {
      await removeStorageItem(SYNC_KEY);
    }
  },
  getPreferences: getNoticePreferences,
  savePreferences: saveNoticePreferences,
};

/**
 * Registers this phone when its installation fingerprint changed, then ensures the push channel
 * is enabled for this worker in the active farm without repeating unchanged registration calls.
 */
export async function registerThisPhone(device: Device, farmId: string, userId?: string) {
  await syncPushRegistration({ userId, farmId, device }, syncDeps);
}

/** Best effort on sign-out, while the session still holds: the server stops pushing to this phone. */
export const revokeThisPhone = () => revokeSyncedRegistration(syncDeps);

/** Forces rebinding the stored installation on the next sign-in after remote session revocation. */
export const clearPushRegistrationSyncState = () => clearSyncedRegistrationState(syncDeps);
