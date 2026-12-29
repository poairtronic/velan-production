import React, { useState } from 'react';
import { AlertTriangle, ArrowLeftRight, KeyRound, X } from 'lucide-react';
import { Button } from '@/components/ui/button';

export type ConfirmTone = 'primary' | 'warning' | 'destructive';

interface ConfirmActionModalProps {
  title: string;
  description: string;
  impactNotice?: string | undefined;
  confirmLabel: string;
  tone?: ConfirmTone | undefined;
  isSubmitting?: boolean | undefined;
  error?: string | null | undefined;
  showReason?: boolean | undefined;
  reasonPlaceholder?: string | undefined;
  onConfirm: (reason: string) => void;
  onCancel: () => void;
}

export function ConfirmActionModal({
  title,
  description,
  impactNotice,
  confirmLabel,
  tone = 'primary',
  isSubmitting = false,
  error = null,
  showReason = true,
  reasonPlaceholder = 'Optional audit note (e.g. ticket #, role transfer, offboarding)...',
  onConfirm,
  onCancel,
}: ConfirmActionModalProps): React.JSX.Element {
  const [reason, setReason] = useState('');

  const icon =
    tone === 'destructive' ? (
      <AlertTriangle className="h-4 w-4" />
    ) : tone === 'warning' ? (
      <KeyRound className="h-4 w-4" />
    ) : (
      <ArrowLeftRight className="h-4 w-4" />
    );

  const iconStyle =
    tone === 'destructive'
      ? 'bg-red-100 text-red-700'
      : tone === 'warning'
        ? 'bg-amber-100 text-amber-800'
        : 'bg-surface-container-high text-on-surface';

  const buttonVariant = tone === 'destructive' ? 'destructive' : 'default';

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-[1px]"
      role="dialog"
      aria-modal="true"
      aria-labelledby="confirm-modal-title"
    >
      <div className="w-full max-w-md rounded-xl border border-outline-variant/40 bg-surface shadow-xl">
        <div className="flex items-start justify-between border-b border-outline-variant/40 px-5 py-4">
          <div className="flex items-center gap-2.5">
            <div className={`flex h-9 w-9 shrink-0 items-center justify-center rounded-lg ${iconStyle}`}>
              {icon}
            </div>
            <h2 id="confirm-modal-title" className="text-base font-semibold text-on-surface">
              {title}
            </h2>
          </div>
          <button
            type="button"
            onClick={onCancel}
            disabled={isSubmitting}
            aria-label="Close"
            className="rounded-lg p-1 text-on-surface-variant hover:bg-surface-container-high hover:text-on-surface disabled:opacity-50"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="space-y-3.5 px-5 py-4 text-sm">
          <p className="text-on-surface">{description}</p>

          {impactNotice && (
            <div
              className={`rounded-lg border px-3.5 py-2.5 text-xs ${
                tone === 'destructive'
                  ? 'border-red-200 bg-red-50 text-red-800'
                  : 'border-amber-200 bg-amber-50 text-amber-900'
              }`}
            >
              {impactNotice}
            </div>
          )}

          {showReason && (
            <div className="space-y-1.5">
              <div className="flex items-center justify-between text-xs">
                <label htmlFor="confirm-reason" className="font-medium text-on-surface-variant">
                  Audit reason (optional)
                </label>
                <span className="text-[11px] text-on-surface-variant">{reason.length}/255</span>
              </div>
              <textarea
                id="confirm-reason"
                value={reason}
                onChange={(e) => setReason(e.target.value.slice(0, 255))}
                rows={2}
                placeholder={reasonPlaceholder}
                className="w-full rounded-lg border border-outline-variant/60 bg-surface px-3 py-2 text-xs text-on-surface placeholder:text-on-surface-variant/70 focus:border-primary-container focus:outline-none focus:ring-1 focus:ring-primary-container"
              />
            </div>
          )}

          {error && (
            <div className="rounded-lg border border-error/30 bg-error/10 px-3 py-2 text-xs text-error">
              {error}
            </div>
          )}
        </div>

        <div className="flex justify-end gap-2 border-t border-outline-variant/40 px-5 py-3">
          <Button type="button" variant="outline" onClick={onCancel} disabled={isSubmitting}>
            Cancel
          </Button>
          <Button
            type="button"
            variant={buttonVariant}
            onClick={() => onConfirm(reason.trim())}
            disabled={isSubmitting}
          >
            {isSubmitting ? 'Working...' : confirmLabel}
          </Button>
        </div>
      </div>
    </div>
  );
}
