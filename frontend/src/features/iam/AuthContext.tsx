import React, { createContext, useContext, useEffect, useState } from 'react';
import {
  apiRequest,
  clearAuthTokens,
  getAccessToken,
  getRefreshToken,
  setAuthTokens,
} from '@/lib/api/client';
import type {
  AuthTokenResponse,
  ChangePasswordRequest,
  LoginRequest,
  MeResponse,
  SystemRole,
} from './authTypes';
import { ROLE_LABELS } from './authTypes';

interface AuthContextValue {
  user: MeResponse | null;
  isAuthenticated: boolean;
  isLoading: boolean;
  login: (req: LoginRequest) => Promise<void>;
  logout: () => Promise<void>;
  changePassword: (req: ChangePasswordRequest) => Promise<void>;
  switchDevRole: (role: SystemRole) => void;
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined);

function buildStubUser(role: SystemRole, username = 'demo'): MeResponse {
  return {
    userId: `stub-${role.toLowerCase()}-001`,
    username,
    fullName: `${ROLE_LABELS[role]} User`,
    email: `${role.toLowerCase()}@velan.local`,
    role,
    departmentName: 'Valve Manufacturing',
    ...(role === 'OPERATOR' || role === 'QC' ? { sectionName: 'CNC & Turning' } : {}),
    mustChangePassword: false,
  };
}

export function AuthProvider({ children }: { children: React.ReactNode }): React.JSX.Element {
  const [user, setUser] = useState<MeResponse | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(true);

  useEffect(() => {
    const token = getAccessToken();
    if (!token) {
      setIsLoading(false);
      return;
    }
    apiRequest<MeResponse>('/api/v1/auth/me')
      .then((me) => setUser(me))
      .catch(() => {
        clearAuthTokens();
        setUser(null);
      })
      .finally(() => setIsLoading(false));
  }, []);

  const login = async (req: LoginRequest): Promise<void> => {
    const tokens = await apiRequest<AuthTokenResponse>('/api/v1/auth/login', {
      method: 'POST',
      body: req,
      skipAuth: true,
    });
    setAuthTokens(tokens);
    const me = await apiRequest<MeResponse>('/api/v1/auth/me');
    setUser(me);
  };

  const logout = async (): Promise<void> => {
    const refreshToken = getRefreshToken();
    if (refreshToken) {
      try {
        await apiRequest<void>('/api/v1/auth/logout', {
          method: 'POST',
          body: { refreshToken, allSessions: false },
        });
      } catch {
        // Proceed with local token cleanup even if server logout fails
      }
    }
    clearAuthTokens();
    setUser(null);
  };

  const changePassword = async (req: ChangePasswordRequest): Promise<void> => {
    const tokens = await apiRequest<AuthTokenResponse>('/api/v1/auth/change-password', {
      method: 'POST',
      body: req,
    });
    setAuthTokens(tokens);
  };

  const switchDevRole = (role: SystemRole): void => {
    setUser((prev) => buildStubUser(role, prev?.username ?? role.toLowerCase()));
  };

  return (
    <AuthContext.Provider
      value={{
        user,
        isAuthenticated: user !== null,
        isLoading,
        login,
        logout,
        changePassword,
        switchDevRole,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used within AuthProvider');
  }
  return ctx;
}
