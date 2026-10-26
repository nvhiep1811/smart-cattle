/**
 * Enterprise SmartCattle Mobile Field API Client with Silent Refresh Interceptor
 * Features:
 * - Expo SecureStore & Cross-Platform Token Management
 * - Silent Token Auto-Refresh on 401 Unauthorized
 * - Mutex Lock & Queueing to prevent concurrent duplicate refresh calls
 */

import { Platform } from 'react-native';
import * as SecureStore from 'expo-secure-store';

const TOKEN_KEY = 'smartcattle_access_token';
const REFRESH_TOKEN_KEY = 'smartcattle_refresh_token';

let isRefreshing = false;
let failedQueue: {
  resolve: (value?: unknown) => void;
  reject: (reason?: unknown) => void;
}[] = [];

const processQueue = (error: Error | null) => {
  failedQueue.forEach((promise) => {
    if (error) {
      promise.reject(error);
    } else {
      promise.resolve();
    }
  });
  failedQueue = [];
};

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

export const parseJsonResponse = async (res: Response) => {
  const text = await res.text();
  if (!text || text.trim() === '') {
    throw new Error(`Server returned empty response (HTTP ${res.status}).`);
  }
  try {
    return JSON.parse(text);
  } catch {
    throw new Error(`Server response is not valid JSON (HTTP ${res.status}).`);
  }
};

const refreshAuthTokens = async (serverUrl: string): Promise<string> => {
  const refreshToken = await getStoredRefreshToken();
  if (!refreshToken) {
    throw new Error('No refresh token available');
  }

  const refreshEndpoint = serverUrl.endsWith('/auth')
    ? `${serverUrl}/refresh`
    : `${serverUrl}/auth/refresh`;
  const response = await fetch(refreshEndpoint, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ refreshToken }),
  });

  const data = await parseJsonResponse(response);
  if (!response.ok || !data.success) {
    throw new Error(data.message || 'Refresh token expired');
  }

  const newToken = data.data.token;
  const newRefreshToken = data.data.refreshToken;
  await setAuthSession(newToken, newRefreshToken);
  return newToken;
};

export const fetchWithAuth = async (
  serverUrl: string,
  endpoint: string,
  options: RequestInit = {},
): Promise<Response> => {
  const token = await getStoredToken();
  const headers: Record<string, string> = {
    ...(options.headers as Record<string, string>),
  };

  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }

  const fullUrl = endpoint.startsWith('http')
    ? endpoint
    : `${serverUrl}${endpoint.startsWith('/') ? '' : '/'}${endpoint}`;
  let response = await fetch(fullUrl, { ...options, headers });

  if (response.status === 401 && (await getStoredRefreshToken())) {
    if (isRefreshing) {
      return new Promise((resolve, reject) => {
        failedQueue.push({ resolve, reject });
      }).then(async () => {
        const updatedToken = await getStoredToken();
        headers['Authorization'] = `Bearer ${updatedToken}`;
        return fetch(fullUrl, { ...options, headers });
      });
    }

    isRefreshing = true;

    try {
      const newToken = await refreshAuthTokens(serverUrl);
      isRefreshing = false;
      processQueue(null);

      headers['Authorization'] = `Bearer ${newToken}`;
      return await fetch(fullUrl, { ...options, headers });
    } catch (refreshErr: any) {
      isRefreshing = false;
      processQueue(refreshErr);
      await clearAuthSession();
      throw new Error('Session expired. Please log in again.');
    }
  }

  return response;
};
