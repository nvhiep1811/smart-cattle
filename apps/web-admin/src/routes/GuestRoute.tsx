import React from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { useAuth } from '../hooks/useAuth';
import { usePlatformSession } from '../hooks/usePlatformSession';

const backTo = (state: unknown, fallback: string) =>
  (state as { from?: { pathname?: string } } | null)?.from?.pathname ?? fallback;

/** Sign-in and sign-up are for visitors: a farm owner already signed in goes straight back to the app. */
export const GuestRoute: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const { isAuthenticated, user, isLoading } = useAuth();
  const location = useLocation();
  if (isLoading) return null;
  if (isAuthenticated && user?.role === 'FARM_OWNER')
    return <Navigate to={backTo(location.state, '/app')} replace />;
  return <>{children}</>;
};

/** The Super Admin sign-in page, skipped when the console session is already open. */
export const PlatformGuestRoute: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const { status } = usePlatformSession();
  const location = useLocation();
  if (status === 'loading') return null;
  if (status === 'authenticated')
    return <Navigate to={backTo(location.state, '/dashboard')} replace />;
  return <>{children}</>;
};
