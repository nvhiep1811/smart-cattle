import React from 'react';
import { Navigate, useLocation } from 'react-router-dom';

/** Redirects legacy PayOS callback URLs onto canonical `/app/billing/*`, preserving query params. */
export const RedirectPreservingSearch: React.FC<{ to: string }> = ({ to }) => {
  const { search } = useLocation();
  return <Navigate to={{ pathname: to, search }} replace />;
};
