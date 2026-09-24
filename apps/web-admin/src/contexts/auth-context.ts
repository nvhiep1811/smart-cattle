import { createContext } from 'react';
import type { AuthState, Role } from '../types/auth';

export interface AuthContextType extends AuthState {
  login: (email: string, role?: Role) => Promise<void>;
  logout: () => void;
  switchRole: (newRole: Role) => void;
}

export const AuthContext = createContext<AuthContextType | undefined>(undefined);
