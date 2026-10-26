import { Redirect } from 'expo-router';
import * as SplashScreen from 'expo-splash-screen';
import { useEffect, useState } from 'react';
import { useSession } from '@/features/auth';
import { hasOnboarded } from '@/features/onboarding';
import { bootLog } from '@/lib/boot';

/**
 * Entry: signed in → today's work; first launch → intro slides; otherwise sign-in.
 * Email invitations finish on the web page, so they land here as a normal sign-in.
 */
export default function Entry() {
  const { state } = useSession();
  bootLog(`Entry render: ${state.status}`);
  const [onboarded, setOnboarded] = useState<boolean | null>(null);

  useEffect(() => {
    void hasOnboarded().then(setOnboarded);
  }, []);

  const ready = state.status !== 'loading' && onboarded !== null;
  useEffect(() => {
    if (!ready) return;
    bootLog(`gate ready: ${state.status}, onboarded=${String(onboarded)}`);
    SplashScreen.hideAsync().catch((err: unknown) =>
      console.warn('Could not hide the splash.', err),
    );
  }, [ready, state.status, onboarded]);

  if (!ready) return null;
  if (state.status === 'signedIn') return <Redirect href="/home" />;
  return <Redirect href={onboarded ? '/login' : '/intro'} />;
}
