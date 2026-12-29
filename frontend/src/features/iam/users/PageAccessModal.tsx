import React, { useEffect, useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Eye,
  Lock,
  RotateCcw,
  Shield,
  ShieldAlert,
  ShieldCheck,
  SlidersHorizontal,
  X,
} from 'lucide-react';
import { ROLE_LABELS, type PageAccessLevel } from '@/features/iam/authTypes';
import {
  getUserPageAccess,
  updateUserPageAccess,
  type PageAccessItem,
  type UserSummaryItem,
} from '@/lib/api/iam';

interface PageAccessModalProps {
  user: UserSummaryItem;
  onClose: () => void;
  onSaved: (message: string) => void;
}

const LEVEL_CONFIG: Record<
  PageAccessLevel,
  {
    buttonLabel: string;
    rowClass: string;
    badgeLabel: string;
    badgeClass: string;
    activeBtnClass: string;
    Icon: React.ComponentType<{ className?: string }>;
  }
> = {
  VIEW: {
    buttonLabel: 'View',
    rowClass: 'border-blue-200 bg-blue-50/40',
    badgeLabel: 'VIEW ONLY',
    badgeClass: 'border-blue-200 bg-blue-100 text-blue-700',
    activeBtnClass: 'bg-blue-600 text-white border-blue-600 shadow-sm',
    Icon: Eye,
  },
  FULL_ACCESS: {
    buttonLabel: 'Full Access',
    rowClass: 'border-emerald-300 bg-emerald-50/50',
    badgeLabel: 'FULL ACCESS',
    badgeClass: 'border-emerald-200 bg-emerald-100 text-emerald-700',
    activeBtnClass: 'bg-emerald-600 text-white border-emerald-600 shadow-sm',
    Icon: ShieldCheck,
  },
  DENY: {
    buttonLabel: 'Deny',
    rowClass: 'border-slate-200 bg-white',
    badgeLabel: 'DENIED (HIDDEN)',
    badgeClass: 'border-rose-200 bg-rose-50 text-rose-600',
    activeBtnClass: 'bg-rose-600 text-white border-rose-600 shadow-sm',
    Icon: ShieldAlert,
  },
};

export function PageAccessModal({
  user,
  onClose,
  onSaved,
}: PageAccessModalProps): React.JSX.Element {
  const queryClient = useQueryClient();
  const [draft, setDraft] = useState<Record<string, PageAccessLevel>>({});
  const [reason, setReason] = useState('');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const pageAccessQuery = useQuery({
    queryKey: ['iam', 'user-page-access', user.id],
    queryFn: () => getUserPageAccess(user.id),
  });

  useEffect(() => {
    if (!pageAccessQuery.data) return;
    const next: Record<string, PageAccessLevel> = {};
    for (const grp of pageAccessQuery.data.groups) {
      for (const page of grp.pages) {
        next[page.key] = page.effectiveLevel;
      }
    }
    setDraft(next);
  }, [pageAccessQuery.data]);

  const data = pageAccessQuery.data;
  const isLocked = Boolean(data?.lockedToFullAccess || user.role === 'ADMIN');

  const allPages = useMemo(
    () => (data ? data.groups.flatMap((g) => g.pages) : []),
    [data],
  );

  const dirtyEntries = useMemo(() => {
    if (!data) return [];
    const changed: { pageKey: string; level: PageAccessLevel }[] = [];
    for (const page of allPages) {
      if (page.alwaysFullAccess) continue;
      const draftLevel = draft[page.key] ?? page.effectiveLevel;
      if (draftLevel !== page.effectiveLevel) {
        changed.push({ pageKey: page.key, level: draftLevel });
      }
    }
    return changed;
  }, [data, allPages, draft]);

  const setLevel = (page: PageAccessItem, level: PageAccessLevel): void => {
    if (isLocked || page.alwaysFullAccess) return;
    setDraft((prev) => ({ ...prev, [page.key]: level }));
  };

  const setBulkAll = (level: PageAccessLevel): void => {
    if (isLocked || !data) return;
    const next: Record<string, PageAccessLevel> = { ...draft };
    for (const page of allPages) {
      if (!page.alwaysFullAccess) {
        next[page.key] = level;
      }
    }
    setDraft(next);
  };

  const resetToRoleDefaults = (): void => {
    if (isLocked || !data) return;
    const next: Record<string, PageAccessLevel> = {};
    for (const page of allPages) {
      next[page.key] = page.alwaysFullAccess ? 'FULL_ACCESS' : page.defaultLevel;
    }
    setDraft(next);
  };

  const handleSave = async (): Promise<void> => {
    if (isLocked || dirtyEntries.length === 0) return;
    setSaving(true);
    setError(null);
    try {
      await updateUserPageAccess(user.id, {
        overrides: dirtyEntries,
        reason: reason.trim() || undefined,
      });
      await queryClient.invalidateQueries({ queryKey: ['iam', 'user-page-access', user.id] });
      onSaved(
        `Saved access permissions for ${user.name} (${dirtyEntries.length} change${dirtyEntries.length === 1 ? '' : 's'}).`,
      );
      onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save access changes.');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-[2px]"
      role="dialog"
      aria-modal="true"
      aria-labelledby="custom-access-title"
    >
      <div className="flex max-h-[92vh] w-full max-w-4xl flex-col overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-2xl">
        {/* Header matching Screenshot 3 */}
        <div className="px-6 pb-4 pt-5 border-b border-slate-100">
          <div className="flex items-start justify-between gap-4">
            <div>
              <div className="flex items-center gap-2.5">
                <Shield className="h-5 w-5 text-blue-600" />
                <h2 id="custom-access-title" className="text-xl font-bold text-slate-900">
                  Custom Module Access Control
                </h2>
              </div>
              <p className="mt-1 text-sm text-slate-500">
                Configure module access for{' '}
                <strong className="font-semibold text-slate-800">{user.name}</strong> (
                {user.email ?? `@${user.login}`}).
              </p>
              <div className="mt-2.5 flex flex-wrap items-center gap-2.5 text-xs">
                <span className="inline-flex items-center rounded-md bg-slate-100 px-2.5 py-1 font-bold uppercase tracking-wide text-slate-700">
                  Base Role: {ROLE_LABELS[user.role] ?? user.role}
                </span>
                <span className="text-slate-500">
                  Select 1 of 3 options for each page:{' '}
                  <strong className="text-slate-700">View</strong>,{' '}
                  <strong className="text-slate-700">Full Access</strong>, or{' '}
                  <strong className="text-slate-700">Deny</strong>.
                </span>
              </div>
            </div>
            <button
              type="button"
              onClick={onClose}
              aria-label="Close"
              className="rounded-lg p-1.5 text-slate-400 transition-colors hover:bg-slate-100 hover:text-slate-700"
            >
              <X className="h-5 w-5" />
            </button>
          </div>

          {/* 3-Card Legend matching Screenshot 3 */}
          <div className="mt-4 grid grid-cols-1 gap-3 sm:grid-cols-3">
            <div className="flex items-start gap-2.5 rounded-xl border border-blue-200 bg-blue-50/50 px-3.5 py-2.5">
              <Eye className="mt-0.5 h-4 w-4 shrink-0 text-blue-600" />
              <div>
                <div className="text-xs font-bold text-blue-700">1. View</div>
                <div className="text-[11px] text-blue-600/80">Can view only (no edit)</div>
              </div>
            </div>
            <div className="flex items-start gap-2.5 rounded-xl border border-emerald-200 bg-emerald-50/50 px-3.5 py-2.5">
              <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0 text-emerald-600" />
              <div>
                <div className="text-xs font-bold text-emerald-700">2. Full Access</div>
                <div className="text-[11px] text-emerald-600/80">Can edit, create &amp; delete</div>
              </div>
            </div>
            <div className="flex items-start gap-2.5 rounded-xl border border-rose-200 bg-rose-50/50 px-3.5 py-2.5">
              <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0 text-rose-600" />
              <div>
                <div className="text-xs font-bold text-rose-700">3. Deny</div>
                <div className="text-[11px] text-rose-600/80">Not visible in menu/hidden</div>
              </div>
            </div>
          </div>

          {/* Bulk Set All bar matching Screenshot 3 */}
          {isLocked ? (
            <div className="mt-3.5 flex items-center gap-2 rounded-xl border border-slate-200 bg-slate-50 px-4 py-2.5 text-xs text-slate-700">
              <Lock className="h-4 w-4 text-slate-500" />
              <span>
                <strong>Admin accounts</strong> always have Full Access to every module and page.
              </span>
            </div>
          ) : (
            <div className="mt-3.5 flex flex-wrap items-center justify-between gap-2 rounded-xl border border-slate-200 bg-slate-50/80 px-4 py-2">
              <div className="flex items-center gap-1.5 text-xs font-semibold text-slate-600">
                <SlidersHorizontal className="h-3.5 w-3.5 text-slate-500" />
                <span>Bulk Set All:</span>
              </div>
              <div className="flex flex-wrap items-center gap-2">
                <button
                  type="button"
                  onClick={() => setBulkAll('VIEW')}
                  className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-blue-200 bg-blue-50 px-3 text-xs font-semibold text-blue-700 hover:bg-blue-100"
                >
                  <Eye className="h-3.5 w-3.5" />
                  All View
                </button>
                <button
                  type="button"
                  onClick={() => setBulkAll('FULL_ACCESS')}
                  className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-emerald-200 bg-emerald-50 px-3 text-xs font-semibold text-emerald-700 hover:bg-emerald-100"
                >
                  <ShieldCheck className="h-3.5 w-3.5" />
                  All Full Access
                </button>
                <button
                  type="button"
                  onClick={() => setBulkAll('DENY')}
                  className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-rose-200 bg-rose-50 px-3 text-xs font-semibold text-rose-700 hover:bg-rose-100"
                >
                  <ShieldAlert className="h-3.5 w-3.5" />
                  All Deny
                </button>
                <button
                  type="button"
                  onClick={resetToRoleDefaults}
                  className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3 text-xs font-semibold text-slate-700 hover:bg-slate-100"
                >
                  <RotateCcw className="h-3.5 w-3.5" />
                  Reset to Role Defaults
                </button>
              </div>
            </div>
          )}
        </div>

        {/* Scrollable Grouped Module Cards matching Screenshot 3 */}
        <div className="flex-1 space-y-4 overflow-y-auto bg-slate-50/50 px-6 py-4">
          {pageAccessQuery.isLoading && (
            <div className="py-12 text-center text-sm text-slate-500">
              Loading module access settings...
            </div>
          )}

          {pageAccessQuery.isError && (
            <div className="rounded-lg border border-red-200 bg-red-50 p-3 text-xs text-red-700">
              {pageAccessQuery.error instanceof Error
                ? pageAccessQuery.error.message
                : 'Failed to load access settings.'}
            </div>
          )}

          {data?.groups.map((group) => (
            <div
              key={group.group}
              className="rounded-2xl border border-slate-200 bg-white p-4 shadow-sm"
            >
              <div className="mb-3 px-1 text-xs font-bold uppercase tracking-wider text-slate-500">
                {group.group}
              </div>

              <div className="space-y-2.5">
                {group.pages.map((page) => {
                  const currentLevel = draft[page.key] ?? page.effectiveLevel;
                  const cfg = LEVEL_CONFIG[currentLevel];
                  const BadgeIcon = cfg.Icon;
                  const disabled = isLocked || page.alwaysFullAccess;

                  return (
                    <div
                      key={page.key}
                      className={`flex flex-wrap items-center justify-between gap-3 rounded-xl border px-4 py-3 transition-colors ${cfg.rowClass}`}
                    >
                      <div className="min-w-[220px] flex-1">
                        <div className="flex flex-wrap items-center gap-2">
                          <span className="text-sm font-bold text-slate-900">{page.label}</span>
                          <span
                            className={`inline-flex items-center gap-1 rounded-md border px-2 py-0.5 text-[10px] font-bold uppercase tracking-wide ${cfg.badgeClass}`}
                          >
                            <BadgeIcon className="h-3 w-3" />
                            {cfg.badgeLabel}
                          </span>
                          {page.alwaysFullAccess && (
                            <span className="rounded border border-slate-200 bg-slate-100 px-1.5 py-0.5 text-[10px] font-semibold text-slate-600">
                              Always Allowed
                            </span>
                          )}
                        </div>
                        <div className="mt-0.5 text-xs text-slate-500">{page.description}</div>
                      </div>

                      <div
                        className="inline-flex shrink-0 items-center rounded-xl border border-slate-200 bg-white p-1 shadow-sm"
                        role="group"
                        aria-label={`Access level for ${page.label}`}
                      >
                        {(['VIEW', 'FULL_ACCESS', 'DENY'] as const).map((lvl) => {
                          const option = LEVEL_CONFIG[lvl];
                          const OptionIcon = option.Icon;
                          const active = currentLevel === lvl;
                          return (
                            <button
                              key={lvl}
                              type="button"
                              disabled={disabled}
                              onClick={() => setLevel(page, lvl)}
                              className={`inline-flex items-center gap-1.5 rounded-lg border px-3 py-1.5 text-xs font-semibold transition-all ${
                                active
                                  ? option.activeBtnClass
                                  : 'border-transparent text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                              } ${disabled ? 'cursor-not-allowed opacity-70' : ''}`}
                            >
                              <OptionIcon className="h-3.5 w-3.5" />
                              <span>{option.buttonLabel}</span>
                            </button>
                          );
                        })}
                      </div>
                    </div>
                  );
                })}
              </div>
            </div>
          ))}
        </div>

        {/* Sticky Footer */}
        <div className="border-t border-slate-200 bg-white px-6 py-3.5">
          {error && (
            <div className="mb-2.5 rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700">
              {error}
            </div>
          )}
          <div className="flex flex-wrap items-center justify-between gap-3">
            {!isLocked ? (
              <input
                type="text"
                value={reason}
                onChange={(e) => setReason(e.target.value.slice(0, 255))}
                placeholder="Optional audit reason for access changes..."
                className="h-9 max-w-sm flex-1 rounded-lg border border-slate-300 px-3 text-xs text-slate-800 placeholder:text-slate-400 focus:border-indigo-500 focus:outline-none"
              />
            ) : (
              <span className="text-xs text-slate-500">Read-only view for Admin role.</span>
            )}

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={onClose}
                disabled={saving}
                className="h-9 rounded-lg border border-slate-300 bg-white px-4 text-xs font-semibold text-slate-700 hover:bg-slate-50 disabled:opacity-50"
              >
                Cancel
              </button>
              {!isLocked && (
                <button
                  type="button"
                  onClick={() => void handleSave()}
                  disabled={saving || dirtyEntries.length === 0}
                  className="h-9 rounded-lg bg-indigo-600 px-5 text-xs font-semibold text-white shadow-sm hover:bg-indigo-700 disabled:cursor-not-allowed disabled:opacity-50"
                >
                  {saving
                    ? 'Saving...'
                    : dirtyEntries.length > 0
                      ? `Save Changes (${dirtyEntries.length})`
                      : 'Save Changes'}
                </button>
              )}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
