import { apiRequest } from './http';

/** One signed-in device of the caller's own account (GET /auth/sessions). `id` is the session, never a token. */
export interface AccountSession {
  id: string;
  userAgent: string | null;
  /** Coarse network only: "203.113.45.x" or "2001:db8:85a3::/48". */
  ipPrefix: string | null;
  signedInAt: string;
  lastUsedAt: string;
  /** The session making this request. */
  current: boolean;
}

/** Shared by the "Phiên đăng nhập" row and its dialog, so the count follows sign-outs. */
export const SESSIONS_KEY = ['account', 'sessions'] as const;

export const listSessions = () => apiRequest<AccountSession[]>('/auth/sessions');

export const revokeSession = (id: string) =>
  apiRequest<null>(`/auth/sessions/${encodeURIComponent(id)}`, { method: 'DELETE' });

export const revokeOtherSessions = () =>
  apiRequest<{ revoked: number }>('/auth/sessions/revoke-others', { method: 'POST' });
