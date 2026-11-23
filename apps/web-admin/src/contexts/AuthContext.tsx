import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { clearAuthSession, getStoredToken, setAuthSession } from '../api/apiClient';
import {
  confirmFarmEmail,
  fetchCurrentUser,
  loginWithPassword,
  logoutSession,
  registerFarm,
  type OnboardingInput,
} from '../api/authApi';
import type { ApiUser } from '../types/api';
import type { User } from '../types/auth';
import { AuthContext } from './auth-context';
import { clearAllDrafts } from '@/utils/drafts';
import { forgetPhotos } from '@/api/imageLine';
import { NotOwnerError, ownsAFarm } from './ownerOnly';
import { loginWithPasskey } from '../api/passkeyApi';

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

/** Signs a session in only for an owner; anyone else's fresh session is revoked at once. */
const ownerSession = async (
  auth: { token: string; refreshToken?: string; user: ApiUser },
  remember: boolean,
) => {
  setAuthSession(auth.token, auth.refreshToken, remember);
  if (ownsAFarm(auth.user)) return auth.user;
  await logoutSession();
  clearAuthSession();
  throw new NotOwnerError();
};

export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [apiUser, setApiUser] = useState<ApiUser | null>(null);
  const [isLoading, setIsLoading] = useState(() => Boolean(getStoredToken()));

  useEffect(() => {
    if (!getStoredToken()) return;
    let cancelled = false;
    fetchCurrentUser()
      .then(async (me) => {
        if (cancelled) return;
        if (ownsAFarm(me)) {
          setApiUser(me);
          return;
        }
        // A worker's session left from before the portal was owner-only.
        await logoutSession();
        clearAuthSession();
      })
      .catch(() => {
        if (!cancelled) clearAuthSession();
      })
      .finally(() => {
        if (!cancelled) setIsLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  useEffect(() => {
    const onExpired = () => setApiUser(null);
    window.addEventListener('auth:session_expired', onExpired);
    return () => window.removeEventListener('auth:session_expired', onExpired);
  }, []);

  const login = useCallback(async (usernameOrEmail: string, password: string, remember = true) => {
    const auth = await loginWithPassword(usernameOrEmail, password);
    setApiUser(await ownerSession(auth, remember));
  }, []);

  const loginPasskey = useCallback(async (usernameOrEmail?: string, remember = true) => {
    const auth = await loginWithPasskey(usernameOrEmail);
    setApiUser(await ownerSession(auth, remember));
  }, []);

  const register = useCallback(async (input: OnboardingInput) => {
    await registerFarm(input);
  }, []);

  const confirmEmail = useCallback(async (token: string) => {
    const auth = await confirmFarmEmail(token);
    setApiUser(await ownerSession(auth, true));
  }, []);

  const logout = useCallback(async () => {
    await logoutSession();
    clearAuthSession();
    clearAllDrafts();
    forgetPhotos();
    setApiUser(null);
  }, []);

  const reloadUser = useCallback(async () => {
    setApiUser(await fetchCurrentUser());
  }, []);

  const value = useMemo(() => {
    const user = apiUser ? toUser(apiUser) : null;
    return {
      user,
      apiUser,
      token: user ? getStoredToken() : null,
      isAuthenticated: user !== null,
      isLoading,
      login,
      loginPasskey,
      register,
      confirmEmail,
      logout,
      reloadUser,
    };
  }, [apiUser, isLoading, login, loginPasskey, register, confirmEmail, logout, reloadUser]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
};
