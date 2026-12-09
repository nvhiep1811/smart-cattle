import * as SplashScreen from 'expo-splash-screen';
import { createNativeSplashHandoff } from './launchTransitionTiming';

export const nativeSplashHandoff = createNativeSplashHandoff(
  (callback) => requestAnimationFrame(callback),
  () => {
    void SplashScreen.hideAsync().catch((err: unknown) =>
      console.warn('Could not hide the splash.', err),
    );
  },
);
