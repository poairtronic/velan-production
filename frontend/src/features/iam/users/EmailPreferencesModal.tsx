import React, { useState } from 'react';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import {
  buildDefaultEmailPreferences,
  EMAIL_PREFERENCE_CATEGORIES,
  getEmailPreferences,
  saveEmailPreferences,
  type EmailDeliveryFrequency,
} from '@/features/iam/emailPreferencesStub';
import type { UserSummaryItem } from '@/lib/api/iam';

interface EmailPreferencesModalProps {
  user: UserSummaryItem;
  onClose: () => void;
  onSaved: (message: string) => void;
}

const FREQUENCY_OPTIONS: { value: EmailDeliveryFrequency; label: string; desc: string }[] = [
  { value: 'INSTANT', label: 'Instant', desc: 'Send each alert as events happen' },
  { value: 'DAILY_DIGEST', label: 'Daily Digest', desc: 'Bundle alerts into one summary' },
  { value: 'OFF', label: 'Paused', desc: 'Temporarily pause all email alerts' },
];

export function EmailPreferencesModal({
  user,
  onClose,
  onSaved,
}: EmailPreferencesModalProps): React.JSX.Element {
  const initial = getEmailPreferences(user.id);
  const [frequency, setFrequency] = useState<EmailDeliveryFrequency>(initial.frequency);
  const [enabledKeys, setEnabledKeys] = useState<Record<string, boolean>>(initial.enabledKeys);
  const [lastUpdated, setLastUpdated] = useState<string | null>(initial.updatedAt);

  const toggleItem = (key: string): void => {
    setEnabledKeys((prev) => ({ ...prev, [key]: !prev[key] }));
  };

  const handleReset = (): void => {
    const defaults = buildDefaultEmailPreferences();
    setFrequency(defaults.frequency);
    setEnabledKeys(defaults.enabledKeys);
  };

  const handleSave = (): void => {
    const saved = saveEmailPreferences(user.id, { frequency, enabledKeys });
    setLastUpdated(saved.updatedAt);
    onSaved(`Email preferences saved locally for ${user.name} (preview mode).`);
    onClose();
  };

  const isPaused = frequency === 'OFF';

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-end bg-slate-900/50 backdrop-blur-[1px]"
      role="dialog"
      aria-modal="true"
      aria-labelledby="email-prefs-title"
    >
      <div className="flex h-full w-full max-w-xl flex-col border-l border-outline-variant/40 bg-surface shadow-2xl">
        {/* Header */}
        <div className="flex items-start justify-between border-b border-outline-variant/40 px-6 py-4">
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <span className="material-symbols-outlined text-[20px] text-primary-container">mail</span>
              <h2 id="email-prefs-title" className="text-lg font-semibold text-on-surface">
                Email Preferences
              </h2>
              <Badge variant="warning">Preview UI</Badge>
            </div>
            <p className="text-xs text-on-surface-variant">
              {user.name} · {user.email ?? 'No email address on file'}
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close"
            className="rounded-lg p-1.5 text-on-surface-variant hover:bg-surface-container-high hover:text-on-surface"
          >
            <span className="material-symbols-outlined text-[20px]">close</span>
          </button>
        </div>

        {/* Body */}
        <div className="flex-1 space-y-5 overflow-y-auto px-6 py-4">
          <div className="flex items-start gap-2.5 rounded-lg border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-xs text-amber-900">
            <span className="material-symbols-outlined mt-0.5 text-[16px] text-amber-700">info</span>
            <div>
              <strong>Email notification backend not yet connected.</strong> Selections are saved
              locally in this browser via a stub adapter so you can review the UI and wire up the API
              later.
            </div>
          </div>

          {!user.email && (
            <div className="rounded-lg border border-outline-variant/50 bg-surface-container-low px-3.5 py-2 text-xs text-on-surface-variant">
              This user does not have an email address configured. Add one via <strong>Edit</strong>{' '}
              before enabling live delivery later.
            </div>
          )}

          {/* Frequency Selector */}
          <div className="space-y-2">
            <div className="text-xs font-bold uppercase tracking-wider text-on-surface-variant">
              Delivery Frequency
            </div>
            <div className="grid grid-cols-1 gap-2 sm:grid-cols-3">
              {FREQUENCY_OPTIONS.map((opt) => {
                const active = frequency === opt.value;
                return (
                  <button
                    key={opt.value}
                    type="button"
                    onClick={() => setFrequency(opt.value)}
                    className={`rounded-lg border p-2.5 text-left transition-colors ${
                      active
                        ? 'border-primary-container bg-primary-container/5 text-on-surface'
                        : 'border-outline-variant/40 bg-surface text-on-surface-variant hover:bg-surface-container-low'
                    }`}
                  >
                    <div className="text-xs font-semibold">{opt.label}</div>
                    <div className="mt-0.5 text-[11px] opacity-80">{opt.desc}</div>
                  </button>
                );
              })}
            </div>
          </div>

          {/* Categories */}
          <div className={`space-y-3 ${isPaused ? 'opacity-55' : ''}`}>
            {EMAIL_PREFERENCE_CATEGORIES.map((category) => (
              <div
                key={category.id}
                className="overflow-hidden rounded-xl border border-outline-variant/40 bg-surface"
              >
                <div className="border-b border-outline-variant/30 bg-surface-container-low/70 px-4 py-2.5">
                  <div className="text-xs font-semibold text-on-surface">{category.title}</div>
                  <div className="text-[11px] text-on-surface-variant">{category.description}</div>
                </div>
                <div className="divide-y divide-outline-variant/30">
                  {category.items.map((item) => {
                    const checked = Boolean(enabledKeys[item.key]);
                    return (
                      <label
                        key={item.key}
                        className="flex cursor-pointer items-center justify-between gap-4 px-4 py-3 hover:bg-surface-container-low/30"
                      >
                        <div>
                          <div className="text-sm font-medium text-on-surface">{item.label}</div>
                          <div className="text-xs text-on-surface-variant">{item.description}</div>
                        </div>
                        <button
                          type="button"
                          role="switch"
                          aria-checked={checked}
                          disabled={isPaused}
                          onClick={() => toggleItem(item.key)}
                          className={`relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition-colors ${
                            checked && !isPaused ? 'bg-primary-container' : 'bg-slate-300'
                          } ${isPaused ? 'cursor-not-allowed' : ''}`}
                        >
                          <span
                            className={`inline-block h-3.5 w-3.5 rounded-full bg-white shadow transition-transform ${
                              checked && !isPaused ? 'translate-x-4.5' : 'translate-x-1'
                            }`}
                          />
                        </button>
                      </label>
                    );
                  })}
                </div>
              </div>
            ))}
          </div>

          {lastUpdated && (
            <p className="text-[11px] text-on-surface-variant">
              Last saved locally: {new Date(lastUpdated).toLocaleString()}
            </p>
          )}
        </div>

        {/* Footer */}
        <div className="flex items-center justify-between border-t border-outline-variant/40 bg-surface px-6 py-3.5">
          <Button type="button" variant="outline" size="sm" onClick={handleReset}>
            Reset Defaults
          </Button>
          <div className="flex items-center gap-2">
            <Button type="button" variant="outline" onClick={onClose}>
              Cancel
            </Button>
            <Button type="button" onClick={handleSave}>
              Save Preferences
            </Button>
          </div>
        </div>
      </div>
    </div>
  );
}
