import React, { useEffect, useState } from 'react';
import { Info, Mail, X } from 'lucide-react';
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
  embedded?: boolean | undefined;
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
  embedded = false,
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
    if (!embedded) onClose();
  };

  const isPaused = frequency === 'OFF';

  const content = (
    <div className="flex h-full flex-col bg-surface">
      {!embedded && (
        <div className="flex items-start justify-between border-b border-outline-variant/40 px-5 py-4">
          <div className="space-y-1">
            <div className="flex items-center gap-2">
              <Mail className="h-5 w-5 text-primary-container" />
              <h2 id="email-prefs-title" className="text-base font-semibold text-on-surface">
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
            <X className="h-4 w-4" />
          </button>
        </div>
      )}

      <div className="flex-1 space-y-4 overflow-y-auto px-4 py-3">
        <div className="flex items-start gap-2 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900">
          <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-amber-700" />
          <div>
            <strong>Preview mode:</strong> Email notification backend is not yet connected. Changes
            are saved locally in this browser.
          </div>
        </div>

        {!user.email && (
          <div className="rounded-lg border border-outline-variant/50 bg-surface-container-low px-3 py-2 text-xs text-on-surface-variant">
            No email address on file. Add one in the <strong>Profile</strong> tab before connecting
            live delivery later.
          </div>
        )}

        <div className="space-y-1.5">
          <div className="text-[11px] font-bold uppercase tracking-wider text-on-surface-variant">
            Delivery Frequency
          </div>
          <div className="grid grid-cols-3 gap-2">
            {FREQUENCY_OPTIONS.map((opt) => {
              const active = frequency === opt.value;
              return (
                <button
                  key={opt.value}
                  type="button"
                  onClick={() => setFrequency(opt.value)}
                  className={`rounded-lg border p-2 text-left transition-colors ${
                    active
                      ? 'border-primary-container bg-primary-container/5 text-on-surface'
                      : 'border-outline-variant/40 bg-surface text-on-surface-variant hover:bg-surface-container-low'
                  }`}
                >
                  <div className="text-xs font-semibold">{opt.label}</div>
                  <div className="mt-0.5 text-[10px] opacity-80">{opt.desc}</div>
                </button>
              );
            })}
          </div>
        </div>

        <div className={`space-y-2.5 ${isPaused ? 'opacity-55' : ''}`}>
          {EMAIL_PREFERENCE_CATEGORIES.map((category) => (
            <div
              key={category.id}
              className="overflow-hidden rounded-lg border border-outline-variant/40 bg-surface"
            >
              <div className="border-b border-outline-variant/30 bg-surface-container-low/70 px-3 py-2">
                <div className="text-xs font-semibold text-on-surface">{category.title}</div>
                <div className="text-[11px] text-on-surface-variant">{category.description}</div>
              </div>
              <div className="divide-y divide-outline-variant/30">
                {category.items.map((item) => {
                  const checked = Boolean(enabledKeys[item.key]);
                  return (
                    <label
                      key={item.key}
                      className="flex cursor-pointer items-center justify-between gap-3 px-3 py-2.5 hover:bg-surface-container-low/30"
                    >
                      <div className="min-w-0">
                        <div className="text-xs font-semibold text-on-surface">{item.label}</div>
                        <div className="text-[11px] text-on-surface-variant">{item.description}</div>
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

      <div className="flex items-center justify-between border-t border-outline-variant/40 bg-surface px-4 py-3">
        <Button type="button" variant="outline" size="sm" onClick={handleReset}>
          Reset Defaults
        </Button>
        <Button type="button" size="sm" onClick={handleSave}>
          Save Preferences
        </Button>
      </div>
    </div>
  );

  if (embedded) return content;

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-end bg-slate-900/50 backdrop-blur-[1px]"
      role="dialog"
      aria-modal="true"
      aria-labelledby="email-prefs-title"
    >
      <div className="flex h-full w-full max-w-xl flex-col border-l border-outline-variant/40 bg-surface shadow-2xl">
        {content}
      </div>
    </div>
  );
}
