import { Trans } from '@lingui/react/macro';
import React from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { useAuth } from '../hooks/useAuth';
import type { Role } from '../types/auth';

interface ProtectedRouteProps {
  children: React.ReactNode;
  allowedRoles?: Role[];
}

export const ProtectedRoute: React.FC<ProtectedRouteProps> = ({ children, allowedRoles }) => {
  const { isAuthenticated, user, isLoading } = useAuth();
  const location = useLocation();

  if (isLoading) {
    return (
      <div className="min-h-screen bg-[#090d0b] flex items-center justify-center text-emerald-400 font-bold text-sm">
        <Trans>Đang tải thông tin phiên làm việc...</Trans>
      </div>
    );
  }

  if (!isAuthenticated || !user) {
    return <Navigate to="/login" state={{ from: location }} replace />;
  }

  if (allowedRoles && !allowedRoles.includes(user.role)) {
    // Cổng Super Admin nằm ở subdomain admin.* (platformRouter); nhân viên dùng app hiện trường.
    return <Navigate to="/login" replace />;
  }

  return <>{children}</>;
};
