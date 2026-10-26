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

// The farm portal's Core API session. Roles and farm access are re-checked by the server on every call;
// the role shown here only drives navigation.
const toUser = (me: ApiUser): User => {
  const active = (me.memberships ?? []).filter((m) => m.status === 'ACTIVE');
  return {
    id: me.id,
    email: me.email,
    fullName: me.displayName || me.username,
    role: active.some((m) => m.role === 'FARM_OWNER') ? 'FARM_OWNER' : 'FARM_STAFF',
    status: 'ACTIVE',
    createdAt: '',
  };
};

export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [apiUser, setApiUser] = useState<ApiUser | null>(null);
  const [isLoading, setIsLoading] = useState(() => Boolean(getStoredToken()));

  useEffect(() => {
    if (!getStoredToken()) return;
    let cancelled = false;
    fetchCurrentUser()
      .then((me) => {
        if (!cancelled) setApiUser(me);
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
    setAuthSession(auth.token, auth.refreshToken, remember);
    setApiUser(auth.user);
  }, []);

  const register = useCallback(async (input: OnboardingInput) => {
    await registerFarm(input);
  }, []);

  const confirmEmail = useCallback(async (token: string) => {
    const auth = await confirmFarmEmail(token);
    setAuthSession(auth.token, auth.refreshToken, true);
    setApiUser(auth.user);
  }, []);

  const logout = useCallback(async () => {
    await logoutSession();
    clearAuthSession();
    setApiUser(null);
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
      register,
      confirmEmail,
      logout,
    };
  }, [apiUser, isLoading, login, register, confirmEmail, logout]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
};
