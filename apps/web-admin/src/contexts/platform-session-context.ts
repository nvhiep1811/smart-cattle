import { createContext } from 'react';
import type { ApiUser } from '../types/api';

export type PlatformSessionStatus = 'loading' | 'authenticated' | 'anonymous';

export interface PlatformSessionContextType {
  status: PlatformSessionStatus;
  user: ApiUser | null;
  signIn: (usernameOrEmail: string, password: string, remember: boolean) => Promise<void>;
  /** Signs in with a Passkey; the name narrows the browser prompt to that account when given. */
  signInWithPasskey: (usernameOrEmail: string | undefined, remember: boolean) => Promise<void>;
  /** Reloads the signed-in admin (after a profile, password or Passkey change). */
  reloadUser: () => Promise<void>;
  signOut: () => Promise<void>;
  /** After a password change the server already ended every session: clear local state, no /auth/logout. */
  completePasswordChange: () => Promise<void>;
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
