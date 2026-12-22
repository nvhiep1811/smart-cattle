/**
 * Enterprise Unified HTTP API Client for SmartCattle Mobile Field
 * Merges authentication interceptor, silent token refresh, query serialization,
 * multipart/raw payload dispatching, and centralized error handling.
 */

import { acceptLanguage, i18n, matchLocale } from '@smartcattle/i18n';
import { API_URL } from '@/config';
import {
  clearAuthSession,
  currentSessionGeneration,
  getStoredRefreshToken,
  getStoredToken,
  setAuthSession,
} from '@/lib/auth/token-storage';
import { ApiError, SessionEndedError } from './errors';

export { ApiError, SessionEndedError };

export type RequestOptions = {
  timeoutMs?: number;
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

let onFarmForbidden: ((farmId: string, errorCode?: string) => void) | null = null;

/**
 * A farm call answered 403: either the owner signed this device out remotely (`FARM_REAUTHENTICATION_REQUIRED`)
 * or disabled/offboarded this worker in the farm (the global account may still refresh).
 * The session provider registers here to sign out immediately or re-check membership.
 */
export function setFarmForbiddenHandler(
  handler: ((farmId: string, errorCode?: string) => void) | null,
) {
  onFarmForbidden = handler;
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

let pendingRefresh: { generation: number; result: Promise<string> } | undefined;

const checkSession = (generation: number) => {
  if (generation !== currentSessionGeneration()) throw new SessionEndedError();
};

/**
 * The refresh got no real answer (no signal, the server down or busy): the session is kept and the call fails as
 * offline, to be tried again later. Only the server refusing the refresh token ends the session.
 */
const DEFAULT_TIMEOUT_MS = 8_000;
const UPLOAD_TIMEOUT_MS = 45_000;
const REFRESH_TIMEOUT_MS = 6_000;

/** Wraps fetch with an AbortController deadline so rural 3G/4G packet drops never hang indefinitely. */
const fetchWithTimeout = async (
  input: string,
  init: RequestInit = {},
  timeoutMs = DEFAULT_TIMEOUT_MS,
): Promise<Response> => {
  if (init.signal) return fetch(input, init);
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(input, { ...init, signal: controller.signal });
  } finally {
    clearTimeout(timer);
  }
};

class RefreshUnanswered extends Error {}

const refreshAuthTokens = async (serverUrl: string, generation: number): Promise<string> => {
  const refreshToken = await getStoredRefreshToken();
  checkSession(generation);
  if (!refreshToken) {
    throw new Error('No refresh token available');
  }

  const refreshEndpoint = serverUrl.endsWith('/auth')
    ? `${serverUrl}/refresh`
    : `${serverUrl}/auth/refresh`;
  let response: Response;
  try {
    response = await fetchWithTimeout(
      refreshEndpoint,
      {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ refreshToken }),
      },
      REFRESH_TIMEOUT_MS,
    );
  } catch (err) {
    throw new RefreshUnanswered(err instanceof Error ? err.message : 'fetch failed');
  }
  if (response.status === 408 || response.status === 429 || response.status >= 500) {
    throw new RefreshUnanswered(`Refresh not answered (HTTP ${response.status}).`);
  }

  const data = await parseJsonResponse(response).catch(() => null);
  if (!response.ok) {
    throw new Error(data?.message || 'Refresh token expired');
  }
  if (!data?.success || !data.data?.token || !data.data?.refreshToken) {
    throw new RefreshUnanswered(`Refresh answer unreadable (HTTP ${response.status}).`);
  }

  const newToken = data.data.token;
  const newRefreshToken = data.data.refreshToken;
  await setAuthSession(newToken, newRefreshToken, generation);
  checkSession(generation);
  return newToken;
};

function refreshOnce(serverUrl: string, generation: number) {
  checkSession(generation);
  if (pendingRefresh?.generation === generation) return pendingRefresh.result;
  const result = refreshAuthTokens(serverUrl, generation)
    .catch(async (error: unknown) => {
      checkSession(generation);
      if (error instanceof RefreshUnanswered) throw new ApiError(0, 'NETWORK', error.message);
      const clearing = clearAuthSession();
      const signedOut = currentSessionGeneration();
      await clearing;
      if (signedOut === currentSessionGeneration()) onSessionEnded?.();
      throw new SessionEndedError('Session expired. Please log in again.');
    })
    .finally(() => {
      if (pendingRefresh?.generation === generation) pendingRefresh = undefined;
    });
  pendingRefresh = { generation, result };
  return result;
}

export const fetchWithAuth = async (
  serverUrl: string,
  endpoint: string,
  options: RequestInit = {},
  timeoutMs = DEFAULT_TIMEOUT_MS,
): Promise<Response> => {
  const generation = currentSessionGeneration();
  const token = await getStoredToken();
  checkSession(generation);
  const headers: Record<string, string> = {
    ...(options.headers as Record<string, string>),
  };

  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }

  const fullUrl = endpoint.startsWith('http')
    ? endpoint
    : `${serverUrl}${endpoint.startsWith('/') ? '' : '/'}${endpoint}`;
  const response = await fetchWithTimeout(fullUrl, { ...options, headers }, timeoutMs);

  checkSession(generation);
  if (response.status === 401 && (await getStoredRefreshToken())) {
    const latest = await getStoredToken();
    checkSession(generation);
    const newToken = latest && latest !== token ? latest : await refreshOnce(serverUrl, generation);
    checkSession(generation);
    // Sent again with the new token; losing the signal here is an offline call, not the end of the session.
    headers['Authorization'] = `Bearer ${newToken}`;
    return fetchWithTimeout(fullUrl, { ...options, headers }, timeoutMs);
  }

  return response;
};

/** When the access token expires (ms), from its own payload; null when it cannot be read. */
const tokenExpiresAt = (token: string): number | null => {
  try {
    const part = token.split('.')[1] ?? '';
    const b64 = part.replace(/-/g, '+').replace(/_/g, '/');
    const json = JSON.parse(atob(b64.padEnd(Math.ceil(b64.length / 4) * 4, '=')));
    return typeof json.exp === 'number' ? json.exp * 1000 : null;
  } catch {
    return null;
  }
};

/**
 * Before work kept offline is sent: a session whose access token has expired (or will within 30 s, or cannot be read)
 * is renewed first, so the queue goes out under a fresh session. Shares the one refresh in flight with fetchWithAuth.
 * No answer → throws an offline ApiError (status 0) and the session stays; the server refusing the refresh token
 * ends the session (the queue is kept for the same person).
 */
export async function ensureFreshSession(serverUrl: string = API_URL): Promise<void> {
  const generation = currentSessionGeneration();
  const token = await getStoredToken();
  if (!token || !(await getStoredRefreshToken())) return;
  checkSession(generation);
  const expiresAt = tokenExpiresAt(token);
  if (expiresAt !== null && expiresAt - Date.now() > 30_000) return;
  await refreshOnce(serverUrl, generation);
  checkSession(generation);
}

/**
 * Standard API call helper for all domain modules.
 */
export async function api<T>(
  path: string,
  {
    method = 'GET',
    timeoutMs: requestTimeout,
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
    // The phone's clock as this is sent: the server measures its skew to correct the times the app reports (a hand-in
    // kept with no signal, a photo's taken time), never trusting the phone's clock as is.
    'X-Device-Time': new Date().toISOString(),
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

  const timeoutMs = requestTimeout ?? (form || raw ? UPLOAD_TIMEOUT_MS : DEFAULT_TIMEOUT_MS);

  const generation = currentSessionGeneration();
  let res: Response;
  try {
    res = anonymous
      ? await fetchWithTimeout(`${API_URL}${path}${qs}`, init, timeoutMs)
      : await fetchWithAuth(API_URL, `${path}${qs}`, init, timeoutMs);
  } catch (err) {
    if (err instanceof SessionEndedError || err instanceof ApiError) throw err;
    throw new ApiError(0, 'NETWORK', err instanceof Error ? err.message : 'fetch failed');
  }

  const json = res.status === 204 ? null : await parseJsonResponse(res).catch(() => null);
  if (!anonymous) checkSession(generation);
  if (!res.ok) {
    const errorCode = typeof json?.code === 'string' ? json.code : undefined;
    const effectiveFarmId = farmId ?? extra?.['X-Farm-Id'];
    if (res.status === 403 && (effectiveFarmId || errorCode === 'FARM_REAUTHENTICATION_REQUIRED')) {
      onFarmForbidden?.(effectiveFarmId ?? '', errorCode);
    }
    throw new ApiError(
      res.status,
      errorCode,
      json?.message ?? `HTTP ${res.status}`,
      json?.data,
      path.startsWith('/agent/') ? res.headers.get('X-Agent-Reference') : null,
    );
  }
  return (json?.data ?? null) as T;
}
