import React, { createContext, useCallback, useContext, useEffect, useState } from 'react';
import {
  apiRequest,
  clearAuthTokens,
  getAccessToken,
  getRefreshToken,
  registerAuthFailureHandler,
  setAuthTokens,
  tryRefreshToken,
} from '@/lib/api/client';
import { queryClient } from '@/lib/api/queryClient';
import {
  normalizeMeResponse,
  ROLE_LABELS,
  type AuthTokenResponse,
  type BackendMeResponse,
  type ChangePasswordRequest,
  type LoginRequest,
  type MeResponse,
  type SystemRole,
} from './authTypes';

interface AuthContextValue {
  user: MeResponse | null;
  isAuthenticated: boolean;
  isLoading: boolean;
  login: (req: LoginRequest) => Promise<MeResponse>;
  logout: () => Promise<void>;
  changePassword: (req: ChangePasswordRequest) => Promise<void>;
  switchDevRole: (role: SystemRole) => void;
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined);

let initialRestorePromise: Promise<MeResponse | null> | null = null;

async function restoreSessionOnce(): Promise<MeResponse | null> {
  if (!initialRestorePromise) {
    initialRestorePromise = (async () => {
      const accessToken = getAccessToken();
      const refreshToken = getRefreshToken();

      if (!accessToken && !refreshToken) {
        return null;
      }

      if (!accessToken && refreshToken) {
        const refreshed = await tryRefreshToken();
        if (!refreshed) {
          clearAuthTokens();
          return null;
        }
      }

      try {
        const rawMe = await apiRequest<BackendMeResponse>('/api/v1/auth/me');
        return normalizeMeResponse(rawMe);
      } catch {
        clearAuthTokens();
        return null;
      }
    })().finally(() => {
      initialRestorePromise = null;
    });
  }

  return initialRestorePromise;
}

function buildStubUser(role: SystemRole, username = 'demo'): MeResponse {
  return {
    userId: `stub-${role.toLowerCase()}-001`,
    employeeCode: `EMP-${role}`,
    username,
    fullName: `${ROLE_LABELS[role]} User`,
    email: `${role.toLowerCase()}@velan.local`,
    role,
    roles: [role],
    permissions: [],
    departmentName: 'Valve Manufacturing',
    ...(role === 'OPERATOR' || role === 'QC' ? { sectionName: 'CNC & Turning' } : {}),
    mustChangePassword: false,
  };
}

export function AuthProvider({ children }: { children: React.ReactNode }): React.JSX.Element {
  const [user, setUser] = useState<MeResponse | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(true);

  const resetClientAuthState = useCallback(() => {
    clearAuthTokens();
    queryClient.clear();
    setUser(null);
  }, []);

  useEffect(() => {
    registerAuthFailureHandler(resetClientAuthState);
    return () => registerAuthFailureHandler(null);
  }, [resetClientAuthState]);

  useEffect(() => {
    let active = true;
    restoreSessionOnce()
      .then((restoredUser) => {
        if (active) {
          setUser(restoredUser);
        }
      })
      .finally(() => {
        if (active) {
          setIsLoading(false);
        }
      });

    return () => {
      active = false;
    };
  }, []);

  const login = async (req: LoginRequest): Promise<MeResponse> => {
    const tokens = await apiRequest<AuthTokenResponse>('/api/v1/auth/login', {
      method: 'POST',
      body: req,
      skipAuth: true,
    });
    setAuthTokens(tokens);
    queryClient.clear();
    const rawMe = await apiRequest<BackendMeResponse>('/api/v1/auth/me');
    const normalized = normalizeMeResponse(rawMe);
    setUser(normalized);
    return normalized;
  };

  const logout = async (): Promise<void> => {
    const refreshToken = getRefreshToken();
    if (refreshToken) {
      try {
        await apiRequest<void>('/api/v1/auth/logout', {
          method: 'POST',
          body: { refreshToken, allSessions: false },
          skipAuth: true,
        });
      } catch {
        // Proceed with local token cleanup even if server logout fails
      }
    }
    resetClientAuthState();
  };

  const changePassword = async (req: ChangePasswordRequest): Promise<void> => {
    const tokens = await apiRequest<AuthTokenResponse>('/api/v1/auth/change-password', {
      method: 'POST',
      body: req,
    });
    setAuthTokens(tokens);
    const rawMe = await apiRequest<BackendMeResponse>('/api/v1/auth/me');
    setUser(normalizeMeResponse(rawMe));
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
