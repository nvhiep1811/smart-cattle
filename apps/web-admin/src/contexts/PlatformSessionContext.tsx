import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { clearAuthSession, getStoredToken, setAuthSession } from '../api/apiClient';
import { fetchCurrentUser, loginWithPassword, logoutSession } from '../api/authApi';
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
    getStoredToken() ? 'loading' : 'anonymous',
  );
  const [user, setUser] = useState<ApiUser | null>(null);

  useEffect(() => {
    if (!getStoredToken()) return;
    let cancelled = false;
    fetchCurrentUser()
      .then((me) => {
        if (cancelled) return;
        if (isPlatformAdmin(me)) {
          setUser(me);
          setStatus('authenticated');
        } else {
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

  const signIn = useCallback(
    async (usernameOrEmail: string, password: string, remember: boolean) => {
      const auth = await loginWithPassword(usernameOrEmail, password);
      setAuthSession(auth.token, auth.refreshToken, remember);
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
    setUser(null);
    setStatus('anonymous');
  }, []);

  const value = useMemo(() => ({ status, user, signIn, signOut }), [status, user, signIn, signOut]);

  return (
    <PlatformSessionContext.Provider value={value}>{children}</PlatformSessionContext.Provider>
  );
};
