import { createContext } from 'react';
import type { ApiUser } from '../types/api';
import type { AuthState } from '../types/auth';
import type { OnboardingInput } from '../api/authApi';

export interface AuthContextType extends AuthState {
  /** Raw Core API user, including farm memberships. */
  apiUser: ApiUser | null;
  login: (usernameOrEmail: string, password: string, remember?: boolean) => Promise<void>;
  /** Creates the owner account and first farm, then signs in. */
  register: (input: OnboardingInput) => Promise<void>;
  logout: () => Promise<void>;
}

export const AuthContext = createContext<AuthContextType | undefined>(undefined);
