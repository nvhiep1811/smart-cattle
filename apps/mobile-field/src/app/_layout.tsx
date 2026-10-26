// First import on purpose: starts the dev boot trace before anything else runs.
import { bootLog, reportSlowModules } from '@/lib/boot';
import '../../global.css';
import '@/lib/boot-css';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { Stack } from 'expo-router';
import * as SplashScreen from 'expo-splash-screen';
import { useState } from 'react';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { SessionProvider } from '@/features/auth';
import { colors } from '@/theme/colors';

// Held until the entry route knows where to go, so the first frame is the right screen.
void SplashScreen.preventAutoHideAsync();

export default function RootLayout() {
  bootLog('RootLayout render');
  reportSlowModules();
  const [queryClient] = useState(
    () => new QueryClient({ defaultOptions: { queries: { retry: 1 } } }),
  );
  return (
    <SafeAreaProvider>
      <QueryClientProvider client={queryClient}>
        <SessionProvider>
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
        </SessionProvider>
      </QueryClientProvider>
    </SafeAreaProvider>
  );
}
