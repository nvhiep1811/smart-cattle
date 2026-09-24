import { createBrowserRouter, Navigate } from 'react-router-dom';
import { PlatformLayout } from '../layouts/PlatformLayout';
import { AdminLoginPage } from '../modules/platform/auth/pages/AdminLoginPage';
import { PlatformTenantsPage } from '../modules/platform/tenants/pages/PlatformTenantsPage';
import { PlatformGuard } from './PlatformGuard';

// Super Admin console, served on admin.* (see config/surface.ts).
export const createPlatformRouter = () =>
  createBrowserRouter([
    {
      path: '/login',
      element: <AdminLoginPage />,
    },
    {
      path: '/',
      element: (
        <PlatformGuard>
          <PlatformLayout />
        </PlatformGuard>
      ),
      children: [
        {
          index: true,
          element: <Navigate to="/tenants" replace />,
        },
        {
          path: 'tenants',
          element: <PlatformTenantsPage />,
        },
      ],
    },
    {
      path: '*',
      element: <Navigate to="/" replace />,
    },
  ]);
