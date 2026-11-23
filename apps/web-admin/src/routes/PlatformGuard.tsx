import { Trans } from '@lingui/react/macro';
import React from 'react';
import { Navigate, useLocation } from 'react-router-dom';
import { usePlatformSession } from '../hooks/usePlatformSession';

// Lets only an authenticated SUPER_ADMIN session through; the server still authorizes every /admin/** call.
export const PlatformGuard: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const { status } = usePlatformSession();
  const location = useLocation();

  if (status === 'loading') {
    return (
      <div className="min-h-screen bg-ground flex items-center justify-center text-sm font-semibold text-ink-muted">
        <Trans>Đang kiểm tra phiên đăng nhập…</Trans>
      </div>
    );
  }

  if (status === 'anonymous') {
    return <Navigate to="/login" state={{ from: location }} replace />;
  }

  return <>{children}</>;
};
