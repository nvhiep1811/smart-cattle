import React, { useState, useEffect } from 'react';
import type { User, AuthState, Role } from '../types/auth';
import { AuthContext } from './auth-context';

export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [authState, setAuthState] = useState<AuthState>(() => {
    const saved = localStorage.getItem('smartcattle_auth_user');
    if (saved) {
      try {
        const user = JSON.parse(saved);
        return { user, token: 'mock_jwt_token', isAuthenticated: true, isLoading: false };
      } catch (e) {
        console.error(e);
      }
    }
    return {
      user: null,
      token: null,
      isAuthenticated: false,
      isLoading: false,
    };
  });

  useEffect(() => {
    if (authState.user) {
      localStorage.setItem('smartcattle_auth_user', JSON.stringify(authState.user));
    } else {
      localStorage.removeItem('smartcattle_auth_user');
    }
  }, [authState.user]);

  const login = async (email: string, role: Role = 'FARM_OWNER') => {
    setAuthState((prev) => ({ ...prev, isLoading: true }));
    // Giả lập gọi API login
    await new Promise((res) => setTimeout(res, 400));
    const user: User = {
      id: 'usr_' + Date.now(),
      email,
      fullName:
        role === 'SUPER_ADMIN' ? 'Admin Nền Tảng (SaaS Owner)' : 'Nguyễn Văn Hiệp (Chủ Trại Ba Vì)',
      role,
      tenantId: role === 'SUPER_ADMIN' ? undefined : 'farm_bavi_001',
      status: 'ACTIVE',
      createdAt: new Date().toISOString(),
    };
    setAuthState({
      user,
      token: 'mock_jwt_token',
      isAuthenticated: true,
      isLoading: false,
    });
  };

  const logout = () => {
    setAuthState({
      user: null,
      token: null,
      isAuthenticated: false,
      isLoading: false,
    });
    localStorage.removeItem('smartcattle_auth_user');
  };

  const switchRole = (newRole: Role) => {
    if (authState.user) {
      const updated: User = {
        ...authState.user,
        role: newRole,
        tenantId: newRole === 'SUPER_ADMIN' ? undefined : 'farm_bavi_001',
        fullName:
          newRole === 'SUPER_ADMIN'
            ? 'Admin Nền Tảng (SaaS Owner)'
            : 'Nguyễn Văn Hiệp (Chủ Trại Ba Vì)',
      };
      setAuthState((prev) => ({ ...prev, user: updated }));
    }
  };

  return (
    <AuthContext.Provider value={{ ...authState, login, logout, switchRole }}>
      {children}
    </AuthContext.Provider>
  );
};
