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

/** Saves the language on the account, so web, mobile and emails follow it. */
export const saveMyLocale = (locale: 'vi' | 'en') =>
  api<AuthUser>('/auth/me', { method: 'PATCH', body: { locale } });

export const login = (usernameOrEmail: string, password: string, deviceId: string) =>
  api<AuthResponse>('/auth/login', {
    method: 'POST',
    anonymous: true,
    body: { usernameOrEmail, password, deviceId },
  });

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
