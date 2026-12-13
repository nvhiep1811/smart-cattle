import { createContext } from 'react';
import type { ApiUser } from '../types/api';
import type { AuthState } from '../types/auth';
import type { OnboardingInput } from '../api/authApi';

export interface AuthContextType extends AuthState {
  /** Raw Core API user, including farm memberships. */
  apiUser: ApiUser | null;
  login: (usernameOrEmail: string, password: string, remember?: boolean) => Promise<void>;
  /** Signs in with a Passkey (owners only, like the password sign-in). */
  loginPasskey: (usernameOrEmail?: string, remember?: boolean) => Promise<void>;
  /** Starts farm registration; the owner signs in only after confirming the emailed link. */
  register: (input: OnboardingInput) => Promise<void>;
  /** Confirms the registration email and signs the new owner in. */
  confirmEmail: (token: string, password: string, acceptedTerms: boolean) => Promise<void>;
  logout: () => Promise<void>;
  /** Clears local auth state after server-side password change revocation without calling /auth/logout or wiping drafts. */
  completePasswordChange: () => Promise<void>;
  /** Re-reads the signed-in user, e.g. after creating a farm adds a membership. */
  reloadUser: () => Promise<void>;
}

export const AuthContext = createContext<AuthContextType | undefined>(undefined);
