import type { ApiUser, AuthResponse } from '@/types/api';
import { getStoredRefreshToken } from './apiClient';
import { apiRequest } from './http';

export const loginWithPassword = (usernameOrEmail: string, password: string) =>
  apiRequest<AuthResponse>('/auth/login', {
    method: 'POST',
    body: { usernameOrEmail, password },
    anonymous: true,
  });

export const fetchCurrentUser = () => apiRequest<ApiUser>('/auth/me');

/** Revokes the stored refresh token. Failures are ignored: the local session is cleared regardless. */
export const logoutSession = async (): Promise<void> => {
  const refreshToken = getStoredRefreshToken();
  if (!refreshToken) return;
  try {
    await apiRequest<null>('/auth/logout', { method: 'POST', body: { refreshToken } });
  } catch {
    // Network failure on logout must not keep the user signed in locally.
  }
};
