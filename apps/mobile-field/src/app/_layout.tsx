// First import on purpose: starts the dev boot trace before anything else runs.
import { bootLog, reportSlowModules } from '@/lib/boot';
import '../../global.css';
import '@/lib/boot-css';
import { Stack } from 'expo-router';
import * as SplashScreen from 'expo-splash-screen';
import { AppProviders } from '@/providers';
import { colors } from '@/constants/colors';

// Held until the entry route knows where to go, so the first frame is the right screen.
void SplashScreen.preventAutoHideAsync();

export default function RootLayout() {
  bootLog('RootLayout render');
  reportSlowModules();

  return (
    <AppProviders>
      <Stack
        screenOptions={{ headerShown: false, contentStyle: { backgroundColor: colors.ground } }}
      >
        <Stack.Screen
          name="(onboarding)/intro"
          options={{ animation: 'fade', animationDuration: 400 }}
        />
        <Stack.Screen
          name="(onboarding)/welcome"
          options={{ animation: 'fade', animationDuration: 450 }}
        />
        <Stack.Screen name="(app)" options={{ animation: 'fade' }} />
        <Stack.Screen name="(auth)" options={{ animation: 'fade', animationDuration: 400 }} />
      </Stack>
    </AppProviders>
  );
}
