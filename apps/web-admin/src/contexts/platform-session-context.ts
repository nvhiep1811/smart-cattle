import { createContext } from 'react';
import type { ApiUser } from '../types/api';

export type PlatformSessionStatus = 'loading' | 'authenticated' | 'anonymous';

export interface PlatformSessionContextType {
  status: PlatformSessionStatus;
  user: ApiUser | null;
  signIn: (usernameOrEmail: string, password: string, remember: boolean) => Promise<void>;
  signOut: () => Promise<void>;
}

export const PlatformSessionContext = createContext<PlatformSessionContextType | undefined>(
  undefined,
);

/** Thrown by signIn when the credentials are valid but the account is not a platform administrator. */
export class NotPlatformAdminError extends Error {
  constructor() {
    super('Account is not a platform administrator');
    this.name = 'NotPlatformAdminError';
  }
}
