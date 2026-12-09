// First import on purpose: starts the dev boot trace before anything else runs.
import { bootLog, reportSlowModules } from '@/lib/boot';
import '../../global.css';
import '@/lib/boot-css';
import { Stack, usePathname, useRootNavigationState, type ErrorBoundaryProps } from 'expo-router';
import * as SplashScreen from 'expo-splash-screen';
import { useEffect } from 'react';
import { Pressable, Text, View } from 'react-native';
import { AppProviders } from '@/providers';
import { colors } from '@/constants/colors';
import { useSession } from '@/features/auth';
import { nativeSplashHandoff } from '@/lib/nativeSplash';

// Held until the launcher entry or a direct route is ready to take over.
void SplashScreen.preventAutoHideAsync();

function DirectRouteSplashHandoff() {
  const pathname = usePathname();
  const navigationReady = Boolean(useRootNavigationState()?.key);
  const { state } = useSession();
  const sessionReady = state.status !== 'loading';

  useEffect(() => {
    nativeSplashHandoff.afterNavigation(pathname, navigationReady, sessionReady);
  }, [pathname, navigationReady, sessionReady]);

  return null;
}

/** Global fallback when an unexpected runtime error hits any route instead of showing a blank screen. */
export function ErrorBoundary({ error, retry }: ErrorBoundaryProps) {
  return (
    <View
      style={{
        flex: 1,
        backgroundColor: colors.ground,
        alignItems: 'center',
        justifyContent: 'center',
        padding: 28,
        gap: 14,
      }}
    >
      <Text style={{ fontSize: 22, fontWeight: '700', color: colors.ink, textAlign: 'center' }}>
        Có lỗi bất ngờ xảy ra
      </Text>
      <Text style={{ fontSize: 15, color: colors.inkMuted, textAlign: 'center', lineHeight: 21 }}>
        {error?.message || 'Ứng dụng vừa gặp sự cố tạm thời. Bạn có thể tải lại màn hình này.'}
      </Text>
      <Pressable
        accessibilityRole="button"
        onPress={() => void retry()}
        style={{
          marginTop: 8,
          minHeight: 48,
          paddingHorizontal: 24,
          borderRadius: 14,
          backgroundColor: colors.brandDeep,
          alignItems: 'center',
          justifyContent: 'center',
        }}
      >
        <Text style={{ fontSize: 16, fontWeight: '600', color: '#fff' }}>Thử tải lại</Text>
      </Pressable>
    </View>
  );
}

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
        <Stack.Screen name="(app)" options={{ animation: 'fade', animationDuration: 200 }} />
        <Stack.Screen name="(auth)" options={{ animation: 'fade', animationDuration: 200 }} />
      </Stack>
      <DirectRouteSplashHandoff />
    </AppProviders>
  );
}
