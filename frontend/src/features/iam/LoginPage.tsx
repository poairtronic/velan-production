import React, { useState } from 'react';
import { Link, Navigate, useLocation, useNavigate } from 'react-router-dom';
import { ApiError, NetworkError } from '@/lib/api/client';
import { useAuth } from './AuthContext';

export function LoginPage(): React.JSX.Element {
  const { login, isAuthenticated, isLoading, user } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [loginId, setLoginId] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  const fromState = (location.state as { from?: { pathname?: string; search?: string } } | null)?.from;
  const redirectTarget = fromState?.pathname
    ? `${fromState.pathname}${fromState.search ?? ''}`
    : '/';

  if (!isLoading && isAuthenticated) {
    return <Navigate to={user?.mustChangePassword ? '/change-password' : redirectTarget} replace />;
  }

  const handleSubmit = async (e: React.FormEvent): Promise<void> => {
    e.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      const signedInUser = await login({ login: loginId.trim(), password });
      navigate(signedInUser.mustChangePassword ? '/change-password' : redirectTarget, { replace: true });
    } catch (err) {
      if (err instanceof NetworkError) {
        setError('Cannot reach the server');
      } else {
        setError(err instanceof ApiError ? err.message : 'Unable to sign in. Check your credentials.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  const quickFillAdmin = (): void => {
    setLoginId('admin');
    setPassword('VelanAdmin1');
    setError(null);
  };

  return (
    <div className="bg-surface font-body text-sm text-on-surface min-h-screen flex items-center justify-center p-6">
      <div className="w-full max-w-md bg-surface-container-lowest rounded-2xl border border-outline-variant/40 p-8 space-y-6 shadow-sm">
        <div className="flex items-center justify-between">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-xl bg-primary-container text-on-primary flex items-center justify-center font-bold">
              VP
            </div>
            <div>
              <h1 className="text-xl font-bold">Velan Production</h1>
              <p className="text-xs text-on-surface-variant">Manufacturing Execution System (MES)</p>
            </div>
          </div>
          <span className="px-2 py-0.5 rounded bg-secondary-container text-on-secondary-container text-[10px] font-bold uppercase">
            6-Role Auth
          </span>
        </div>

        <form onSubmit={handleSubmit} className="space-y-4 text-xs">
          {error && (
            <div className="p-3 rounded-lg bg-error-container text-on-error-container font-semibold">
              {error}
            </div>
          )}

          <div>
            <label className="block font-semibold mb-1">Employee ID / Email</label>
            <input
              value={loginId}
              onChange={(e) => setLoginId(e.target.value)}
              className="w-full h-11 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 focus:outline-none focus-visible:ring-2 focus-visible:ring-primary"
              type="text"
              placeholder="admin"
              autoComplete="username"
              required
            />
          </div>

          <div>
            <label className="block font-semibold mb-1">Password</label>
            <div className="relative">
              <input
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                className="w-full h-11 px-3 pr-10 rounded-lg bg-surface-container-low border border-outline-variant/50 focus:outline-none focus-visible:ring-2 focus-visible:ring-primary"
                type={showPassword ? 'text' : 'password'}
                placeholder="Enter password"
                autoComplete="current-password"
                required
              />
              <button
                type="button"
                onClick={() => setShowPassword((prev) => !prev)}
                aria-label={showPassword ? 'Hide password' : 'Show password'}
                className="absolute right-3 top-2.5 text-on-surface-variant hover:text-on-surface"
              >
                <span className="material-symbols-outlined text-[18px]">
                  {showPassword ? 'visibility_off' : 'visibility'}
                </span>
              </button>
            </div>
          </div>

          <button
            disabled={submitting}
            className="w-full h-12 rounded-lg bg-primary-container text-on-primary font-semibold text-sm hover:opacity-95 disabled:opacity-60"
            type="submit"
          >
            {submitting ? 'Signing In...' : 'Sign In to Velan Production'}
          </button>
        </form>

        <div className="p-3 rounded-lg bg-surface-container-low border border-outline-variant/30 text-xs text-on-surface-variant flex items-start gap-2">
          <span className="material-symbols-outlined text-[16px] text-secondary mt-0.5">
            admin_panel_settings
          </span>
          <div>
            <strong className="text-on-surface">Forgot password?</strong> Self-service reset is disabled for
            shop-floor security. Contact your <strong className="text-on-surface">Admin</strong> to issue a
            temporary password reset, or{' '}
            <Link className="text-secondary font-semibold underline" to="/change-password">
              Change Password
            </Link>{' '}
            after sign-in.
          </div>
        </div>

        <details className="rounded-lg border border-outline-variant/40 bg-surface-container-low p-3 text-xs">
          <summary className="font-semibold text-on-surface cursor-pointer flex items-center justify-between list-none">
            <span>Dev Quick-Fill Helpers (DEV PREVIEW ONLY)</span>
            <span className="material-symbols-outlined text-[16px]">expand_more</span>
          </summary>
          <div className="mt-3 grid grid-cols-3 gap-2">
            {(['Admin', 'PM', 'Designer', 'Operator', 'QC', 'Management'] as const).map((roleLabel) => (
              <button
                key={roleLabel}
                onClick={quickFillAdmin}
                className="px-2 py-1.5 rounded bg-surface-container-lowest border border-outline-variant/40 font-semibold hover:bg-secondary-container"
                type="button"
              >
                {roleLabel}
              </button>
            ))}
          </div>
        </details>
      </div>
    </div>
  );
}
