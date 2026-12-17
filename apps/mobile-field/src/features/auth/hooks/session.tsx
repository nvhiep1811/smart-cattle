import React, { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import { AppState } from 'react-native';
import { onlineManager, useQueryClient } from '@tanstack/react-query';
import { API_URL } from '@/config';
import {
  clearAuthSession,
  getStorageItem,
  getStoredRefreshToken,
  getStoredToken,
  removeStorageItem,
  setAuthSession,
  setStorageItem,
} from '@/lib/auth/token-storage';
import { ensureFreshSession, setFarmForbiddenHandler, setSessionEndedHandler } from '@/api/client';
import { getInstallationId, rotateInstallationId } from '@/lib/device';
import { forgetImages } from '@/lib/protectedImages';
import { clearPushRegistrationSyncState, revokeThisPhone } from '@/lib/push';
import { withTimeout } from '@/lib/timeout';
import { InvitationError } from '../utils/invitation';
import { acceptEmploymentCode, getMe, login, logout } from '@/api/auth.api';
import { noteAnswer, subscribeSessionEvents } from '@/sync';
import { forgetBiometricLogin } from '../utils/biometric';
import { decideFarmForbiddenAction } from '../utils/remoteSignOut';
import { toProfile, type Profile } from './profile';

export type SignedOutReason = 'manual' | 'remote' | 'passwordChanged';

type State =
  | { status: 'loading' }
  | {
      status: 'signedOut';
      endedRemotely: boolean;
      reason?: SignedOutReason;
      prefillAccount?: string;
    }
  | { status: 'signedIn'; profile: Profile };

type Session = {
  state: State;
  signIn: (username: string, password: string, code?: string) => Promise<Profile>;
  signOut: () => Promise<void>;
  /** Clears local session after POST /auth/change-password without calling /auth/logout (server already bumped tokenVersion). */
  completePasswordChange: (prefillAccount?: string) => Promise<void>;
};

const PROFILE_KEY = 'smartcattle_profile';

const SessionContext = createContext<Session | null>(null);

export function SessionProvider({ children }: { children: React.ReactNode }) {
  const queryClient = useQueryClient();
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
      void clearPushRegistrationSyncState().catch(() => undefined);
      forgetImages();
      queryClient.clear();
      setState({ status: 'signedOut', endedRemotely: true });
    });
    return () => setSessionEndedHandler(null);
  }, [queryClient]);

  // A 403 from the farm: `FARM_REAUTHENTICATION_REQUIRED` means the owner signed this device out remotely
  // (membership remains ACTIVE so they can re-login with fresh credentials) -> sign out immediately.
  // Any other 403 checks `getMe()` to see if the worker was disabled/offboarded from this farm.
  const farmId = state.status === 'signedIn' ? state.profile.farmId : null;
  useEffect(() => {
    if (!farmId) return;
    let checking = false;
    const endSessionRemotely = async () => {
      await queryClient.cancelQueries().catch(() => undefined);
      await forgetBiometricLogin().catch(() => undefined);
      await rotateInstallationId().catch(() => undefined);
      await clearAuthSession().catch(() => undefined);
      await removeStorageItem(PROFILE_KEY).catch(() => undefined);
      await clearPushRegistrationSyncState().catch(() => undefined);
      forgetImages();
      queryClient.clear();
      setState({ status: 'signedOut', endedRemotely: true, reason: 'remote' });
    };
    const handleFarmForbidden = (forbidden: string, errorCode?: string) => {
      if (checking) return;
      const decision = decideFarmForbiddenAction({
        activeFarmId: farmId,
        forbiddenFarmId: forbidden,
        errorCode,
      });
      if (decision === 'ignore') return;
      checking = true;
      if (decision === 'signOutNow') {
        void endSessionRemotely().finally(() => {
          checking = false;
        });
        return;
      }
      void getMe()
        .then(async (me) => {
          const still = me.memberships.some(
            (m) => m.farmId === farmId && m.status === 'ACTIVE' && m.farmStatus === 'ACTIVE',
          );
          if (still) return;
          await endSessionRemotely();
        })
        .catch(() => undefined) // no answer: checked again on the next 403
        .finally(() => {
          checking = false;
        });
    };
    setFarmForbiddenHandler(handleFarmForbidden);

    // Foreground real-time SSE channel: kicks the phone to /login within ~100-300ms when the owner
    // signs out, suspends, or offboards the worker. Automatically closes in background / offline.
    let stopStream: (() => void) | null = null;
    const syncStream = () => {
      const shouldConnect = AppState.currentState === 'active' && onlineManager.isOnline();
      if (shouldConnect && !stopStream) {
        stopStream = subscribeSessionEvents({
          url: `${API_URL}/sync/session-events`,
          farmId,
          getToken: getStoredToken,
          ensureFreshSession,
          onRevoked: () => {
            handleFarmForbidden(farmId, 'FARM_REAUTHENTICATION_REQUIRED');
          },
          onForbidden: handleFarmForbidden,
        });
      } else if (!shouldConnect && stopStream) {
        stopStream();
        stopStream = null;
      }
    };
    syncStream();
    const appSub = AppState.addEventListener('change', syncStream);
    const onlineSub = onlineManager.subscribe(syncStream);

    return () => {
      setFarmForbiddenHandler(null);
      appSub.remove();
      onlineSub();
      stopStream?.();
    };
  }, [farmId, queryClient]);

  const signIn = useCallback(async (username: string, password: string, code?: string) => {
    const res = await login(username, password, await getInstallationId());
    let profile: Profile;
    let accepted = false;
    try {
      if (code) {
        const invitation = await acceptEmploymentCode(res.token, code);
        accepted = true;
        const me = await invitation.reload();
        if (me.id !== res.user.id) throw new Error('Account mismatch');
        profile = toProfile(me, invitation.membership);
      } else {
        profile = toProfile(res.user);
      }
    } catch (error) {
      await logout(res.refreshToken).catch(() => undefined);
      if (code) throw new InvitationError(accepted, error);
      throw error;
    }
    await setAuthSession(res.token, res.refreshToken);
    await setStorageItem(PROFILE_KEY, JSON.stringify(profile));
    await clearPushRegistrationSyncState().catch(() => undefined);
    // Live login proved reachability: mark online synchronously before Home mounts so queries never start paused.
    noteAnswer();
    setState({ status: 'signedIn', profile });
    return profile;
  }, []);

  const signOut = useCallback(async () => {
    try {
      // The server stops pushing to this phone while the session still holds (best effort, never in the way).
      await withTimeout(
        revokeThisPhone().catch(() => undefined),
        3000,
        undefined,
        'Push revoke',
      );
      const refreshToken = await getStoredRefreshToken();
      // Best effort: the server may be unreachable (offline, a network error); the phone is cleared anyway.
      if (refreshToken) await logout(refreshToken).catch(() => undefined);
    } finally {
      await clearAuthSession().catch(() => undefined);
      await removeStorageItem(PROFILE_KEY).catch(() => undefined);
      // The farm's photos and query cache kept on this phone go with the person.
      forgetImages();
      queryClient.clear();
      setState({ status: 'signedOut', endedRemotely: false, reason: 'manual' });
    }
  }, [queryClient]);

  const completePasswordChange = useCallback(
    async (prefillAccount?: string) => {
      await queryClient.cancelQueries().catch(() => undefined);
      await forgetBiometricLogin().catch(() => undefined);
      await clearAuthSession().catch(() => undefined);
      await removeStorageItem(PROFILE_KEY).catch(() => undefined);
      await clearPushRegistrationSyncState().catch(() => undefined);
      forgetImages();
      queryClient.clear();
      setState({
        status: 'signedOut',
        endedRemotely: false,
        reason: 'passwordChanged',
        prefillAccount,
      });
    },
    [queryClient],
  );

  const value = useMemo(
    () => ({ state, signIn, signOut, completePasswordChange }),
    [state, signIn, signOut, completePasswordChange],
  );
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
