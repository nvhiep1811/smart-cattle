import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
  clearAuthSession,
  hasSessionMarker,
  SESSION_HINT_KEY,
  setAuthSession,
  setSessionHint,
  TOKEN_KEY,
} from '../api/apiClient';
import { fetchCurrentUser, loginWithPassword, logoutSession } from '../api/authApi';
import { loginWithPasskey } from '../api/passkeyApi';
import { queryClient } from '../api/queryClient';
import { isCookieTransport } from '../config/runtime';
import type { ApiUser, AuthResponse } from '../types/api';
import { clearAllDrafts } from '../utils/drafts';
import {
  NotPlatformAdminError,
  PlatformSessionContext,
  type PlatformSessionStatus,
} from './platform-session-context';

const isPlatformAdmin = (user: ApiUser) => user.platformRole === 'SUPER_ADMIN';

// Real Core API session for the Super Admin console (admin.* host). The UI gate on platformRole is UX only;
// every /admin/** endpoint re-checks SUPER_ADMIN on the server.
export const PlatformSessionProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [status, setStatus] = useState<PlatformSessionStatus>(() =>
    hasSessionMarker() ? 'loading' : 'anonymous',
  );
  const [user, setUser] = useState<ApiUser | null>(null);

  useEffect(() => {
    if (!hasSessionMarker()) return;
    let cancelled = false;
    fetchCurrentUser()
      .then(async (me) => {
        if (cancelled) return;
        if (isPlatformAdmin(me)) {
          setUser(me);
          setStatus('authenticated');
        } else {
          await logoutSession();
          clearAuthSession();
          setStatus('anonymous');
        }
      })
      .catch(() => {
        if (cancelled) return;
        clearAuthSession();
        setStatus('anonymous');
      });
    return () => {
      cancelled = true;
    };
  }, []);

  useEffect(() => {
    const onExpired = () => {
      clearAllDrafts('platform');
      setUser(null);
      setStatus('anonymous');
    };
    window.addEventListener('auth:session_expired', onExpired);
    return () => window.removeEventListener('auth:session_expired', onExpired);
  }, []);

  useEffect(() => {
    const syncKey = isCookieTransport() ? SESSION_HINT_KEY : TOKEN_KEY;
    const onStorage = (e: StorageEvent) => {
      if (e.storageArea !== localStorage) return;
      if (e.key !== null && e.key !== syncKey) return;
      if (!localStorage.getItem(syncKey)) {
        clearAuthSession();
        queryClient.clear();
        clearAllDrafts('platform');
        setUser(null);
        setStatus('anonymous');
      }
    };
    window.addEventListener('storage', onStorage);
    return () => window.removeEventListener('storage', onStorage);
  }, []);

  // Both sign-in kinds end here: keep the session, then refuse it again unless the account is SUPER_ADMIN.
  const establish = useCallback(async (auth: AuthResponse, remember: boolean) => {
    if (isCookieTransport()) {
      setSessionHint(auth.user.id, remember);
    } else {
      setAuthSession(auth.token ?? '', auth.refreshToken ?? undefined, remember);
    }
    if (!isPlatformAdmin(auth.user)) {
      await logoutSession();
      clearAuthSession();
      throw new NotPlatformAdminError();
    }
    setUser(auth.user);
    setStatus('authenticated');
  }, []);

  const signIn = useCallback(
    async (usernameOrEmail: string, password: string, remember: boolean) => {
      await establish(await loginWithPassword(usernameOrEmail, password, remember), remember);
    },
    [establish],
  );

  const signInWithPasskey = useCallback(
    async (usernameOrEmail: string | undefined, remember: boolean) => {
      await establish(await loginWithPasskey(usernameOrEmail, remember), remember);
    },
    [establish],
  );

  const reloadUser = useCallback(async () => {
    const me = await fetchCurrentUser();
    if (isPlatformAdmin(me)) setUser(me);
  }, []);

  const signOut = useCallback(async () => {
    await logoutSession();
    clearAuthSession();
    queryClient.clear();
    clearAllDrafts('platform');
    setUser(null);
    setStatus('anonymous');
  }, []);

  const completePasswordChange = useCallback(async () => {
    await queryClient.cancelQueries();
    clearAuthSession();
    queryClient.clear();
    clearAllDrafts('platform');
    setUser(null);
    setStatus('anonymous');
  }, []);

  const value = useMemo(
    () => ({
      status,
      user,
      signIn,
      signInWithPasskey,
      reloadUser,
      signOut,
      completePasswordChange,
    }),
    [status, user, signIn, signInWithPasskey, reloadUser, signOut, completePasswordChange],
  );

  return (
    <PlatformSessionContext.Provider value={value}>{children}</PlatformSessionContext.Provider>
  );
};
