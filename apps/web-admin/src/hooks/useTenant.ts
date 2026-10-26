import { useContext } from 'react';
import { TenantContext } from '../contexts/tenant-context';
import type { TenantContextType } from '../types/tenant';

export const useTenant = (): TenantContextType => {
  const context = useContext(TenantContext);
  if (!context) {
    throw new Error('useTenant must be used within a TenantProvider');
  }
  return context;
};
