import * as Crypto from 'expo-crypto';
import { getNoticePreferences, saveNoticePreferences } from '@/api/notifications.api';
import * as pushApi from '@/api/push.api';
import { getStorageItem, setStorageItem } from '@/lib/auth/token-storage';
import {
  ensureRegistered,
  revokeInstallation,
  withPush,
  type Deps,
  type Device,
  type Saved,
} from './pushInstallation';

const KEY = 'smartcattle_push_installation';

/** This phone's installation in SecureStore, and the server calls, for pushInstallation. */
const deps: Deps = {
  load: async () => {
    const raw = await getStorageItem(KEY);
    return raw ? (JSON.parse(raw) as Saved) : null;
  },
  save: (saved) => setStorageItem(KEY, JSON.stringify(saved)),
  newId: () => Crypto.randomUUID(),
  register: pushApi.registerInstallation,
  read: pushApi.readInstallation,
  rotate: pushApi.rotateInstallationSecret,
  revoke: pushApi.revokeInstallation,
};

/** Registers this phone, then turns the push channel on for the worker in this farm (their yes on the phone). */
export async function registerThisPhone(device: Device, farmId: string) {
  await ensureRegistered(device, deps);
  const on = withPush(await getNoticePreferences(farmId));
  if (on) await saveNoticePreferences(farmId, on);
}

/** Best effort on sign-out, while the session still holds: the server stops pushing to this phone. */
export const revokeThisPhone = () => revokeInstallation(deps);
