import type { ApiResponse, ApiUser, AuthResponse } from '../types/api';
import {
  fetchWithAuth,
  getClientHeaders,
  getStoredRefreshToken,
  parseJsonResponse,
} from './apiClient';

const API_BASE_URL = import.meta.env.VITE_API_URL || '/api/v1';

/** A failed Core API call: HTTP status plus the stable `code` from ApiResponse (never branch on `message`). */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string, message: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
  }
}

const unwrap = async <T>(response: Response): Promise<T> => {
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
    );
  }
  return body.data;
};

export const loginWithPassword = async (
  usernameOrEmail: string,
  password: string,
): Promise<AuthResponse> => {
  const response = await fetch(`${API_BASE_URL}/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...getClientHeaders() },
    body: JSON.stringify({ usernameOrEmail, password }),
  });
  return unwrap<AuthResponse>(response);
};

export const fetchCurrentUser = async (): Promise<ApiUser> =>
  unwrap<ApiUser>(await fetchWithAuth('/auth/me'));

/** Revokes the stored refresh token. Failures are ignored: the local session is cleared regardless. */
export const logoutSession = async (): Promise<void> => {
  const refreshToken = getStoredRefreshToken();
  if (!refreshToken) return;
  try {
    await fetchWithAuth('/auth/logout', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
    });
  } catch {
    // Network failure on logout must not keep the user signed in locally.
  }
};
