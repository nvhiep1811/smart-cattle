import { createContext } from 'react';
import type { TenantContextType } from '../types/tenant';

export const TenantContext = createContext<TenantContextType | undefined>(undefined);
