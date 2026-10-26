import { api } from '@/api/http';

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
  memberships: Membership[];
};

export type AuthResponse = { token: string; refreshToken: string; user: AuthUser };

export type ActivationPreview = {
  farmName: string;
  displayName: string | null;
  username: string;
  employeeCode: string | null;
  expiresAt: string;
};

export const login = (usernameOrEmail: string, password: string, deviceId: string) =>
  api<AuthResponse>('/auth/login', {
    method: 'POST',
    anonymous: true,
    body: { usernameOrEmail, password, deviceId },
  });

export const logout = (refreshToken: string) =>
  api<null>('/auth/logout', { method: 'POST', anonymous: true, body: { refreshToken } });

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
