import { Suspense, lazy, type ReactNode } from 'react';
import { createBrowserRouter } from 'react-router-dom';
import { NotFound } from '../components/ui/NotFound';
import { ThemeProvider } from '../contexts/ThemeContext';
import { MarketingLayout } from '../layouts/MarketingLayout';
import SmartCattleLanding from '../modules/marketing/pages/LandingPage';
import { RedirectToApp } from './RedirectToApp';

const lazyPage = {
  LegalPage: lazy(() =>
    import('../modules/auth/pages/LegalPage').then((m) => ({ default: m.LegalPage })),
  ),
};

const quiet = (node: ReactNode) => <Suspense fallback={null}>{node}</Suspense>;

const PORTAL_PATHS = [
  '/login',
  '/register',
  '/forgot-password',
  '/reset-password',
  '/verify-email',
  '/worker-invitation',
  '/billing/return',
  '/billing/cancel',
  '/owner/billing/payos/return',
  '/owner/billing/payos/cancel',
  '/app',
  '/app/*',
];

/** Public marketing site only (`smartcattle.id.vn`): keeps landing free of farm-portal code. */
export const createMarketingRouter = () =>
  createBrowserRouter([
    {
      path: '/',
      element: <MarketingLayout />,
      children: [{ index: true, element: <SmartCattleLanding /> }],
    },
    { path: '/terms', element: quiet(<lazyPage.LegalPage kind="terms" />) },
    { path: '/privacy', element: quiet(<lazyPage.LegalPage kind="privacy" />) },
    ...PORTAL_PATHS.map((path) => ({ path, element: <RedirectToApp /> })),
    {
      path: '*',
      element: (
        <ThemeProvider>
          <NotFound to="landing" />
        </ThemeProvider>
      ),
    },
  ]);
