import { QueryClientProvider } from '@tanstack/react-query';
import { RouterProvider } from 'react-router-dom';
import { queryClient } from './api/queryClient';
import { AuthProvider } from './contexts/AuthContext';
import { FarmSessionProvider } from './contexts/FarmSessionContext';
import { LanguageProvider } from './contexts/LanguageContext';
import { PlatformSessionProvider } from './contexts/PlatformSessionContext';
import { appSurface, router } from './routes';
import { WaitingGlowStyles } from './components/ui/waitingGlow';

function App() {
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
