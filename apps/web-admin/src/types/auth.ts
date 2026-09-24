export type Role = 'SUPER_ADMIN' | 'FARM_OWNER' | 'FARM_MANAGER' | 'FARM_STAFF' | 'VET';

export interface User {
  id: string;
  email: string;
  fullName: string;
  avatarUrl?: string;
  role: Role;
  tenantId?: string; // id của trang trại (nếu không phải Super Admin)
  phone?: string;
  status: 'ACTIVE' | 'INACTIVE';
  createdAt: string;
}

export interface AuthState {
  user: User | null;
  token: string | null;
  isAuthenticated: boolean;
  isLoading: boolean;
}
