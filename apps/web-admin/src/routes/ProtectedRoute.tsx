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
        Đang tải thông tin phiên làm việc...
      </div>
    );
  }

  if (!isAuthenticated || !user) {
    return <Navigate to="/login" state={{ from: location }} replace />;
  }

  if (allowedRoles && !allowedRoles.includes(user.role)) {
    // Nếu role không khớp, chuyển hướng hợp lý
    if (user.role === 'SUPER_ADMIN') {
      return <Navigate to="/platform/tenants" replace />;
    }
    return <Navigate to="/app" replace />;
  }

  return <>{children}</>;
};
