import React, { Suspense, lazy } from 'react';
import { createBrowserRouter, Navigate } from 'react-router-dom';
import { PlatformLayout } from '@/layouts/PlatformLayout';
import { PageSkeleton } from '@/components/ui/PageSkeleton';
import { AdminLoginPage } from '@/modules/platform/auth/pages/AdminLoginPage';
import { PlatformGuard } from './PlatformGuard';

// Each tab is its own chunk, loaded when first opened.
const tabs: Record<string, React.LazyExoticComponent<React.FC>> = {
  dashboard: lazy(() => import('@/modules/platform/dashboard/pages/DashboardPage')),
  // Accounts (/users/:accountId) and farms (/users/farms/:farmId) share one page with two tabs.
  'users/:accountId?': lazy(() => import('@/modules/platform/users/pages/UsersPage')),
  'users/farms/:farmId?': lazy(() => import('@/modules/platform/users/pages/UsersPage')),
  // Optional id opens one conversation: /messages/:conversationId
  'messages/:conversationId?': lazy(() => import('@/modules/platform/messages/pages/MessagesPage')),
  'tickets/:ticketId?': lazy(() => import('@/modules/platform/tickets/pages/TicketsPage')),
  // Every ticket of one farm, linked from a conversation's side panel.
  'tickets/farm/:farmId': lazy(() => import('@/modules/platform/tickets/pages/FarmTicketsPage')),
  plans: lazy(() => import('@/modules/platform/plans/pages/PlansPage')),
  settings: lazy(() => import('@/modules/platform/settings/pages/SettingsPage')),
};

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
        { index: true, element: <Navigate to="/dashboard" replace /> },
        ...Object.entries(tabs).map(([path, Page]) => ({
          path,
          element: (
            <Suspense fallback={<PageSkeleton />}>
              <Page />
            </Suspense>
          ),
        })),
      ],
    },
    {
      path: '*',
      element: <Navigate to="/" replace />,
    },
  ]);
