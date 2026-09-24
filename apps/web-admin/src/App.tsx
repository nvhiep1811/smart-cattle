import { RouterProvider } from 'react-router-dom';
import { AuthProvider } from './contexts/AuthContext';
import { TenantProvider } from './contexts/TenantContext';
import { LanguageProvider } from './contexts/LanguageContext';
import { PlatformSessionProvider } from './contexts/PlatformSessionContext';
import { appSurface, router } from './routes';

function App() {
  if (appSurface === 'platform') {
    return (
      <PlatformSessionProvider>
        <LanguageProvider>
          <RouterProvider router={router} />
        </LanguageProvider>
      </PlatformSessionProvider>
    );
  }

  return (
    <AuthProvider>
      <TenantProvider>
        <LanguageProvider>
          <RouterProvider router={router} />
        </LanguageProvider>
      </TenantProvider>
    </AuthProvider>
  );
}

export default App;
