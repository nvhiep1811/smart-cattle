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

/** Saves the language on the account, so web, mobile and emails follow it. */
export const saveMyLocale = (locale: 'vi' | 'en') =>
  apiRequest<ApiUser>('/auth/me', { method: 'PATCH', body: { locale } });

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

export interface OnboardingInput {
  username: string;
  email: string;
  password: string;
  displayName?: string;
  farmName: string;
  address?: string;
  provinceCode?: string | null;
  countryCode?: string | null;
  /** Vietnamese mobile; the server stores it as +84…. */
  phone?: string | null;
  herdSize?: HerdSize | null;
  /** Must be true: the server records which terms version was accepted and when. */
  acceptedTerms: boolean;
}

export type HerdSize = 'UNDER_50' | 'FROM_50_TO_200' | 'OVER_200';

/**
 * Starts farm registration (202 EMAIL_VERIFICATION_REQUIRED). Nothing is signed in: the owner, farm and
 * subscription are created when the emailed link is confirmed. Contract: docs/api/core-email-module-handoff.md.
 */
export const registerFarm = (input: OnboardingInput) =>
  apiRequest<{ status: string }>('/onboarding/farms', {
    method: 'POST',
    body: input,
    anonymous: true,
  });

/** Confirms the owner's email with the single-use, 24-hour token and returns the new session. */
export const confirmFarmEmail = (token: string) =>
  apiRequest<AuthResponse>('/auth/email/verification/confirm', {
    method: 'POST',
    body: { token },
    anonymous: true,
  });

/** Sends a new verification link; the answer is the same whether or not a registration exists. */
export const resendFarmEmail = (email: string) =>
  apiRequest<null>('/auth/email/verification/resend', {
    method: 'POST',
    body: { email },
    anonymous: true,
  });

/** Emails a reset link when the account can be recovered by email; the answer is the same either way. */
export const requestPasswordReset = (emailOrUsername: string) =>
  apiRequest<null>('/auth/forgot-password', {
    method: 'POST',
    body: { emailOrUsername },
    anonymous: true,
  });

/** Sets a new password with the emailed token (or a worker's reset code); every session ends. */
export const resetPassword = (resetToken: string, newPassword: string) =>
  apiRequest<null>('/auth/reset-password', {
    method: 'POST',
    body: { resetToken, newPassword },
    anonymous: true,
  });

/** A worker sets their own password from the emailed invitation; they sign in separately afterwards. */
export const acceptWorkerInvitation = (token: string, password: string) =>
  apiRequest<null>('/auth/worker-invitations/accept', {
    method: 'POST',
    body: { token, password },
    anonymous: true,
  });

/** Reads `#token=...` from a link and drops it from the address bar so it stays out of history and logs. */
export const takeHashToken = () => takeHashSecrets().token;

/** Reads `#token=...` (email link) or `#code=...` (activation QR) once, then clears the fragment. */
export const takeHashSecrets = () => {
  const params = new URLSearchParams(window.location.hash.slice(1));
  if (window.location.hash) {
    window.history.replaceState(null, '', window.location.pathname + window.location.search);
  }
  return { token: params.get('token'), code: params.get('code') };
};

export interface WorkerActivationPreview {
  farmName: string;
  displayName: string;
  username: string;
  expiresAt: string;
}

/** Who a code / QR activates; 400 when the code is unknown, used or expired. */
export const previewWorkerActivation = (code: string) =>
  apiRequest<WorkerActivationPreview>('/auth/worker-activations/preview', {
    method: 'POST',
    body: { code },
    anonymous: true,
  });

/** Sets the first password with an activation code (single use). */
export const acceptWorkerActivation = (code: string, password: string) =>
  apiRequest<null>('/auth/worker-activations/accept', {
    method: 'POST',
    body: { code, password },
    anonymous: true,
  });
