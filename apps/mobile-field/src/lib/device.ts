import * as Application from 'expo-application';
import * as Crypto from 'expo-crypto';
import { Platform } from 'react-native';
import { getStorageItem, setStorageItem } from '@/lib/auth/token-storage';

const INSTALLATION_KEY = 'smartcattle_installation_id';

/** One UUID per install; the server maps it to a sync device per membership. */
export async function getInstallationId(): Promise<string> {
  const stored = await getStorageItem(INSTALLATION_KEY);
  if (stored) return stored;
  return rotateInstallationId();
}

/** Issues a fresh installation binding UUID (required by server after a remote sign-out revokes the old binding). */
export async function rotateInstallationId(): Promise<string> {
  const id = Crypto.randomUUID();
  await setStorageItem(INSTALLATION_KEY, id);
  return id;
}

export const platform = Platform.OS === 'ios' ? 'IOS' : 'ANDROID';

export const appVersion = Application.nativeApplicationVersion ?? '1.0.0';
