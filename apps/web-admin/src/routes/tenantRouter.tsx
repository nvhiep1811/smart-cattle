import { createBrowserRouter, Navigate } from 'react-router-dom';

// Layouts
import { MarketingLayout } from '../layouts/MarketingLayout';
import { AuthLayout } from '../layouts/AuthLayout';
import { AppLayout } from '../layouts/AppLayout';

// Route Guards
import { ProtectedRoute } from './ProtectedRoute';

// Marketing Pages
import SmartCattleLanding from '../modules/marketing/pages/LandingPage';

// Auth Pages
import { LoginPage } from '../modules/auth/pages/LoginPage';
import { RegisterFarmPage } from '../modules/auth/pages/RegisterFarmPage';
import { ForgotPasswordPage } from '../modules/auth/pages/ForgotPasswordPage';
import { ResetPasswordPage } from '../modules/auth/pages/ResetPasswordPage';
import { VerifyEmailPage } from '../modules/auth/pages/VerifyEmailPage';
import { WorkerInvitationPage } from '../modules/auth/pages/WorkerInvitationPage';
import { LegalPage } from '../modules/auth/pages/LegalPage';

// Tenant Farm Admin Pages
import { TenantDashboardPage } from '../modules/tenant/dashboard/pages/TenantDashboardPage';
import { ApprovalCenterPage } from '../modules/tenant/approvals/pages/ApprovalCenterPage';
import { HealthBookPage } from '../modules/tenant/health/pages/HealthBookPage';
import { StaffManagementPage } from '../modules/tenant/staff/pages/StaffManagementPage';
import { StaffProfilePage } from '../modules/tenant/staff/pages/StaffProfilePage';
import { CowTwinPage } from '../modules/tenant/cattle/pages/CowTwinPage';
import { SubscriptionPage } from '../modules/tenant/billing/pages/SubscriptionPage';
import { CattleListPage } from '../modules/tenant/cattle/pages/CattleListPage';
import { ReportsAnalyticsPage } from '../modules/tenant/reports/pages/ReportsAnalyticsPage';
import { HealthAiScanPage } from '../modules/tenant/health-ai/pages/HealthAiScanPage';
import SupportPage from '../modules/tenant/support/pages/SupportPage';
import BarnsPage from '../modules/tenant/barns/pages/BarnsPage';
import BarnDetailPage from '../modules/tenant/barns/pages/BarnDetailPage';
import LotsPage from '../modules/tenant/lots/pages/LotsPage';
import CareMethodsPage from '../modules/tenant/lots/pages/CareMethodsPage';
import LotPlanPage from '../modules/tenant/lots/pages/LotPlanPage';
import LotProfitPage from '../modules/tenant/lots/pages/LotProfitPage';
import LotSalePage from '../modules/tenant/lots/pages/LotSalePage';
import TodayTasksPage from '../modules/tenant/tasks/pages/TodayTasksPage';
import InventoryPage from '../modules/tenant/inventory/pages/InventoryPage';
import EarTagsPage from '../modules/tenant/inventory/pages/EarTagsPage';
import AssistantPage from '../modules/tenant/assistant/pages/AssistantPage';

// Farm workspace (every host except admin.*). The Super Admin console has its own router: platformRouter.tsx.
export const createTenantRouter = () =>
  createBrowserRouter([
    // 1. PUBLIC MARKETING AREA (Landing Page & Pricing)
    {
      path: '/',
      element: <MarketingLayout />,
      children: [
        {
          index: true,
          element: <SmartCattleLanding />,
        },
      ],
    },

    // 2. AUTHENTICATION & FARM REGISTRATION
    {
      element: <AuthLayout />,
      children: [
        {
          path: '/login',
          element: <LoginPage />,
        },
        {
          path: '/register',
          element: <RegisterFarmPage />,
        },
      ],
    },

    // Pages opened from emailed links (paths fixed by the backend's APP_PUBLIC_WEB_ORIGIN links).
    { path: '/verify-email', element: <VerifyEmailPage /> },
    { path: '/worker-invitation', element: <WorkerInvitationPage /> },
    // Quên mật khẩu, and the page the reset email opens ({PASSWORD_RESET_URL}#token=...).
    { path: '/forgot-password', element: <ForgotPasswordPage /> },
    { path: '/reset-password', element: <ResetPasswordPage /> },
    { path: '/terms', element: <LegalPage kind="terms" /> },
    { path: '/privacy', element: <LegalPage kind="privacy" /> },

    // 3. TENANT / FARM WORKSPACE (Chủ trại & Quản lý)
    {
      path: '/app',
      element: (
        <ProtectedRoute allowedRoles={['FARM_OWNER']}>
          <AppLayout />
        </ProtectedRoute>
      ),
      children: [
        {
          index: true,
          element: <TenantDashboardPage />,
        },
        {
          path: 'approvals',
          element: <ApprovalCenterPage />,
        },
        {
          path: 'cattle',
          element: <CattleListPage />,
        },
        { path: 'health', element: <HealthBookPage /> },
        {
          path: 'reports',
          element: <ReportsAnalyticsPage />,
        },
        {
          path: 'ai-scan',
          element: <HealthAiScanPage />,
        },
        {
          path: 'staff',
          element: <StaffManagementPage />,
        },
        { path: 'staff/:workerId', element: <StaffProfilePage /> },
        {
          path: 'billing',
          element: <SubscriptionPage />,
        },
        {
          path: 'settings',
          element: <SubscriptionPage />,
        },
        { path: 'barns', element: <BarnsPage /> },
        { path: 'barns/:barnId', element: <BarnDetailPage /> },
        { path: 'lots', element: <LotsPage /> },
        { path: 'lots/methods', element: <CareMethodsPage /> },
        { path: 'tasks', element: <TodayTasksPage /> },
        { path: 'lots/profit', element: <LotProfitPage /> },
        { path: 'lots/sale', element: <LotSalePage /> },
        { path: 'lots/plan', element: <LotPlanPage /> },
        { path: 'lots/plan/:lotId', element: <LotPlanPage /> },
        { path: 'inventory', element: <InventoryPage /> },
        { path: 'inventory/ear-tags', element: <EarTagsPage /> },
        { path: 'assistant', element: <AssistantPage /> },
        { path: 'cattle/:cattleId', element: <CowTwinPage /> },
        { path: 'support', element: <SupportPage /> },
        { path: 'support/new', element: <SupportPage /> },
        { path: 'support/:ticketId', element: <SupportPage /> },
      ],
    },

    // 4. FALLBACK
    {
      path: '*',
      element: <Navigate to="/" replace />,
    },
  ]);
