import { env } from '@/lib/env';
import type { AuthTokenResponse } from '@/features/iam/authTypes';

const ACCESS_TOKEN_KEY = 'vp_access_token';
const REFRESH_TOKEN_KEY = 'vp_refresh_token';

export class NetworkError extends Error {
  constructor(message = 'Cannot reach the server') {
    super(message);
    this.name = 'NetworkError';
  }
}

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly details?: unknown;

  constructor(status: number, code: string, message: string, details?: unknown) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.details = details;
  }
}

export function getAccessToken(): string | null {
  return localStorage.getItem(ACCESS_TOKEN_KEY);
}

export function getRefreshToken(): string | null {
  return localStorage.getItem(REFRESH_TOKEN_KEY);
}

export function setAuthTokens(tokens: Pick<AuthTokenResponse, 'accessToken' | 'refreshToken'>): void {
  if (!tokens.accessToken || !tokens.refreshToken) {
    return;
  }
  localStorage.setItem(ACCESS_TOKEN_KEY, tokens.accessToken);
  localStorage.setItem(REFRESH_TOKEN_KEY, tokens.refreshToken);
}

export function clearAuthTokens(): void {
  localStorage.removeItem(ACCESS_TOKEN_KEY);
  localStorage.removeItem(REFRESH_TOKEN_KEY);
}

/**
 * Checks locally whether a JWT access token is expired or within {@code skewMs} of expiry.
 * Never throws; returns false for non-JWT or unparseable tokens so the server remains authoritative.
 */
function isJwtExpiredOrExpiring(token: string, skewMs = 30_000): boolean {
  const parts = token.split('.');
  if (parts.length !== 3 || !parts[1]) {
    return false;
  }
  try {
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/');
    const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, '=');
    const payload = JSON.parse(atob(padded)) as { exp?: unknown };
    if (typeof payload.exp !== 'number') {
      return false;
    }
    return payload.exp * 1000 <= Date.now() + skewMs;
  } catch {
    return false;
  }
}

let refreshPromise: Promise<boolean> | null = null;
let onAuthFailureHandler: (() => void) | null = null;

export function registerAuthFailureHandler(handler: (() => void) | null): void {
  onAuthFailureHandler = handler;
}

export function buildApiUrl(path: string): string {
  const base = env.apiBaseUrl.replace(/\/+$/, '');
  const normalizedBase =
    path.startsWith('/api/v1') && base.endsWith('/api/v1')
      ? base.slice(0, -'/api/v1'.length)
      : base;
  return `${normalizedBase}${path}`;
}

export async function tryRefreshToken(): Promise<boolean> {
  const refreshToken = getRefreshToken();
  if (!refreshToken) {
    return false;
  }

  if (!refreshPromise) {
    refreshPromise = (async () => {
      try {
        const res = await fetch(buildApiUrl('/api/v1/auth/refresh'), {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ refreshToken }),
        });
        if (!res.ok) {
          clearAuthTokens();
          return false;
        }
        const data = (await res.json()) as AuthTokenResponse;
        if (!data.accessToken || !data.refreshToken) {
          clearAuthTokens();
          return false;
        }
        setAuthTokens(data);
        return true;
      } catch {
        clearAuthTokens();
        return false;
      } finally {
        refreshPromise = null;
      }
    })();
  }

  return refreshPromise;
}

async function parseError(res: Response): Promise<ApiError> {
  let code = `HTTP_${res.status}`;
  let message = res.statusText || 'Request failed';
  let details: unknown;

  try {
    const body = (await res.json()) as Record<string, unknown>;
    if (typeof body.code === 'string') code = body.code;
    if (typeof body.errorCode === 'string') code = body.errorCode;
    if (typeof body.message === 'string') message = body.message;
    details = body;
  } catch {
    // Non-JSON error body
  }

  return new ApiError(res.status, code, message, details);
}

export interface PageResult<T> {
  items?: T[];
  page?: number;
  size?: number;
  totalElements?: number;
  totalPages?: number;
}

/**
 * Normalizes endpoints that return either a raw array or a backend PageResult wrapper.
 */
export function unwrapList<T>(data: T[] | PageResult<T> | undefined): T[] {
  if (Array.isArray(data)) {
    return data;
  }
  return Array.isArray(data?.items) ? data.items : [];
}

export interface RequestOptions extends Omit<RequestInit, 'body'> {
  body?: unknown;
  skipAuth?: boolean;
  skipAuthRefresh?: boolean;
}

const AUTH_NO_REFRESH_PATHS = new Set([
  '/api/v1/auth/login',
  '/api/v1/auth/refresh',
  '/api/v1/auth/logout',
]);

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const { body, skipAuth = false, skipAuthRefresh = false, headers: customHeaders, ...rest } = options;

  // Proactively refresh an expired/expiring access token before calling protected endpoints
  // so DevTools doesn't log a noisy 401 before the retry-on-401 fallback succeeds.
  const canRefreshBeforeSend =
    !skipAuth &&
    !skipAuthRefresh &&
    !AUTH_NO_REFRESH_PATHS.has(path) &&
    Boolean(getRefreshToken());
  if (canRefreshBeforeSend) {
    const currentAccess = getAccessToken();
    if (!currentAccess || isJwtExpiredOrExpiring(currentAccess)) {
      const refreshed = await tryRefreshToken();
      if (!refreshed) {
        clearAuthTokens();
        onAuthFailureHandler?.();
        throw new ApiError(401, 'ERR_UNAUTHORIZED', 'Session expired. Please sign in again.');
      }
    }
  }

  const buildHeaders = (): HeadersInit => {
    const h: Record<string, string> = {
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      ...(customHeaders as Record<string, string> | undefined),
    };
    if (!skipAuth) {
      const token = getAccessToken();
      if (token) {
        h.Authorization = `Bearer ${token}`;
      }
    }
    return h;
  };

  const url = buildApiUrl(path);
  let res: Response;
  try {
    res = await fetch(url, {
      ...rest,
      headers: buildHeaders(),
      ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
    });
  } catch (err) {
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw err;
    }
    throw new NetworkError('Cannot reach the server');
  }

  const canAttemptRefresh =
    res.status === 401 &&
    !skipAuth &&
    !skipAuthRefresh &&
    !AUTH_NO_REFRESH_PATHS.has(path) &&
    Boolean(getRefreshToken());

  if (canAttemptRefresh) {
    const refreshed = await tryRefreshToken();
    if (refreshed) {
      res = await fetch(url, {
        ...rest,
        headers: buildHeaders(),
        ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
      });
    } else {
      clearAuthTokens();
      onAuthFailureHandler?.();
      throw await parseError(res);
    }
  } else if (res.status === 401 && !skipAuth) {
    clearAuthTokens();
    onAuthFailureHandler?.();
  }

  if (!res.ok) {
    throw await parseError(res);
  }

  if (
    res.status === 204 ||
    res.status === 205 ||
    res.headers.get('content-length') === '0'
  ) {
    return undefined as T;
  }

  const text = await res.text();
  if (!text.trim()) {
    return undefined as T;
  }

  return JSON.parse(text) as T;
}
