import { createContext } from 'react';
import type { ApiUser } from '../types/api';
import type { AuthState } from '../types/auth';
import type { OnboardingInput } from '../api/authApi';

export interface AuthContextType extends AuthState {
  /** Raw Core API user, including farm memberships. */
  apiUser: ApiUser | null;
  login: (usernameOrEmail: string, password: string, remember?: boolean) => Promise<void>;
  /** Starts farm registration; the owner signs in only after confirming the emailed link. */
  register: (input: OnboardingInput) => Promise<void>;
  /** Confirms the registration email and signs the new owner in. */
  confirmEmail: (token: string) => Promise<void>;
  logout: () => Promise<void>;
}

export const AuthContext = createContext<AuthContextType | undefined>(undefined);
