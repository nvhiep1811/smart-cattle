import { RouterProvider } from 'react-router-dom';
import { AuthProvider } from './contexts/AuthContext';
import { TenantProvider } from './contexts/TenantContext';
import { LanguageProvider } from './contexts/LanguageContext';
import { router } from './routes';

function App() {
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
