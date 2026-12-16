import React, { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiError } from '@/lib/api/client';
import { useAuth } from './AuthContext';

export function ChangePasswordPage(): React.JSX.Element {
  const { changePassword, user } = useAuth();
  const navigate = useNavigate();
  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [showCurrent, setShowCurrent] = useState(false);
  const [showNew, setShowNew] = useState(false);
  const [showConfirm, setShowConfirm] = useState(false);

  const hasMinMax = newPassword.length >= 8 && newPassword.length <= 72;
  const hasUpper = /[A-Z]/.test(newPassword);
  const hasLower = /[a-z]/.test(newPassword);
  const hasDigit = /\d/.test(newPassword);
  const metCount = [hasMinMax, hasUpper, hasLower, hasDigit].filter(Boolean).length;
  const strengthLabel = metCount <= 2 ? 'Weak' : metCount === 3 ? 'Medium' : 'Strong';
  const strengthColor = metCount <= 2 ? 'text-error' : metCount === 3 ? 'text-amber-600' : 'text-emerald-600';
  const [status, setStatus] = useState<'idle' | 'saved' | 'error'>('idle');
  const [errorMsg, setErrorMsg] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const handleSubmit = async (e: React.FormEvent): Promise<void> => {
    e.preventDefault();
    if (newPassword !== confirmPassword) {
      setStatus('error');
      setErrorMsg('New password and confirmation do not match.');
      return;
    }
    setSubmitting(true);
    setStatus('idle');
    try {
      await changePassword({ currentPassword, newPassword });
      setStatus('saved');
      setCurrentPassword('');
      setNewPassword('');
      setConfirmPassword('');
      window.showToast?.('Password updated successfully');
      navigate('/', { replace: true });
    } catch (err) {
      setStatus('error');
      setErrorMsg(err instanceof ApiError ? err.message : 'Failed to update password.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="bg-surface font-body text-sm text-on-surface min-h-[calc(100vh-3.5rem)] flex items-center justify-center p-6">
      <div className="w-full max-w-md bg-surface-container-lowest rounded-2xl border border-outline-variant/40 p-8 space-y-6 shadow-sm">
        <div className="flex items-center justify-between">
          <div>
            <h1 className="text-xl font-bold">Change Password</h1>
            <p className="text-xs text-on-surface-variant mt-1">Velan Production MES Account Security</p>
          </div>
          <span className="material-symbols-outlined text-[24px] text-secondary">lock_reset</span>
        </div>

        <form onSubmit={handleSubmit} className="space-y-4 text-xs">
          {status === 'error' && (
            <div className="p-3 rounded-lg bg-error-container text-on-error-container font-semibold">
              {errorMsg}
            </div>
          )}
          {status === 'saved' && (
            <div className="p-3 rounded-lg bg-secondary-container text-on-secondary-container font-semibold">
              Password updated successfully.
            </div>
          )}

          <div>
            <label className="block font-semibold mb-1">Current Password</label>
            <div className="relative">
              <input
                className="w-full h-11 px-3 pr-10 rounded-lg bg-surface-container-low border border-outline-variant/50"
                type={showCurrent ? 'text' : 'password'}
                value={currentPassword}
                onChange={(e) => setCurrentPassword(e.target.value)}
                required
              />
              <button
                type="button"
                aria-label="Toggle current password visibility"
                onClick={() => setShowCurrent((v) => !v)}
                className="absolute right-3 top-1/2 -translate-y-1/2 text-on-surface-variant hover:text-on-surface"
              >
                <span className="material-symbols-outlined text-[18px]">
                  {showCurrent ? 'visibility_off' : 'visibility'}
                </span>
              </button>
            </div>
          </div>
          <div>
            <label className="block font-semibold mb-1">New Password</label>
            <div className="relative">
              <input
                className="w-full h-11 px-3 pr-10 rounded-lg bg-surface-container-low border border-outline-variant/50"
                type={showNew ? 'text' : 'password'}
                value={newPassword}
                onChange={(e) => setNewPassword(e.target.value)}
                required
              />
              <button
                type="button"
                aria-label="Toggle new password visibility"
                onClick={() => setShowNew((v) => !v)}
                className="absolute right-3 top-1/2 -translate-y-1/2 text-on-surface-variant hover:text-on-surface"
              >
                <span className="material-symbols-outlined text-[18px]">
                  {showNew ? 'visibility_off' : 'visibility'}
                </span>
              </button>
            </div>
          </div>
          <div>
            <label className="block font-semibold mb-1">Confirm New Password</label>
            <div className="relative">
              <input
                className="w-full h-11 px-3 pr-10 rounded-lg bg-surface-container-low border border-outline-variant/50"
                type={showConfirm ? 'text' : 'password'}
                value={confirmPassword}
                onChange={(e) => setConfirmPassword(e.target.value)}
                required
              />
              <button
                type="button"
                aria-label="Toggle confirm password visibility"
                onClick={() => setShowConfirm((v) => !v)}
                className="absolute right-3 top-1/2 -translate-y-1/2 text-on-surface-variant hover:text-on-surface"
              >
                <span className="material-symbols-outlined text-[18px]">
                  {showConfirm ? 'visibility_off' : 'visibility'}
                </span>
              </button>
            </div>
          </div>

          <div className="p-3 rounded-lg bg-surface-container-low text-on-surface-variant space-y-1.5 text-xs">
            <div className="flex items-center justify-between font-semibold text-on-surface">
              <span>Password Policy</span>
              {newPassword.length > 0 && <span className={strengthColor}>Strength: {strengthLabel}</span>}
            </div>
            <ul className="space-y-1">
              <li className={hasMinMax ? 'text-emerald-600' : ''}>{hasMinMax ? '✓' : '○'} 8–72 characters</li>
              <li className={hasUpper ? 'text-emerald-600' : ''}>{hasUpper ? '✓' : '○'} At least one uppercase letter (A–Z)</li>
              <li className={hasLower ? 'text-emerald-600' : ''}>{hasLower ? '✓' : '○'} At least one lowercase letter (a–z)</li>
              <li className={hasDigit ? 'text-emerald-600' : ''}>{hasDigit ? '✓' : '○'} At least one number (0–9)</li>
            </ul>
          </div>

          <button
            disabled={submitting}
            className="w-full h-12 rounded-lg bg-primary-container text-on-primary font-semibold text-sm disabled:opacity-60"
            type="submit"
          >
            {submitting ? 'Updating...' : 'Update Password'}
          </button>

          {!user?.mustChangePassword && (
            <button
              type="button"
              onClick={() => navigate('/')}
              className="w-full h-10 rounded-lg bg-surface-container-high font-semibold text-xs text-on-surface"
            >
              Back to Dashboard
            </button>
          )}
        </form>
      </div>
    </div>
  );
}
