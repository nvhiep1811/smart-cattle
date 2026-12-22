import { Platform } from 'react-native';
import * as SecureStore from 'expo-secure-store';

export const TOKEN_KEY = 'smartcattle_access_token';
export const REFRESH_TOKEN_KEY = 'smartcattle_refresh_token';

const memoryStorageFallback = new Map<string, string>();
// Sign-in and sign-out change the owner. Rotating credentials does not.
let sessionGeneration = 0;
export const currentSessionGeneration = () => sessionGeneration;
/** In-memory mirrors avoid hitting native Keychain/Keystore IPC on every parallel API call. */
let tokenCache: { loaded: boolean; value: string | null } = { loaded: false, value: null };
let refreshCache: { loaded: boolean; value: string | null } = { loaded: false, value: null };

export const getStorageItem = async (key: string): Promise<string | null> => {
  if (Platform.OS !== 'web') {
    try {
      return await SecureStore.getItemAsync(key);
    } catch {
      return null;
    }
  }
  if (typeof localStorage !== 'undefined') {
    return localStorage.getItem(key);
  }
  return memoryStorageFallback.get(key) ?? null;
};

export const setStorageItem = async (key: string, value: string): Promise<void> => {
  if (key === TOKEN_KEY) tokenCache = { loaded: true, value };
  if (key === REFRESH_TOKEN_KEY) refreshCache = { loaded: true, value };
  if (Platform.OS !== 'web') {
    try {
      await SecureStore.setItemAsync(key, value);
    } catch {
      // Keep in-memory token active for the current session if Android Keystore refuses writes.
    }
  } else if (typeof localStorage !== 'undefined') {
    localStorage.setItem(key, value);
  } else {
    memoryStorageFallback.set(key, value);
  }
};

export const removeStorageItem = async (key: string): Promise<void> => {
  if (key === TOKEN_KEY) tokenCache = { loaded: true, value: null };
  if (key === REFRESH_TOKEN_KEY) refreshCache = { loaded: true, value: null };
  if (Platform.OS !== 'web') {
    await SecureStore.deleteItemAsync(key).catch(() => undefined);
  } else if (typeof localStorage !== 'undefined') {
    localStorage.removeItem(key);
  } else {
    memoryStorageFallback.delete(key);
  }
};

export const getStoredToken = async (): Promise<string | null> => {
  if (tokenCache.loaded) return tokenCache.value;
  const value = await getStorageItem(TOKEN_KEY);
  if (tokenCache.loaded) return tokenCache.value;
  tokenCache = { loaded: true, value };
  return value;
};

export const getStoredRefreshToken = async (): Promise<string | null> => {
  if (refreshCache.loaded) return refreshCache.value;
  const value = await getStorageItem(REFRESH_TOKEN_KEY);
  if (refreshCache.loaded) return refreshCache.value;
  refreshCache = { loaded: true, value };
  return value;
};

export const setAuthSession = async (token: string, refreshToken?: string, rotation?: number) => {
  if (rotation !== undefined && rotation !== sessionGeneration) return;
  if (rotation === undefined) sessionGeneration++;
  const generation = sessionGeneration;
  tokenCache = { loaded: true, value: token };
  refreshCache = { loaded: true, value: refreshToken ?? null };
  await setStorageItem(TOKEN_KEY, token);
  if (generation !== sessionGeneration) return;
  if (refreshToken) {
    await setStorageItem(REFRESH_TOKEN_KEY, refreshToken);
  } else await removeStorageItem(REFRESH_TOKEN_KEY);
};

export const clearAuthSession = async () => {
  const generation = ++sessionGeneration;
  tokenCache = { loaded: true, value: null };
  refreshCache = { loaded: true, value: null };
  await removeStorageItem(TOKEN_KEY);
  if (generation === sessionGeneration) await removeStorageItem(REFRESH_TOKEN_KEY);
};
