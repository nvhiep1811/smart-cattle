/**
 * Enterprise Unified HTTP API Client for SmartCattle Mobile Field
 * Merges authentication interceptor, silent token refresh, query serialization,
 * multipart/raw payload dispatching, and centralized error handling.
 */

import { acceptLanguage, i18n, matchLocale } from '@smartcattle/i18n';
import { API_URL } from '@/config';
import {
  clearAuthSession,
  getStoredRefreshToken,
  getStoredToken,
  setAuthSession,
} from '@/lib/auth/token-storage';
import { ApiError, SessionEndedError } from './errors';

export { ApiError, SessionEndedError };

export type RequestOptions = {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  query?: Record<string, string | number | undefined>;
  farmId?: string;
  /** Endpoints under /auth that take no bearer token. */
  anonymous?: boolean;
  /** Multipart upload (photos); fetch sets the boundary header itself. */
  form?: FormData;
  /** Raw bytes (attachment PUT): sent as-is with this content type, never JSON or multipart. */
  /** Bytes, not a Blob: Expo's native fetch replaces Content-Type with a Blob's own type. */
  raw?: { body: ArrayBuffer; contentType: string };
  /** Extra headers such as Idempotency-Key. */
  headers?: Record<string, string>;
};

let onSessionEnded: (() => void) | null = null;

/** The session provider registers here so a refused refresh signs the app out everywhere. */
export function setSessionEndedHandler(handler: (() => void) | null) {
  onSessionEnded = handler;
}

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
  const response = await fetch(fullUrl, { ...options, headers });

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
    } catch (refreshErr: unknown) {
      isRefreshing = false;
      processQueue(refreshErr instanceof Error ? refreshErr : new Error(String(refreshErr)));
      await clearAuthSession();
      throw new Error('Session expired. Please log in again.');
    }
  }

  return response;
};

/**
 * Standard API call helper for all domain modules.
 */
export async function api<T>(
  path: string,
  {
    method = 'GET',
    body,
    query,
    farmId,
    anonymous,
    form,
    raw,
    headers: extra,
  }: RequestOptions = {},
): Promise<T> {
  const qs = query
    ? '?' +
      Object.entries(query)
        .filter(([, v]) => v !== undefined)
        .map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`)
        .join('&')
    : '';

  const headers: Record<string, string> = {
    Accept: 'application/json',
    // Server-made text (emails, catalogues) follows the person's chosen language.
    'Accept-Language': acceptLanguage(matchLocale(i18n.locale) ?? 'vi'),
    ...extra,
  };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (raw) headers['Content-Type'] = raw.contentType;
  if (farmId) headers['X-Farm-Id'] = farmId;

  const init: RequestInit = {
    method,
    headers,
    body: raw?.body ?? form ?? (body === undefined ? undefined : JSON.stringify(body)),
  };

  let res: Response;
  try {
    res = anonymous
      ? await fetch(`${API_URL}${path}${qs}`, init)
      : await fetchWithAuth(API_URL, `${path}${qs}`, init);
  } catch (err) {
    if (err instanceof Error && err.message.startsWith('Session expired')) {
      onSessionEnded?.();
      throw new SessionEndedError(err.message);
    }
    throw new ApiError(0, 'NETWORK', err instanceof Error ? err.message : 'fetch failed');
  }

  const json = res.status === 204 ? null : await parseJsonResponse(res).catch(() => null);
  if (!res.ok) {
    throw new ApiError(res.status, json?.code, json?.message ?? `HTTP ${res.status}`);
  }
  return (json?.data ?? null) as T;
}
