import { createBrowserRouter, Navigate } from 'react-router-dom';

// Layouts
import { MarketingLayout } from '../layouts/MarketingLayout';
import { AuthLayout } from '../layouts/AuthLayout';
import { AppLayout } from '../layouts/AppLayout';
import { PlatformLayout } from '../layouts/PlatformLayout';

// Route Guards
import { ProtectedRoute } from './ProtectedRoute';

// Marketing Pages
import SmartCattleLanding from '../modules/marketing/pages/LandingPage';

// Auth Pages
import { LoginPage } from '../modules/auth/pages/LoginPage';
import { RegisterFarmPage } from '../modules/auth/pages/RegisterFarmPage';

// Tenant Farm Admin Pages
import { TenantDashboardPage } from '../modules/tenant/dashboard/pages/TenantDashboardPage';
import { ApprovalCenterPage } from '../modules/tenant/approvals/pages/ApprovalCenterPage';
import { StaffManagementPage } from '../modules/tenant/staff/pages/StaffManagementPage';
import { SubscriptionPage } from '../modules/tenant/billing/pages/SubscriptionPage';
import { CattleListPage } from '../modules/tenant/cattle/pages/CattleListPage';
import { ReportsAnalyticsPage } from '../modules/tenant/reports/pages/ReportsAnalyticsPage';
import { HealthAiScanPage } from '../modules/tenant/health-ai/pages/HealthAiScanPage';

// Super Admin Pages
import { PlatformTenantsPage } from '../modules/platform/tenants/pages/PlatformTenantsPage';

export const router = createBrowserRouter([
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

  // 3. TENANT / FARM WORKSPACE (Chủ trại & Quản lý)
  {
    path: '/app',
    element: (
      <ProtectedRoute allowedRoles={['FARM_OWNER', 'FARM_MANAGER', 'FARM_STAFF', 'VET', 'SUPER_ADMIN']}>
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
      {
        path: 'billing',
        element: <SubscriptionPage />,
      },
      {
        path: 'settings',
        element: <SubscriptionPage />,
      },
    ],
  },

  // 4. PLATFORM SUPER ADMIN (Chủ nền tảng SaaS quản lý khách hàng)
  {
    path: '/platform',
    element: (
      <ProtectedRoute allowedRoles={['SUPER_ADMIN', 'FARM_OWNER']}>
        <PlatformLayout />
      </ProtectedRoute>
    ),
    children: [
      {
        index: true,
        element: <Navigate to="/platform/tenants" replace />,
      },
      {
        path: 'tenants',
        element: <PlatformTenantsPage />,
      },
    ],
  },

  // 5. FALLBACK
  {
    path: '*',
    element: <Navigate to="/" replace />,
  },
]);
