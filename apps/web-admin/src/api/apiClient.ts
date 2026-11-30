/**
 * Enterprise SmartCattle API Client with Silent Refresh Interceptor
 * Features:
 * - Automatic Authorization Header (bearer mode) or same-origin HttpOnly Cookie transport (cookie mode)
 * - Silent Token Auto-Refresh on 401 Unauthorized
 * - In-tab Queueing + cross-tab Web Lock to prevent concurrent duplicate refresh rotations
 * - Automatic Session Expired redirect trigger
 */

import { getApiBaseUrl } from '../config/apiBase';
import { buildAuthTransportHeaders, wasRecentlyRefreshed } from '../config/cookieTransport';
import { isCookieTransport } from '../config/runtime';

export const TOKEN_KEY = 'sc_token';
const REFRESH_TOKEN_KEY = 'sc_refresh_token';
/** Non-secret user ID hint for cookie mode: avoids redundant /auth/me calls and syncs tabs. */
export const SESSION_HINT_KEY = 'sc_session_hint';
const REFRESH_STAMP_KEY = 'sc_refresh_at';
const REFRESH_LOCK_NAME = 'sc_auth_refresh';

// Concurrency Control Flags & Queue
let isRefreshing = false;
let failedQueue: Array<{
  resolve: (value?: unknown) => void;
  reject: (reason?: unknown) => void;
}> = [];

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

// A remembered session lives in localStorage; otherwise in sessionStorage (cleared when the tab closes).
const sessionStore = (): Storage =>
  localStorage.getItem(TOKEN_KEY) !== null || localStorage.getItem(SESSION_HINT_KEY) !== null
    ? localStorage
    : sessionStorage;

export const getStoredToken = (): string | null =>
  localStorage.getItem(TOKEN_KEY) ?? sessionStorage.getItem(TOKEN_KEY);

export const getStoredRefreshToken = (): string | null =>
  localStorage.getItem(REFRESH_TOKEN_KEY) ?? sessionStorage.getItem(REFRESH_TOKEN_KEY);

export const getSessionHint = (): string | null =>
  localStorage.getItem(SESSION_HINT_KEY) ?? sessionStorage.getItem(SESSION_HINT_KEY);

export const hasSessionMarker = (): boolean =>
  isCookieTransport() ? Boolean(getSessionHint()) : Boolean(getStoredToken());

export const setSessionHint = (userId: string, remember?: boolean) => {
  const store = remember === undefined ? sessionStore() : remember ? localStorage : sessionStorage;
  clearAuthSession();
  store.setItem(SESSION_HINT_KEY, userId);
};

export const setAuthSession = (token: string, refreshToken?: string, remember?: boolean) => {
  const store = remember === undefined ? sessionStore() : remember ? localStorage : sessionStorage;
  clearAuthSession();
  store.setItem(TOKEN_KEY, token);
  if (refreshToken) {
    store.setItem(REFRESH_TOKEN_KEY, refreshToken);
  }
};

export const clearAuthSession = () => {
  [localStorage, sessionStorage].forEach((store) => {
    store.removeItem(TOKEN_KEY);
    store.removeItem(REFRESH_TOKEN_KEY);
    store.removeItem(SESSION_HINT_KEY);
  });
};

export const getClientHeaders = (): Record<string, string> => ({
  'X-Client-Host': window.location.hostname,
  'X-Client-Origin': window.location.origin,
});

const readRefreshStamp = (): number | null => {
  try {
    const raw = localStorage.getItem(REFRESH_STAMP_KEY);
    if (!raw) return null;
    const parsed = Number(raw);
    return Number.isFinite(parsed) ? parsed : null;
  } catch {
    return null;
  }
};

const writeRefreshStamp = (timestamp: number) => {
  try {
    localStorage.setItem(REFRESH_STAMP_KEY, String(timestamp));
  } catch {
    // Private mode: storage unavailable.
  }
};

const withCrossTabRefreshLock = async <T>(work: () => Promise<T>): Promise<T> => {
  const locks = typeof navigator !== 'undefined' ? navigator.locks : undefined;
  if (locks && typeof locks.request === 'function') {
    return locks.request(REFRESH_LOCK_NAME, work);
  }
  return work();
};

/**
 * Universal JSON Response Parser
 */
export const parseJsonResponse = async (res: Response) => {
  const text = await res.text();
  if (!text || text.trim() === '') {
    throw new Error(
      `Server returned empty response (HTTP ${res.status} ${res.statusText || 'Error'}). Please check backend services.`,
    );
  }
  try {
    return JSON.parse(text);
  } catch {
    throw new Error(
      `Server response is not valid JSON (HTTP ${res.status}): ${text.substring(0, 100)}`,
    );
  }
};

/**
 * Silent Token Refresh Invoker (supports both Bearer rotation and same-origin Cookie rotation).
 */
const refreshAuthTokens = async (triggerTimeMs: number): Promise<string | null> => {
  const baseUrl = getApiBaseUrl();

  if (isCookieTransport()) {
    return withCrossTabRefreshLock(async () => {
      const lastStamp = readRefreshStamp();
      // If a sibling tab rotated the refresh cookie while we waited for the lock, retry with the fresh cookie directly.
      if (
        lastStamp !== null &&
        lastStamp >= triggerTimeMs - 500 &&
        wasRecentlyRefreshed(lastStamp, Date.now(), 3_000)
      ) {
        return null;
      }

      const response = await fetch(`${baseUrl}/auth/refresh`, {
        method: 'POST',
        credentials: 'same-origin',
        headers: {
          ...getClientHeaders(),
          ...buildAuthTransportHeaders(true),
        },
      });

      const data = await parseJsonResponse(response);
      if (!response.ok || !data.success) {
        throw new Error(data.message || 'Refresh token expired');
      }

      writeRefreshStamp(Date.now());
      return null;
    });
  }

  const refreshToken = getStoredRefreshToken();
  if (!refreshToken) {
    throw new Error('No refresh token available');
  }

  const response = await fetch(`${baseUrl}/auth/refresh`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...getClientHeaders(),
    },
    body: JSON.stringify({ refreshToken }),
  });

  const data = await parseJsonResponse(response);
  if (!response.ok || !data.success) {
    throw new Error(data.message || 'Refresh token expired');
  }

  const newToken = data.data.token as string;
  const newRefreshToken = data.data.refreshToken as string | undefined;
  setAuthSession(newToken, newRefreshToken);
  return newToken;
};

/**
 * Core Authenticated Fetch Method with Interceptor & Retry Queue
 */
export const fetchWithAuth = async (
  endpoint: string,
  options: RequestInit = {},
): Promise<Response> => {
  const cookieMode = isCookieTransport();
  const baseUrl = getApiBaseUrl();
  const headers: Record<string, string> = {
    ...getClientHeaders(),
    ...buildAuthTransportHeaders(cookieMode),
    ...(options.headers as Record<string, string>),
  };

  if (!cookieMode) {
    const token = getStoredToken();
    if (token) {
      headers['Authorization'] = `Bearer ${token}`;
    }
  }

  const requestInit: RequestInit = {
    ...options,
    headers,
    ...(cookieMode ? { credentials: 'same-origin' as const } : {}),
  };

  const url = endpoint.startsWith('http') ? endpoint : `${baseUrl}${endpoint}`;
  const response = await fetch(url, requestInit);

  const canRefresh = cookieMode ? hasSessionMarker() : Boolean(getStoredRefreshToken());
  if (response.status === 401 && canRefresh) {
    const failedAt = Date.now();
    if (isRefreshing) {
      return new Promise((resolve, reject) => {
        failedQueue.push({ resolve, reject });
      }).then(() => {
        if (!cookieMode) {
          const updatedToken = getStoredToken();
          if (updatedToken) headers['Authorization'] = `Bearer ${updatedToken}`;
        }
        return fetch(url, { ...requestInit, headers });
      });
    }

    isRefreshing = true;

    try {
      const newToken = await refreshAuthTokens(failedAt);
      isRefreshing = false;
      processQueue(null);

      if (!cookieMode && newToken) {
        headers['Authorization'] = `Bearer ${newToken}`;
      }
      return await fetch(url, { ...requestInit, headers });
    } catch (refreshErr: unknown) {
      isRefreshing = false;
      const errorObj = refreshErr instanceof Error ? refreshErr : new Error(String(refreshErr));
      processQueue(errorObj);
      clearAuthSession();
      window.dispatchEvent(new Event('auth:session_expired'));
      throw new Error('Session expired. Please log in again.', { cause: refreshErr });
    }
  }

  return response;
};
