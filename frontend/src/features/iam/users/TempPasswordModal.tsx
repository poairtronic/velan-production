import React, { useState } from 'react';
import { Button } from '@/components/ui/button';

interface TempPasswordModalProps {
  title: string;
  username: string;
  temporaryPassword: string;
  onClose: () => void;
}

export function TempPasswordModal({
  title,
  username,
  temporaryPassword,
  onClose,
}: TempPasswordModalProps): React.JSX.Element {
  const [copied, setCopied] = useState(false);

  const handleCopy = async (): Promise<void> => {
    try {
      await navigator.clipboard.writeText(temporaryPassword);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 2000);
    } catch {
      // Clipboard API may be unavailable on non-HTTPS origins.
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-[1px]"
      role="dialog"
      aria-modal="true"
      aria-labelledby="temp-pwd-title"
    >
      <div className="w-full max-w-md rounded-xl border border-outline-variant/40 bg-surface shadow-xl">
        <div className="flex items-start justify-between border-b border-outline-variant/40 px-5 py-4">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 items-center justify-center rounded-lg bg-amber-100 text-amber-800">
              <span className="material-symbols-outlined text-[20px]">key</span>
            </div>
            <div>
              <h2 id="temp-pwd-title" className="text-base font-semibold text-on-surface">
                {title}
              </h2>
              <p className="text-xs text-on-surface-variant">Account: @{username}</p>
            </div>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close"
            className="rounded-lg p-1 text-on-surface-variant hover:bg-surface-container-high hover:text-on-surface"
          >
            <span className="material-symbols-outlined text-[18px]">close</span>
          </button>
        </div>

        <div className="space-y-4 px-5 py-4">
          <div className="rounded-lg border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-900">
            <strong>Copy this password now.</strong> For security, it will not be displayed again. The user
            will be required to set a new password at their next login.
          </div>

          <div className="flex items-center gap-2">
            <code className="flex-1 select-all rounded-lg border border-outline-variant/50 bg-surface-container-low px-3 py-2.5 font-mono text-sm font-semibold tracking-wider text-on-surface">
              {temporaryPassword}
            </code>
            <Button type="button" variant="outline" size="sm" onClick={() => void handleCopy()}>
              <span className="material-symbols-outlined mr-1 text-[16px]">
                {copied ? 'check' : 'content_copy'}
              </span>
              {copied ? 'Copied' : 'Copy'}
            </Button>
          </div>
        </div>

        <div className="flex justify-end border-t border-outline-variant/40 px-5 py-3">
          <Button type="button" onClick={onClose}>
            Done
          </Button>
        </div>
      </div>
    </div>
  );
}
