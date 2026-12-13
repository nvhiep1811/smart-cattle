import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  clearAuthSession,
  getSessionHint,
  getStoredToken,
  hasSessionMarker,
  SESSION_HINT_KEY,
  setAuthSession,
  setSessionHint,
  TOKEN_KEY,
} from '../api/apiClient';
import {
  confirmFarmEmail,
  fetchCurrentUser,
  loginWithPassword,
  logoutSession,
  registerFarm,
  type OnboardingInput,
} from '../api/authApi';
import { queryClient } from '../api/queryClient';
import { isCookieTransport } from '../config/runtime';
import type { ApiUser, AuthResponse } from '../types/api';
import type { User } from '../types/auth';
import { AuthContext } from './auth-context';
import { clearAllDrafts } from '@/utils/drafts';
import { forgetPhotos } from '@/api/imageLine';
import { NotOwnerError, ownsAFarm } from './ownerOnly';
import { loginWithPasskey } from '../api/passkeyApi';
import { markSessionSwitched } from './sessionNotice';

const FARM_STORAGE_KEY = 'sc_farm_id';

// The farm portal's Core API session, for farm owners only (see ownerOnly). Roles and farm access are re-checked by
// the server on every call.
const toUser = (me: ApiUser): User => ({
  id: me.id,
  email: me.email,
  fullName: me.displayName || me.username,
  role: 'FARM_OWNER',
  status: 'ACTIVE',
  createdAt: '',
});

/** Reads the `sub` claim from a JWT payload without verifying; returns null if unavailable. */
const jwtSubject = (token: string | null): string | null => {
  if (!token) return null;
  const part = token.split('.')[1];
  if (!part) return null;
  try {
    const base64 = part.replace(/-/g, '+').replace(/_/g, '/');
    const payload = JSON.parse(atob(base64)) as { sub?: unknown };
    return typeof payload.sub === 'string' ? payload.sub : null;
  } catch {
    return null;
  }
};

const currentSubject = (): string | null =>
  isCookieTransport() ? getSessionHint() : jwtSubject(getStoredToken());

const storageValueToSubject = (value: string | null): string | null =>
  isCookieTransport() ? value : jwtSubject(value);

/** Signs a session in only for an owner; anyone else's fresh session is revoked at once. */
const ownerSession = async (auth: AuthResponse, remember: boolean) => {
  if (isCookieTransport()) {
    setSessionHint(auth.user.id, remember);
  } else {
    setAuthSession(auth.token ?? '', auth.refreshToken ?? undefined, remember);
  }
  if (ownsAFarm(auth.user)) return auth.user;
  await logoutSession();
  clearAuthSession();
  throw new NotOwnerError();
};

export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [apiUser, setApiUser] = useState<ApiUser | null>(null);
  const [isLoading, setIsLoading] = useState(() => hasSessionMarker());
  const activeSubjectRef = useRef<string | null>(currentSubject());

  /**
   * Single procedure for tearing down a farm session: optionally revokes refresh token/cookies, then wipes local state.
   * Unsent drafts are keyed per user and are only wiped on deliberate sign-out / account switch, never on
   * session expiry or a failed restore so the person does not lose an in-progress form.
   */
  const endSession = useCallback(
    async ({ revoke, clearDrafts = false }: { revoke: boolean; clearDrafts?: boolean }) => {
      if (revoke && hasSessionMarker()) {
        await logoutSession();
      }
      clearAuthSession();
      try {
        localStorage.removeItem(FARM_STORAGE_KEY);
      } catch {
        // Private mode: storage unavailable.
      }
      queryClient.clear();
      if (clearDrafts) clearAllDrafts();
      forgetPhotos();
      activeSubjectRef.current = null;
      setApiUser(null);
    },
    [],
  );

  useEffect(() => {
    if (!hasSessionMarker()) return;
    let cancelled = false;
    fetchCurrentUser()
      .then(async (me) => {
        if (cancelled) return;
        if (ownsAFarm(me)) {
          activeSubjectRef.current = me.id;
          setApiUser(me);
          return;
        }
        // A worker's session left from before the portal was owner-only.
        await endSession({ revoke: true, clearDrafts: true });
      })
      .catch(async () => {
        if (!cancelled) await endSession({ revoke: false });
      })
      .finally(() => {
        if (!cancelled) setIsLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [endSession]);

  useEffect(() => {
    const onExpired = () => {
      void endSession({ revoke: false });
    };
    window.addEventListener('auth:session_expired', onExpired);
    return () => window.removeEventListener('auth:session_expired', onExpired);
  }, [endSession]);

  // Cross-tab synchronization for remembered sessions (localStorage). Tab-local sessionStorage is naturally isolated.
  useEffect(() => {
    let logoutTimer: number | undefined;
    const syncKey = isCookieTransport() ? SESSION_HINT_KEY : TOKEN_KEY;

    const onStorage = (e: StorageEvent) => {
      if (e.storageArea !== localStorage) return;
      if (e.key !== null && e.key !== syncKey) return;

      const prevSub = activeSubjectRef.current;
      const nextRaw = localStorage.getItem(syncKey);

      if (logoutTimer !== undefined) {
        window.clearTimeout(logoutTimer);
        logoutTimer = undefined;
      }

      if (!nextRaw) {
        if (!prevSub) return;
        // Brief delay distinguishes a real sign-out from clear-then-write during an account switch in another tab.
        logoutTimer = window.setTimeout(() => {
          logoutTimer = undefined;
          const latest = localStorage.getItem(syncKey);
          if (latest) {
            const nextSub = storageValueToSubject(latest);
            if (prevSub && nextSub && prevSub === nextSub) {
              activeSubjectRef.current = nextSub;
              return;
            }
            markSessionSwitched();
            queryClient.clear();
            window.location.reload();
            return;
          }
          void endSession({ revoke: false }).finally(() => {
            if (window.location.pathname !== '/login') {
              window.location.replace('/login');
            }
          });
        }, 80);
        return;
      }

      const nextSub = storageValueToSubject(nextRaw);
      // Silent access-token refresh for the same account does not interrupt open work in sibling tabs.
      if (prevSub && nextSub && prevSub === nextSub) {
        activeSubjectRef.current = nextSub;
        return;
      }

      if (prevSub) {
        markSessionSwitched();
      }
      queryClient.clear();
      window.location.reload();
    };

    window.addEventListener('storage', onStorage);
    return () => {
      window.removeEventListener('storage', onStorage);
      if (logoutTimer !== undefined) window.clearTimeout(logoutTimer);
    };
  }, [endSession]);

  const establishOwnerSession = useCallback(
    async (auth: AuthResponse, remember: boolean) => {
      if (hasSessionMarker()) {
        // In cookie mode the server already revoked any superseded refresh cookie atomically when issuing the new
        // cookies; calling /auth/logout here would revoke the brand-new session instead.
        await endSession({ revoke: !isCookieTransport(), clearDrafts: true });
      }
      const me = await ownerSession(auth, remember);
      activeSubjectRef.current = me.id;
      setApiUser(me);
    },
    [endSession],
  );

  const login = useCallback(
    async (usernameOrEmail: string, password: string, remember = true) => {
      const auth = await loginWithPassword(usernameOrEmail, password, remember);
      await establishOwnerSession(auth, remember);
    },
    [establishOwnerSession],
  );

  const loginPasskey = useCallback(
    async (usernameOrEmail?: string, remember = true) => {
      const auth = await loginWithPasskey(usernameOrEmail, remember);
      await establishOwnerSession(auth, remember);
    },
    [establishOwnerSession],
  );

  const register = useCallback(async (input: OnboardingInput) => {
    await registerFarm(input);
  }, []);

  const confirmEmail = useCallback(
    async (token: string, password: string, acceptedTerms: boolean) => {
      const auth = await confirmFarmEmail(token, password, acceptedTerms);
      await establishOwnerSession(auth, true);
    },
    [establishOwnerSession],
  );

  const logout = useCallback(async () => {
    await endSession({ revoke: true, clearDrafts: true });
  }, [endSession]);

  const completePasswordChange = useCallback(async () => {
    await queryClient.cancelQueries();
    await endSession({ revoke: false, clearDrafts: false });
  }, [endSession]);

  const reloadUser = useCallback(async () => {
    setApiUser(await fetchCurrentUser());
  }, []);

  const value = useMemo(() => {
    const user = apiUser ? toUser(apiUser) : null;
    return {
      user,
      apiUser,
      token: user && !isCookieTransport() ? getStoredToken() : null,
      isAuthenticated: user !== null,
      isLoading,
      login,
      loginPasskey,
      register,
      confirmEmail,
      logout,
      completePasswordChange,
      reloadUser,
    };
  }, [
    apiUser,
    isLoading,
    login,
    loginPasskey,
    register,
    confirmEmail,
    logout,
    completePasswordChange,
    reloadUser,
  ]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
};
