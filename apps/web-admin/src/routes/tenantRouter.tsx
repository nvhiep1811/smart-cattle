import { Suspense, lazy, type ReactNode } from 'react';
import { createBrowserRouter } from 'react-router-dom';
import { RequirePlanFeature } from '../modules/tenant/account/components/RequirePlanFeature';
import { PageSkeleton } from '../components/ui/PageSkeleton';
import { NotFound } from '../components/ui/NotFound';
import { ThemeProvider } from '../contexts/ThemeContext';

// Layouts
import { MarketingLayout } from '../layouts/MarketingLayout';

// Route Guards
import { ProtectedRoute } from './ProtectedRoute';
import { GuestRoute } from './GuestRoute';
import { RedirectPreservingSearch } from './RedirectPreservingSearch';
import { TenantIndex } from './TenantIndex';
import { AssistantRouteFailure } from './AssistantRouteFailure';

// Everything past the landing page is its own chunk, fetched when first opened (and warmed while the visitor
// reads the landing page), so the landing page no longer downloads the whole farm workspace.
const lazyPage = {
  SmartCattleLanding: lazy(() => import('../modules/marketing/pages/LandingPage')),
  AuthLayout: lazy(() => import('../layouts/AuthLayout').then((m) => ({ default: m.AuthLayout }))),
  AppLayout: lazy(() => import('../layouts/AppLayout').then((m) => ({ default: m.AppLayout }))),
  LoginPage: lazy(() =>
    import('../modules/auth/pages/LoginPage').then((m) => ({ default: m.LoginPage })),
  ),
  RegisterFarmPage: lazy(() =>
    import('../modules/auth/pages/RegisterFarmPage').then((m) => ({ default: m.RegisterFarmPage })),
  ),
  ForgotPasswordPage: lazy(() =>
    import('../modules/auth/pages/ForgotPasswordPage').then((m) => ({
      default: m.ForgotPasswordPage,
    })),
  ),
  ResetPasswordPage: lazy(() =>
    import('../modules/auth/pages/ResetPasswordPage').then((m) => ({
      default: m.ResetPasswordPage,
    })),
  ),
  VerifyEmailPage: lazy(() =>
    import('../modules/auth/pages/VerifyEmailPage').then((m) => ({ default: m.VerifyEmailPage })),
  ),
  WorkerInvitationPage: lazy(() =>
    import('../modules/auth/pages/WorkerInvitationPage').then((m) => ({
      default: m.WorkerInvitationPage,
    })),
  ),
  LegalPage: lazy(() =>
    import('../modules/auth/pages/LegalPage').then((m) => ({ default: m.LegalPage })),
  ),
  TenantDashboardPage: lazy(() =>
    import('../modules/tenant/dashboard/pages/TenantDashboardPage').then((m) => ({
      default: m.TenantDashboardPage,
    })),
  ),
  ApprovalCenterPage: lazy(() =>
    import('../modules/tenant/approvals/pages/ApprovalCenterPage').then((m) => ({
      default: m.ApprovalCenterPage,
    })),
  ),
  HealthBookPage: lazy(() =>
    import('../modules/tenant/health/pages/HealthBookPage').then((m) => ({
      default: m.HealthBookPage,
    })),
  ),
  StaffManagementPage: lazy(() =>
    import('../modules/tenant/staff/pages/StaffManagementPage').then((m) => ({
      default: m.StaffManagementPage,
    })),
  ),
  StaffProfilePage: lazy(() =>
    import('../modules/tenant/staff/pages/StaffProfilePage').then((m) => ({
      default: m.StaffProfilePage,
    })),
  ),
  CowTwinPage: lazy(() =>
    import('../modules/tenant/cattle/pages/CowTwinPage').then((m) => ({ default: m.CowTwinPage })),
  ),
  AccountPage: lazy(() =>
    import('../modules/tenant/account/pages/AccountPage').then((m) => ({ default: m.AccountPage })),
  ),
  PayOsCallbackPage: lazy(() =>
    import('../modules/tenant/billing/pages/PayOsCallbackPage').then((m) => ({
      default: m.PayOsCallbackPage,
    })),
  ),
  CattleListPage: lazy(() =>
    import('../modules/tenant/cattle/pages/CattleListPage').then((m) => ({
      default: m.CattleListPage,
    })),
  ),
  ReportsAnalyticsPage: lazy(() =>
    import('../modules/tenant/reports/pages/ReportsAnalyticsPage').then((m) => ({
      default: m.ReportsAnalyticsPage,
    })),
  ),
  HealthAiScanPage: lazy(() =>
    import('../modules/tenant/health-ai/pages/HealthAiScanPage').then((m) => ({
      default: m.HealthAiScanPage,
    })),
  ),
  SupportPage: lazy(() => import('../modules/tenant/support/pages/SupportPage')),
  BarnsPage: lazy(() => import('../modules/tenant/barns/pages/BarnsPage')),
  BarnDetailPage: lazy(() => import('../modules/tenant/barns/pages/BarnDetailPage')),
  LotsPage: lazy(() => import('../modules/tenant/lots/pages/LotsPage')),
  CareMethodsPage: lazy(() => import('../modules/tenant/lots/pages/CareMethodsPage')),
  LotPlanPage: lazy(() => import('../modules/tenant/lots/pages/LotPlanPage')),
  LotProfitPage: lazy(() => import('../modules/tenant/lots/pages/LotProfitPage')),
  LotSalePage: lazy(() => import('../modules/tenant/lots/pages/LotSalePage')),
  TodayTasksPage: lazy(() => import('../modules/tenant/tasks/pages/TodayTasksPage')),
  InventoryPage: lazy(() => import('../modules/tenant/inventory/pages/InventoryPage')),
  EarTagsPage: lazy(() => import('../modules/tenant/inventory/pages/EarTagsPage')),
  AssistantPage: lazy(() => import('../modules/tenant/assistant/pages/AssistantPage')),
};

/** A page that loads on demand; the layout around it stays while it does. */
const page = (node: ReactNode) => <Suspense fallback={<PageSkeleton />}>{node}</Suspense>;
/** Public pages: nothing to show for the few ms their chunk takes. */
const quiet = (node: ReactNode) => <Suspense fallback={null}>{node}</Suspense>;

// Farm workspace: on `app.*` (`tenant`) root redirects to `/app` or `/login` and never renders landing;
// on unconfigured localhost (`combined`) root still serves the landing page for local dev.
export const createTenantRouter = (surface: 'tenant' | 'combined' = 'combined') =>
  createBrowserRouter([
    // 1. ROOT (Landing in combined mode; auth redirect on app.*)
    surface === 'tenant'
      ? {
          path: '/',
          element: <TenantIndex />,
        }
      : {
          path: '/',
          element: <MarketingLayout />,
          children: [
            {
              index: true,
              element: quiet(<lazyPage.SmartCattleLanding />),
            },
          ],
        },

    // 2. AUTHENTICATION & FARM REGISTRATION
    {
      element: <GuestRoute>{quiet(<lazyPage.AuthLayout />)}</GuestRoute>,
      children: [
        {
          path: '/login',
          element: quiet(<lazyPage.LoginPage />),
        },
        {
          path: '/register',
          element: quiet(<lazyPage.RegisterFarmPage />),
        },
      ],
    },

    // Pages opened from emailed links (paths fixed by the backend's APP_PUBLIC_WEB_ORIGIN links).
    { path: '/verify-email', element: quiet(<lazyPage.VerifyEmailPage />) },
    { path: '/worker-invitation', element: quiet(<lazyPage.WorkerInvitationPage />) },
    // Quên mật khẩu, and the page the reset email opens ({PASSWORD_RESET_URL}#token=...).
    // Signed in already: nothing to recover, straight back to the app. The reset link itself stays open (it carries
    // its own token and may be for another account).
    {
      path: '/forgot-password',
      element: <GuestRoute>{quiet(<lazyPage.ForgotPasswordPage />)}</GuestRoute>,
    },
    { path: '/reset-password', element: quiet(<lazyPage.ResetPasswordPage />) },
    { path: '/terms', element: quiet(<lazyPage.LegalPage kind="terms" />) },
    { path: '/privacy', element: quiet(<lazyPage.LegalPage kind="privacy" />) },

    // Backward-compatible PayOS return/cancel aliases (matches older .env / .env.prod.example paths).
    { path: '/billing/return', element: <RedirectPreservingSearch to="/app/billing/return" /> },
    { path: '/billing/cancel', element: <RedirectPreservingSearch to="/app/billing/cancel" /> },
    {
      path: '/owner/billing/payos/return',
      element: <RedirectPreservingSearch to="/app/billing/return" />,
    },
    {
      path: '/owner/billing/payos/cancel',
      element: <RedirectPreservingSearch to="/app/billing/cancel" />,
    },

    // 3. TENANT / FARM WORKSPACE (Chủ trại & Quản lý)
    {
      path: '/app',
      element: (
        <ProtectedRoute allowedRoles={['FARM_OWNER']}>
          <Suspense fallback={<PageSkeleton />}>
            <lazyPage.AppLayout />
          </Suspense>
        </ProtectedRoute>
      ),
      children: [
        {
          index: true,
          element: page(<lazyPage.TenantDashboardPage />),
        },
        {
          path: 'approvals',
          element: page(<lazyPage.ApprovalCenterPage />),
        },
        {
          path: 'cattle',
          element: page(<lazyPage.CattleListPage />),
        },
        { path: 'health', element: page(<lazyPage.HealthBookPage />) },
        {
          path: 'reports',
          element: page(
            <RequirePlanFeature feature="fcrReport">
              <lazyPage.ReportsAnalyticsPage />
            </RequirePlanFeature>,
          ),
        },
        {
          path: 'ai-scan',
          element: page(<lazyPage.HealthAiScanPage />),
        },
        {
          path: 'staff',
          element: page(<lazyPage.StaffManagementPage />),
        },
        { path: 'staff/:workerId', element: page(<lazyPage.StaffProfilePage />) },
        { path: 'account', element: page(<lazyPage.AccountPage />) },
        // Plans are bought per owner account now; the old per-farm board (and its ?add=1) opens Tài khoản.
        { path: 'billing', element: <RedirectPreservingSearch to="/app/account" /> },
        {
          path: 'billing/return',
          element: page(<lazyPage.PayOsCallbackPage mode="return" />),
        },
        {
          path: 'billing/cancel',
          element: page(<lazyPage.PayOsCallbackPage mode="cancel" />),
        },
        { path: 'settings', element: <RedirectPreservingSearch to="/app/account" /> },
        { path: 'barns', element: page(<lazyPage.BarnsPage />) },
        { path: 'barns/:barnId', element: page(<lazyPage.BarnDetailPage />) },
        { path: 'lots', element: page(<lazyPage.LotsPage />) },
        { path: 'lots/methods', element: page(<lazyPage.CareMethodsPage />) },
        { path: 'tasks', element: page(<lazyPage.TodayTasksPage />) },
        {
          path: 'lots/profit',
          element: page(
            <RequirePlanFeature feature="lotProfit">
              <lazyPage.LotProfitPage />
            </RequirePlanFeature>,
          ),
        },
        { path: 'lots/sale', element: page(<lazyPage.LotSalePage />) },
        { path: 'lots/plan', element: page(<lazyPage.LotPlanPage />) },
        { path: 'lots/plan/:lotId', element: page(<lazyPage.LotPlanPage />) },
        { path: 'inventory', element: page(<lazyPage.InventoryPage />) },
        { path: 'inventory/ear-tags', element: page(<lazyPage.EarTagsPage />) },
        {
          path: 'assistant',
          element: page(<lazyPage.AssistantPage />),
          errorElement: <AssistantRouteFailure />,
        },
        { path: 'cattle/:cattleId', element: page(<lazyPage.CowTwinPage />) },
        { path: 'support', element: page(<lazyPage.SupportPage />) },
        { path: 'support/new', element: page(<lazyPage.SupportPage />) },
        { path: 'support/:ticketId', element: page(<lazyPage.SupportPage />) },
        { path: '*', element: <NotFound to="app" /> },
      ],
    },

    // 4. FALLBACK
    // A wrong address says so (404) instead of quietly landing on the home page.
    {
      path: '*',
      element: (
        <ThemeProvider>
          <NotFound to="landing" />
        </ThemeProvider>
      ),
    },
  ]);
