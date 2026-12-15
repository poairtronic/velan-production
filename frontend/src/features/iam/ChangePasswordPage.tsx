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
            <input
              className="w-full h-11 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50"
              type="password"
              value={currentPassword}
              onChange={(e) => setCurrentPassword(e.target.value)}
              required
            />
          </div>
          <div>
            <label className="block font-semibold mb-1">New Password</label>
            <input
              className="w-full h-11 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50"
              type="password"
              value={newPassword}
              onChange={(e) => setNewPassword(e.target.value)}
              required
            />
          </div>
          <div>
            <label className="block font-semibold mb-1">Confirm New Password</label>
            <input
              className="w-full h-11 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50"
              type="password"
              value={confirmPassword}
              onChange={(e) => setConfirmPassword(e.target.value)}
              required
            />
          </div>

          <div className="p-3 rounded-lg bg-surface-container-low text-on-surface-variant space-y-1">
            <div className="font-semibold text-on-surface">Password Policy</div>
            <div>Minimum 8–72 characters • Letter &amp; numeric digit required • Logged in Audit Trail.</div>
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
