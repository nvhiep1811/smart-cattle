import { Platform } from 'react-native';
import * as SecureStore from 'expo-secure-store';

export const TOKEN_KEY = 'smartcattle_access_token';
export const REFRESH_TOKEN_KEY = 'smartcattle_refresh_token';

const memoryStorageFallback = new Map<string, string>();

export const getStorageItem = async (key: string): Promise<string | null> => {
  if (Platform.OS !== 'web') {
    return await SecureStore.getItemAsync(key);
  }
  if (typeof localStorage !== 'undefined') {
    return localStorage.getItem(key);
  }
  return memoryStorageFallback.get(key) ?? null;
};

export const setStorageItem = async (key: string, value: string): Promise<void> => {
  if (Platform.OS !== 'web') {
    await SecureStore.setItemAsync(key, value);
  } else if (typeof localStorage !== 'undefined') {
    localStorage.setItem(key, value);
  } else {
    memoryStorageFallback.set(key, value);
  }
};

export const removeStorageItem = async (key: string): Promise<void> => {
  if (Platform.OS !== 'web') {
    await SecureStore.deleteItemAsync(key);
  } else if (typeof localStorage !== 'undefined') {
    localStorage.removeItem(key);
  } else {
    memoryStorageFallback.delete(key);
  }
};

export const getStoredToken = async (): Promise<string | null> => getStorageItem(TOKEN_KEY);
export const getStoredRefreshToken = async (): Promise<string | null> =>
  getStorageItem(REFRESH_TOKEN_KEY);

export const setAuthSession = async (token: string, refreshToken?: string) => {
  await setStorageItem(TOKEN_KEY, token);
  if (refreshToken) {
    await setStorageItem(REFRESH_TOKEN_KEY, refreshToken);
  }
};

export const clearAuthSession = async () => {
  await removeStorageItem(TOKEN_KEY);
  await removeStorageItem(REFRESH_TOKEN_KEY);
};
