import React, { useCallback, useMemo, useState, type ReactNode } from 'react';
import { QueryClient, QueryClientProvider, useQueryClient } from '@tanstack/react-query';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import { authApi } from '@/api';
import { SessionProvider, useSession } from '@/features/auth';
import { I18nProvider } from '@/i18n';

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
        defaultOptions: {
          queries: {
            retry: 1,
            staleTime: 30000,
          },
        },
      }),
  );

  return (
    <SafeAreaProvider>
      <QueryClientProvider client={queryClient}>
        <SessionProvider>
          <SessionLanguage>{children}</SessionLanguage>
        </SessionProvider>
      </QueryClientProvider>
    </SafeAreaProvider>
  );
}
