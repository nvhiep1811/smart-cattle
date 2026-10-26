import React, { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import {
  clearAuthSession,
  getStorageItem,
  getStoredRefreshToken,
  getStoredToken,
  removeStorageItem,
  setAuthSession,
  setStorageItem,
} from '@/api/apiClient';
import { ApiError, setSessionEndedHandler } from '@/api/http';
import { getInstallationId } from '@/lib/device';
import { withTimeout } from '@/lib/timeout';
import { login, logout } from './api';
import { toProfile, NoFarmError, type Profile } from './profile';

export { toProfile, NoFarmError, type Profile };

type State =
  | { status: 'loading' }
  | { status: 'signedOut'; endedRemotely: boolean }
  | { status: 'signedIn'; profile: Profile };

type Session = {
  state: State;
  signIn: (username: string, password: string) => Promise<Profile>;
  signOut: () => Promise<void>;
};

const PROFILE_KEY = 'smartcattle_profile';

const SessionContext = createContext<Session | null>(null);

export function SessionProvider({ children }: { children: React.ReactNode }) {
  const [state, setState] = useState<State>({ status: 'loading' });

  // A stored token and profile are enough to open the app offline; the API refreshes or ends it later.
  // Android's keystore can refuse to decrypt (common in Expo Go): that must land on sign-in, not
  // leave the splash up forever.
  useEffect(() => {
    (async () => {
      try {
        const [token, raw] = await withTimeout(
          Promise.all([getStoredToken(), getStorageItem(PROFILE_KEY)]),
          4000,
          [null, null],
          'Session restore',
        );
        if (token && raw) {
          setState({ status: 'signedIn', profile: JSON.parse(raw) as Profile });
          return;
        }
      } catch (err) {
        console.warn('Could not restore the session; signing in again.', err);
      }
      setState({ status: 'signedOut', endedRemotely: false });
    })();
  }, []);

  useEffect(() => {
    setSessionEndedHandler(() => {
      void removeStorageItem(PROFILE_KEY);
      setState({ status: 'signedOut', endedRemotely: true });
    });
    return () => setSessionEndedHandler(null);
  }, []);

  const signIn = useCallback(async (username: string, password: string) => {
    const res = await login(username, password, await getInstallationId());
    const profile = toProfile(res.user);
    await setAuthSession(res.token, res.refreshToken);
    await setStorageItem(PROFILE_KEY, JSON.stringify(profile));
    setState({ status: 'signedIn', profile });
    return profile;
  }, []);

  const signOut = useCallback(async () => {
    const refreshToken = await getStoredRefreshToken();
    if (refreshToken) {
      // Best effort: offline sign-out still clears the phone.
      await logout(refreshToken).catch((err: unknown) => {
        if (!(err instanceof ApiError)) throw err;
      });
    }
    await clearAuthSession();
    await removeStorageItem(PROFILE_KEY);
    setState({ status: 'signedOut', endedRemotely: false });
  }, []);

  const value = useMemo(() => ({ state, signIn, signOut }), [state, signIn, signOut]);
  return <SessionContext.Provider value={value}>{children}</SessionContext.Provider>;
}

export function useSession(): Session {
  const ctx = useContext(SessionContext);
  if (!ctx) throw new Error('useSession outside SessionProvider');
  return ctx;
}

/** Narrowed accessor for screens under the signed-in route group. */
export function useProfile(): Profile {
  const { state } = useSession();
  if (state.status !== 'signedIn') throw new Error('useProfile without a signed-in session');
  return state.profile;
}
