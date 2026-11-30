import type { ApiResponse } from '@/types/api';
import { fetchWithAuth, getClientHeaders, parseJsonResponse } from './apiClient';
import { errorMessage } from '@smartcattle/i18n';
import { acceptLanguageHeader } from '@/i18n';

/**
 * A failed Core API call: HTTP status plus the stable `code` from ApiResponse (never branch on `message`).
 * `message` is the person-facing text for the code in the current language; the server's English developer
 * text stays in `serverMessage` for logs.
 */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly serverMessage: string;
  /** What the server sent along with the error (a time clash names the work it clashes with). */
  readonly data: unknown;

  constructor(status: number, code: string, serverMessage: string, data?: unknown) {
    super(errorMessage(code, status));
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.serverMessage = serverMessage;
    this.data = data ?? null;
  }
}

type Query = Record<string, string | number | boolean | undefined | null>;

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  query?: Query;
  body?: unknown;
  /** Farm scope for tenant endpoints; selects the farm, never grants access. */
  farmId?: string;
  /** Required by the contract on retryable commands; reuse the same key when retrying. */
  idempotencyKey?: string;
  /** Skip the bearer token (public endpoints such as /auth/login). */
  anonymous?: boolean;
  /** Session-issuing or session-ending endpoint: attaches same-origin credentials and X-Auth-Transport in cookie mode. */
  cookieSession?: boolean;
  /** Remember-me preference sent via X-Auth-Remember in cookie mode (defaults to true). */
  remember?: boolean;
  signal?: AbortSignal;
}

const buildPath = (path: string, query?: Query) => {
  if (!query) return path;
  const params = new URLSearchParams();
  Object.entries(query).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '') params.set(key, String(value));
  });
  const qs = params.toString();
  return qs ? `${path}?${qs}` : path;
};

/** Unwraps ApiResponse<T>, throwing ApiError for HTTP errors and `success: false` bodies. */
export const unwrapResponse = async <T>(response: Response): Promise<T> => {
  let body: ApiResponse<T> | undefined;
  try {
    body = (await parseJsonResponse(response)) as ApiResponse<T>;
  } catch {
    body = undefined;
  }
  if (!response.ok || !body || !body.success) {
    throw new ApiError(
      response.status,
      body?.code ?? 'UNKNOWN_ERROR',
      body?.message ?? response.statusText,
      body?.data,
    );
  }
  return body.data;
};

import { getApiBaseUrl } from '../config/apiBase';
import {
  buildAuthTransportHeaders,
  resolveAnonymousCredentials,
} from '../config/cookieTransport';
import { isCookieTransport } from '../config/runtime';

/** The single entry point every feature uses to call Core API (`/api/v1`, relative, so it works on any host). */
export const apiRequest = async <T>(path: string, options: RequestOptions = {}): Promise<T> => {
  const headers: Record<string, string> = {};
  if (options.body !== undefined) headers['Content-Type'] = 'application/json';
  if (options.farmId) headers['X-Farm-Id'] = options.farmId;
  if (options.idempotencyKey) headers['Idempotency-Key'] = options.idempotencyKey;
  headers['Accept-Language'] = acceptLanguageHeader();

  const init: RequestInit = {
    method: options.method ?? 'GET',
    headers,
    body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
    signal: options.signal,
  };
  const url = buildPath(path, options.query);
  const cookieMode = isCookieTransport();
  const useCookieSession = Boolean(options.cookieSession && cookieMode);
  const response = options.anonymous
    ? await fetch(`${getApiBaseUrl()}${url}`, {
        ...init,
        credentials: resolveAnonymousCredentials(Boolean(options.cookieSession), cookieMode),
        headers: {
          ...headers,
          ...getClientHeaders(),
          ...(useCookieSession ? buildAuthTransportHeaders(true, options.remember) : {}),
        },
      })
    : await fetchWithAuth(url, init);
  return unwrapResponse<T>(response);
};

/** Paginated list shape shared by every Core list endpoint (`data.items` + `data.page`). */
export interface PageResponse<T> {
  items: T[];
  page: { page: number; size: number; totalElements: number; totalPages: number };
}

export const newIdempotencyKey = () => crypto.randomUUID();
