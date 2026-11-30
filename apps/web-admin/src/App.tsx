import { QueryClientProvider } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { RouterProvider } from 'react-router-dom';
import { queryClient } from './api/queryClient';
import { AuthProvider } from './contexts/AuthContext';
import { FarmSessionProvider } from './contexts/FarmSessionContext';
import { LanguageProvider } from './contexts/LanguageContext';
import { PlatformSessionProvider } from './contexts/PlatformSessionContext';
import { appSurface, loadRouter, type AppRouter } from './routes';
import { watchDocumentTitle } from './routes/documentTitle';
import { WaitingGlowStyles } from './components/ui/waitingGlow';

const routerPromise = loadRouter();

function App() {
  const [router, setRouter] = useState<AppRouter | null>(null);

  useEffect(() => {
    let alive = true;
    void routerPromise.then((loaded) => {
      if (alive) setRouter(loaded);
    });
    return () => {
      alive = false;
    };
  }, []);

  useEffect(() => {
    if (!router) return;
    return watchDocumentTitle(router, appSurface);
  }, [router]);

  if (!router) return null;

  if (appSurface === 'platform') {
    return (
      <QueryClientProvider client={queryClient}>
        <PlatformSessionProvider>
          <LanguageProvider>
            <RouterProvider router={router} />
          </LanguageProvider>
        </PlatformSessionProvider>
      </QueryClientProvider>
    );
  }

  if (appSurface === 'marketing') {
    return (
      <QueryClientProvider client={queryClient}>
        <LanguageProvider>
          <RouterProvider router={router} />
        </LanguageProvider>
      </QueryClientProvider>
    );
  }

  return (
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <FarmSessionProvider>
          <LanguageProvider>
            <WaitingGlowStyles />
            <RouterProvider router={router} />
          </LanguageProvider>
        </FarmSessionProvider>
      </AuthProvider>
    </QueryClientProvider>
  );
}

export default App;
