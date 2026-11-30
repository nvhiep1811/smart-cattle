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
import { queryClient } from '../api/queryClient';
import { isCookieTransport } from '../config/runtime';
import type { ApiUser } from '../types/api';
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
        setUser(null);
        setStatus('anonymous');
      }
    };
    window.addEventListener('storage', onStorage);
    return () => window.removeEventListener('storage', onStorage);
  }, []);

  const signIn = useCallback(
    async (usernameOrEmail: string, password: string, remember: boolean) => {
      const auth = await loginWithPassword(usernameOrEmail, password, remember);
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
    },
    [],
  );

  const signOut = useCallback(async () => {
    await logoutSession();
    clearAuthSession();
    queryClient.clear();
    setUser(null);
    setStatus('anonymous');
  }, []);

  const value = useMemo(() => ({ status, user, signIn, signOut }), [status, user, signIn, signOut]);

  return (
    <PlatformSessionContext.Provider value={value}>{children}</PlatformSessionContext.Provider>
  );
};
