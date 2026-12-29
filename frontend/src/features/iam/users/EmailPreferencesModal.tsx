import React, { useEffect, useState } from 'react';
import { Info, Mail, X } from 'lucide-react';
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
  { value: 'INSTANT', label: 'Instant', desc: 'Send each alert immediately' },
  { value: 'DAILY_DIGEST', label: 'Daily Digest', desc: 'Bundle into one summary' },
  { value: 'OFF', label: 'Paused', desc: 'Pause all email alerts' },
];

export function EmailPreferencesModal({
  user,
  onClose,
  onSaved,
}: EmailPreferencesModalProps): React.JSX.Element {
  const [frequency, setFrequency] = useState<EmailDeliveryFrequency>('DAILY_DIGEST');
  const [enabledKeys, setEnabledKeys] = useState<Record<string, boolean>>({});
  const [lastUpdated, setLastUpdated] = useState<string | null>(null);

  useEffect(() => {
    const initial = getEmailPreferences(user.id);
    setFrequency(initial.frequency);
    setEnabledKeys(initial.enabledKeys);
    setLastUpdated(initial.updatedAt);
  }, [user.id]);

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
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-[2px]"
      role="dialog"
      aria-modal="true"
      aria-labelledby="email-prefs-title"
    >
      <div className="flex max-h-[90vh] w-full max-w-2xl flex-col overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-2xl">
        {/* Header */}
        <div className="flex items-start justify-between border-b border-slate-100 px-6 py-4">
          <div>
            <div className="flex items-center gap-2.5">
              <Mail className="h-5 w-5 text-purple-600" />
              <h2 id="email-prefs-title" className="text-xl font-bold text-slate-900">
                Email Preferences
              </h2>
              <span className="rounded-full border border-purple-200 bg-purple-50 px-2.5 py-0.5 text-[10px] font-bold uppercase tracking-wide text-purple-700">
                Preview UI
              </span>
            </div>
            <p className="mt-1 text-sm text-slate-500">
              {user.name} ({user.email ?? `@${user.login}`})
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close"
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {/* Body */}
        <div className="flex-1 space-y-4 overflow-y-auto bg-slate-50/50 px-6 py-4">
          <div className="flex items-start gap-2.5 rounded-xl border border-amber-200 bg-amber-50 px-4 py-2.5 text-xs text-amber-900">
            <Info className="mt-0.5 h-4 w-4 shrink-0 text-amber-700" />
            <div>
              <strong>Email notification backend not yet connected.</strong> Preferences are saved
              locally in this browser via a stub adapter so you can connect the API later.
            </div>
          </div>

          <div className="space-y-2">
            <div className="text-xs font-bold uppercase tracking-wider text-slate-500">
              Delivery Frequency
            </div>
            <div className="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
              {FREQUENCY_OPTIONS.map((opt) => {
                const active = frequency === opt.value;
                return (
                  <button
                    key={opt.value}
                    type="button"
                    onClick={() => setFrequency(opt.value)}
                    className={`rounded-xl border p-3 text-left transition-all ${
                      active
                        ? 'border-purple-500 bg-purple-50 text-purple-900 shadow-sm'
                        : 'border-slate-200 bg-white text-slate-700 hover:bg-slate-50'
                    }`}
                  >
                    <div className="text-xs font-bold">{opt.label}</div>
                    <div className="mt-0.5 text-[11px] opacity-80">{opt.desc}</div>
                  </button>
                );
              })}
            </div>
          </div>

          <div className={`space-y-3 ${isPaused ? 'opacity-55' : ''}`}>
            {EMAIL_PREFERENCE_CATEGORIES.map((category) => (
              <div
                key={category.id}
                className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm"
              >
                <div className="border-b border-slate-100 bg-slate-50/80 px-4 py-2.5">
                  <div className="text-xs font-bold uppercase tracking-wider text-slate-600">
                    {category.title}
                  </div>
                  <div className="text-[11px] text-slate-500">{category.description}</div>
                </div>
                <div className="divide-y divide-slate-100">
                  {category.items.map((item) => {
                    const checked = Boolean(enabledKeys[item.key]);
                    return (
                      <label
                        key={item.key}
                        className="flex cursor-pointer items-center justify-between gap-4 px-4 py-3 hover:bg-slate-50/60"
                      >
                        <div>
                          <div className="text-sm font-semibold text-slate-900">{item.label}</div>
                          <div className="text-xs text-slate-500">{item.description}</div>
                        </div>
                        <button
                          type="button"
                          role="switch"
                          aria-checked={checked}
                          disabled={isPaused}
                          onClick={() => toggleItem(item.key)}
                          className={`relative inline-flex h-6 w-11 shrink-0 items-center rounded-full transition-colors ${
                            checked && !isPaused ? 'bg-purple-600' : 'bg-slate-300'
                          } ${isPaused ? 'cursor-not-allowed' : ''}`}
                        >
                          <span
                            className={`inline-block h-4 w-4 rounded-full bg-white shadow transition-transform ${
                              checked && !isPaused ? 'translate-x-6' : 'translate-x-1'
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
            <p className="text-[11px] text-slate-400">
              Last saved locally: {new Date(lastUpdated).toLocaleString()}
            </p>
          )}
        </div>

        {/* Footer */}
        <div className="flex items-center justify-between border-t border-slate-200 bg-white px-6 py-3.5">
          <button
            type="button"
            onClick={handleReset}
            className="h-9 rounded-lg border border-slate-300 bg-white px-3.5 text-xs font-semibold text-slate-700 hover:bg-slate-50"
          >
            Reset Defaults
          </button>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={onClose}
              className="h-9 rounded-lg border border-slate-300 bg-white px-4 text-xs font-semibold text-slate-700 hover:bg-slate-50"
            >
              Cancel
            </button>
            <button
              type="button"
              onClick={handleSave}
              className="h-9 rounded-lg bg-purple-600 px-5 text-xs font-semibold text-white shadow-sm hover:bg-purple-700"
            >
              Save Preferences
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
