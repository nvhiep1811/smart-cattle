import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react';
import { Platform } from 'react-native';
import {
  MutationCache,
  QueryCache,
  QueryClient,
  QueryClientProvider,
  useQueryClient,
} from '@tanstack/react-query';
import * as SystemUI from 'expo-system-ui';
import { GestureHandlerRootView } from 'react-native-gesture-handler';
import { initialWindowMetrics, SafeAreaProvider } from 'react-native-safe-area-context';
import { authApi } from '@/api';
import { KeyboardDoneBar } from '@/components/ui';
import { colors } from '@/constants/colors';
import { SessionProvider, useSession } from '@/features/auth';
import { I18nProvider } from '@/i18n';
import { noteAnswer, noteFailure, retryRead } from '@/sync';
import { LaunchTransitionProvider } from './LaunchTransition';
import { OfflineData } from './OfflineData';
import { OutboxRunner } from './OutboxRunner';
import { SyncRunner } from './SyncRunner';

interface AppProvidersProps {
  children: ReactNode;
}

/** Language follows the signed-in account: its saved choice on sign-in, and every change is saved back. */
function SessionLanguage({ children }: { children: ReactNode }) {
  const { state } = useSession();
  const queryClient = useQueryClient();
  // Notifications and catalogues come translated by the server, so a switch refetches them in the new language.
  const refetch = useCallback(() => void queryClient.invalidateQueries(), [queryClient]);
  const profile = state.status === 'signedIn' ? state.profile : null;
  const account = useMemo(
    () => (profile ? { id: profile.userId, locale: profile.locale } : null),
    [profile],
  );
  return (
    <I18nProvider account={account} saveLocale={authApi.saveMyLocale} onLocaleChanged={refetch}>
      {children}
    </I18nProvider>
  );
}

/**
 * Root Application Provider Container.
 * Assembles SafeArea, QueryClient, Auth Session, and Internationalization context.
 */
export function AppProviders({ children }: AppProvidersProps) {
  const [queryClient] = useState(
    () =>
      new QueryClient({
        // Every answer, or none, tells the app whether it is online (sync/connectivity).
        queryCache: new QueryCache({ onSuccess: noteAnswer }),
        mutationCache: new MutationCache({ onSuccess: noteAnswer, onError: noteFailure }),
        defaultOptions: {
          queries: {
            // With no signal a read waits (keeping the data the phone kept) instead of failing.
            retry: retryRead,
            staleTime: 30000,
          },
          // A command runs even with no signal, so it can be kept and sent later (sync/outbox), as on a phone,
          // where the query client cannot tell it is offline; the web build would otherwise hold it paused in memory.
          mutations: { networkMode: 'always' },
        },
      }),
  );

  useEffect(() => {
    if (Platform.OS === 'web') return;
    void SystemUI.setBackgroundColorAsync(colors.ground).catch(() => undefined);
  }, []);

  return (
    <GestureHandlerRootView style={{ flex: 1 }}>
      <SafeAreaProvider initialMetrics={initialWindowMetrics}>
        <QueryClientProvider client={queryClient}>
          <SessionProvider>
            <OfflineData />
            <OutboxRunner />
            <SyncRunner />
            <SessionLanguage>
              <LaunchTransitionProvider>
                {children}
                <KeyboardDoneBar />
              </LaunchTransitionProvider>
            </SessionLanguage>
          </SessionProvider>
        </QueryClientProvider>
      </SafeAreaProvider>
    </GestureHandlerRootView>
  );
}
