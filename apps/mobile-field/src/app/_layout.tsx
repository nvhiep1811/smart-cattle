// First import on purpose: starts the dev boot trace before anything else runs.
import { bootLog, reportSlowModules } from '@/lib/boot';
import '../../global.css';
import '@/lib/boot-css';
import { i18n, setupI18n } from '@lingui/core';
import {
  router,
  Stack,
  usePathname,
  useRootNavigationState,
  type ErrorBoundaryProps,
} from 'expo-router';
import * as SplashScreen from 'expo-splash-screen';
import { useEffect, useRef, useState } from 'react';
import { Pressable, ScrollView, Text, View } from 'react-native';
import { AppProviders } from '@/providers';
import { colors } from '@/constants/colors';
import { useSession } from '@/features/auth';
import { nativeSplashHandoff } from '@/lib/nativeSplash';
import { messages as vietnamese } from '@/i18n/locales/vi';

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

// This boundary can replace AppProviders itself. Never depend on React i18n context here.
const earlyErrorI18n = setupI18n({ locale: 'vi', messages: { vi: vietnamese } });

/** A generic recovery screen: the runtime exception is never copied into the UI. */
export function ErrorBoundary({ retry }: ErrorBoundaryProps) {
  const language = i18n.locale ? i18n : earlyErrorI18n;
  const navigation = useRootNavigationState();
  const canGoBack = Boolean(navigation?.key) && router.canGoBack();
  const pending = useRef(false);
  const [retrying, setRetrying] = useState(false);
  const tryAgain = async () => {
    if (pending.current) return;
    pending.current = true;
    setRetrying(true);
    try {
      await retry();
    } catch {
      // Keep both recovery actions available if the router could not restart the screen.
    } finally {
      pending.current = false;
      setRetrying(false);
    }
  };

  return (
    <ScrollView
      style={{ flex: 1, backgroundColor: colors.ground }}
      contentContainerStyle={{
        flexGrow: 1,
        alignItems: 'center',
        justifyContent: 'center',
        padding: 32,
        paddingVertical: 48,
      }}
    >
      <View style={{ width: '100%', maxWidth: 360, alignItems: 'center', gap: 12 }}>
        <Text
          accessibilityRole="header"
          style={{ fontSize: 22, fontWeight: '700', color: colors.ink, textAlign: 'center' }}
        >
          {language._(
            /*i18n*/ { id: 'mobile.recovery.title', message: 'Không mở được màn hình này' },
          )}
        </Text>
        <Text
          accessibilityLiveRegion="polite"
          style={{ fontSize: 16, color: colors.inkMuted, textAlign: 'center' }}
        >
          {language._(
            /*i18n*/ {
              id: 'mobile.recovery.help',
              message: 'Bạn có thể thử mở lại màn hình. Nếu vẫn lỗi, hãy liên hệ người quản lý.',
            },
          )}
        </Text>
        <Pressable
          accessibilityRole="button"
          accessibilityState={{ busy: retrying, disabled: retrying }}
          disabled={retrying}
          onPress={() => void tryAgain()}
          style={({ pressed }) => ({
            marginTop: 8,
            minHeight: 48,
            paddingHorizontal: 24,
            paddingVertical: 10,
            borderRadius: 14,
            backgroundColor: colors.brandDeep,
            alignItems: 'center',
            justifyContent: 'center',
            opacity: pressed || retrying ? 0.8 : 1,
          })}
        >
          <Text style={{ fontSize: 16, fontWeight: '600', color: '#fff', textAlign: 'center' }}>
            {retrying
              ? language._(/*i18n*/ { id: 'mobile.recovery.retrying', message: 'Đang thử lại…' })
              : language._(/*i18n*/ { id: 'mobile.recovery.retry', message: 'Thử lại' })}
          </Text>
        </Pressable>
        {canGoBack && (
          <Pressable
            accessibilityRole="button"
            onPress={() => router.back()}
            style={({ pressed }) => ({
              minHeight: 48,
              minWidth: 48,
              paddingHorizontal: 18,
              paddingVertical: 10,
              justifyContent: 'center',
              opacity: pressed ? 0.7 : 1,
            })}
          >
            <Text
              style={{
                fontSize: 16,
                fontWeight: '600',
                color: colors.brandDeep,
                textAlign: 'center',
              }}
            >
              {language._(/*i18n*/ { id: 'mobile.recovery.back', message: 'Quay lại' })}
            </Text>
          </Pressable>
        )}
      </View>
    </ScrollView>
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
