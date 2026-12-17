import { api } from './client';

export type Membership = {
  id: string;
  farmId: string;
  farmName: string;
  role: 'FARM_OWNER' | 'FIELD_WORKER';
  status: string;
  farmStatus: string;
};

export type AuthUser = {
  id: string;
  username: string;
  email: string | null;
  displayName: string | null;
  /** Language picked in the apps; absent until the person picks one. */
  locale?: 'vi' | 'en';
  memberships: Membership[];
};

export type AuthResponse = {
  token: string;
  refreshToken: string;
  user: AuthUser;
};

export type ActivationPreview = {
  farmName: string;
  displayName: string | null;
  username: string;
  employeeCode: string | null;
  expiresAt: string;
};

/** The signed-in account and its farms as the server sees them now. */
export const getMe = () => api<AuthUser>('/auth/me');

/** Saves the language on the account, so web, mobile and emails follow it. */
export const saveMyLocale = (locale: 'vi' | 'en') =>
  api<AuthUser>('/auth/me', { method: 'PATCH', body: { locale } });

export const saveMyDisplayName = (displayName: string) =>
  api<AuthUser>('/auth/me', { method: 'PATCH', body: { displayName } });

export const login = (usernameOrEmail: string, password: string, deviceId: string) =>
  api<AuthResponse>('/auth/login', {
    method: 'POST',
    anonymous: true,
    body: { usernameOrEmail, password, deviceId },
  });

// Use only this fresh login, never the cached session or its refresh/retry interceptor.
export async function acceptEmploymentCode(token: string, code: string) {
  const auth = { anonymous: true, headers: { Authorization: `Bearer ${token}` } };
  const membership = await api<{ farmId: string; membershipId: string }>(
    '/account/worker-invitations/accept',
    { ...auth, method: 'POST', body: { code } },
  );
  return { membership, reload: () => api<AuthUser>('/auth/me', auth) };
}

export const logout = (refreshToken: string) =>
  api<null>('/auth/logout', {
    method: 'POST',
    anonymous: true,
    body: { refreshToken },
  });

export const previewActivation = (code: string) =>
  api<ActivationPreview>('/auth/worker-activations/preview', {
    method: 'POST',
    anonymous: true,
    body: { code },
  });

export const acceptActivation = (code: string, password: string) =>
  api<null>('/auth/worker-activations/accept', {
    method: 'POST',
    anonymous: true,
    body: { code, password },
  });

/**
 * Sends a reset link to the account's email when it can be recovered by email (an owner, or a worker who activated
 * through an emailed invitation). The answer is the same whether or not anything was sent.
 */
export const requestPasswordReset = (emailOrUsername: string) =>
  api<null>('/auth/forgot-password', {
    method: 'POST',
    anonymous: true,
    body: { emailOrUsername },
  });

/**
 * Sets a new password with the one-time code the owner issued (XXXX-XXXX-XXXX; dashes, spaces and case do not
 * matter). Every session of the account ends, so the worker signs in again with the new password.
 */
export const resetPassword = (resetToken: string, newPassword: string) =>
  api<null>('/auth/reset-password', {
    method: 'POST',
    anonymous: true,
    body: { resetToken, newPassword },
  });

/** Changes the signed-in user's password; server revokes all sessions so the worker signs in again. */
export const changePassword = (oldPassword: string, newPassword: string) =>
  api<null>('/auth/change-password', {
    method: 'POST',
    body: { oldPassword, newPassword },
  });
