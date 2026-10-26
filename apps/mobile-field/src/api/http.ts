import { API_URL } from '../lib/config.ts';
import { fetchWithAuth, parseJsonResponse } from './apiClient';
import { ApiError, SessionEndedError } from './errors';

export { ApiError, SessionEndedError };

type Options = {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  query?: Record<string, string | number | undefined>;
  farmId?: string;
  /** Endpoints under /auth that take no bearer token. */
  anonymous?: boolean;
  /** Multipart upload (photos); fetch sets the boundary header itself. */
  form?: FormData;
  /** Raw bytes (attachment PUT): sent as-is with this content type, never JSON or multipart. */
  raw?: { body: Blob; contentType: string };
  /** Extra headers such as Idempotency-Key. */
  headers?: Record<string, string>;
};

let onSessionEnded: (() => void) | null = null;

/** The session provider registers here so a refused refresh signs the app out everywhere. */
export function setSessionEndedHandler(handler: (() => void) | null) {
  onSessionEnded = handler;
}

export async function api<T>(
  path: string,
  { method = 'GET', body, query, farmId, anonymous, form, raw, headers: extra }: Options = {},
): Promise<T> {
  const qs = query
    ? '?' +
      Object.entries(query)
        .filter(([, v]) => v !== undefined)
        .map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`)
        .join('&')
    : '';
  const headers: Record<string, string> = { Accept: 'application/json', ...extra };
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
    throw new ApiError(0, 'NETWORK', 'Không kết nối được máy chủ. Kiểm tra mạng rồi thử lại.');
  }

  const json = res.status === 204 ? null : await parseJsonResponse(res).catch(() => null);
  if (!res.ok) {
    throw new ApiError(res.status, json?.code, json?.message ?? `HTTP ${res.status}`);
  }
  return (json?.data ?? null) as T;
}
