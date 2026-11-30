import React from 'react';
import { Navigate } from 'react-router-dom';
import { useAuth } from '../hooks/useAuth';

/** Root route on `app.*`: signed-in owners go straight into the farm workspace, visitors go to sign-in. */
export const TenantIndex: React.FC = () => {
  const { isAuthenticated, user, isLoading } = useAuth();
  if (isLoading) return null;
  return (
    <Navigate to={isAuthenticated && user?.role === 'FARM_OWNER' ? '/app' : '/login'} replace />
  );
};
