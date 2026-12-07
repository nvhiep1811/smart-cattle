import { useQueryClient } from '@tanstack/react-query';
import { Redirect } from 'expo-router';
import * as SplashScreen from 'expo-splash-screen';
import { useEffect, useRef, useState } from 'react';
import { useSession } from '@/features/auth';
import { hasOnboarded } from '@/features/onboarding';
import { bootLog } from '@/lib/boot';
import { prefetchHomeData } from '@/lib/homePrefetch';
import { COLD_LAUNCH_MAX_HOLD_MS } from '@/lib/launchTransitionTiming';
import { useLaunchTransition } from '@/providers';

/**
 * Entry: signed in → seamless white-logo handoff from Native Splash into today's work;
 * first launch → intro slides; otherwise sign-in.
 */
export default function Entry() {
  const { state } = useSession();
  const queryClient = useQueryClient();
  const { runTransition } = useLaunchTransition();
  bootLog(`Entry render: ${state.status}`);
  const [onboarded, setOnboarded] = useState<boolean | null>(null);
  const handedOffRef = useRef(false);

  useEffect(() => {
    void hasOnboarded().then(setOnboarded);
  }, []);

  const ready = state.status !== 'loading' && onboarded !== null;
  useEffect(() => {
    if (!ready || handedOffRef.current) return;
    handedOffRef.current = true;
    bootLog(`gate ready: ${state.status}, onboarded=${String(onboarded)}`);

    if (state.status === 'signedIn') {
      // Mount BrandLaunchOverlay immediately at the exact Native Splash position before hiding SplashScreen.
      const profile = state.profile;
      void runTransition(
        () => prefetchHomeData(queryClient, profile, { timeoutMs: COLD_LAUNCH_MAX_HOLD_MS }),
        { immediate: true, minVisibleMs: 360, maxHoldMs: COLD_LAUNCH_MAX_HOLD_MS },
      );
      requestAnimationFrame(() => {
        SplashScreen.hideAsync().catch((err: unknown) =>
          console.warn('Could not hide the splash.', err),
        );
      });
      return;
    }

    SplashScreen.hideAsync().catch((err: unknown) =>
      console.warn('Could not hide the splash.', err),
    );
  }, [ready, state, onboarded, queryClient, runTransition]);

  if (!ready) return null;
  if (state.status === 'signedIn') return <Redirect href="/home" />;
  return <Redirect href={onboarded ? '/login' : '/intro'} />;
}
