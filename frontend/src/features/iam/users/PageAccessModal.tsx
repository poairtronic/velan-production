import React, { useEffect, useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Ban,
  ChevronDown,
  ChevronRight,
  Eye,
  Lock,
  RotateCcw,
  ShieldCheck,
  X,
} from 'lucide-react';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { ROLE_LABELS, type PageAccessLevel } from '@/features/iam/authTypes';
import {
  getUserPageAccess,
  updateUserPageAccess,
  type PageAccessItem,
  type UserSummaryItem,
} from '@/lib/api/iam';

interface PageAccessModalProps {
  user: UserSummaryItem;
  embedded?: boolean | undefined;
  onClose: () => void;
  onSaved: (message: string) => void;
}

const LEVEL_META: Record<
  PageAccessLevel,
  {
    label: string;
    shortLabel: string;
    desc: string;
    activeClass: string;
    badgeClass: string;
    Icon: React.ComponentType<{ className?: string }>;
  }
> = {
  VIEW: {
    label: 'View Only',
    shortLabel: 'View',
    desc: 'Can open and inspect data (no edit)',
    activeClass: 'bg-sky-700 text-white border-sky-700',
    badgeClass: 'bg-sky-50 text-sky-800 border-sky-200',
    Icon: Eye,
  },
  FULL_ACCESS: {
    label: 'Full Access',
    shortLabel: 'Full',
    desc: 'Can view, create, and edit',
    activeClass: 'bg-emerald-700 text-white border-emerald-700',
    badgeClass: 'bg-emerald-50 text-emerald-800 border-emerald-200',
    Icon: ShieldCheck,
  },
  DENY: {
    label: 'Deny',
    shortLabel: 'Deny',
    desc: 'Hidden from sidebar and blocked',
    activeClass: 'bg-rose-700 text-white border-rose-700',
    badgeClass: 'bg-rose-50 text-rose-800 border-rose-200',
    Icon: Ban,
  },
};

export function PageAccessModal({
  user,
  embedded = false,
  onClose,
  onSaved,
}: PageAccessModalProps): React.JSX.Element {
  const queryClient = useQueryClient();
  const [draft, setDraft] = useState<Record<string, PageAccessLevel>>({});
  const [search, setSearch] = useState('');
  const [collapsed, setCollapsed] = useState<Record<string, boolean>>({});
  const [reason, setReason] = useState('');
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const pageAccessQuery = useQuery({
    queryKey: ['iam', 'user-page-access', user.id],
    queryFn: () => getUserPageAccess(user.id),
  });

  useEffect(() => {
    setDraft({});
    setReason('');
    setError(null);
  }, [user.id]);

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

  const setGroupAll = (groupPages: PageAccessItem[], level: PageAccessLevel): void => {
    if (isLocked) return;
    const next: Record<string, PageAccessLevel> = { ...draft };
    for (const page of groupPages) {
      if (!page.alwaysFullAccess) {
        next[page.key] = level;
      }
    }
    setDraft(next);
  };

  const resetDraftToRoleDefaults = (): void => {
    if (isLocked || !data) return;
    const next: Record<string, PageAccessLevel> = {};
    for (const page of allPages) {
      next[page.key] = page.alwaysFullAccess ? 'FULL_ACCESS' : page.defaultLevel;
    }
    setDraft(next);
  };

  const handleDiscard = (): void => {
    if (!data) return;
    const next: Record<string, PageAccessLevel> = {};
    for (const page of allPages) {
      next[page.key] = page.effectiveLevel;
    }
    setDraft(next);
    setReason('');
    setError(null);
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
        `Updated page access for ${user.name} (${dirtyEntries.length} change${dirtyEntries.length === 1 ? '' : 's'}).`,
      );
      if (!embedded) onClose();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save page access changes.');
    } finally {
      setSaving(false);
    }
  };

  const normalizedSearch = search.trim().toLowerCase();

  const content = (
    <div className="flex h-full flex-col bg-surface">
      {!embedded && (
        <div className="flex items-start justify-between border-b border-outline-variant/40 px-5 py-4">
          <div className="space-y-1">
            <div className="flex flex-wrap items-center gap-2">
              <ShieldCheck className="h-5 w-5 text-primary-container" />
              <h2 id="page-access-title" className="text-base font-semibold text-on-surface">
                Page Access Control
              </h2>
              <Badge variant="secondary">Base Role: {ROLE_LABELS[user.role] ?? user.role}</Badge>
              {dirtyEntries.length > 0 && (
                <Badge variant="warning">{dirtyEntries.length} unsaved</Badge>
              )}
            </div>
            <p className="text-xs text-on-surface-variant">
              Configure which pages <strong>{user.name}</strong> (@{user.login}) can see and edit.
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

      {/* Legend + Controls */}
      <div className="space-y-2.5 border-b border-outline-variant/40 bg-surface-container-low/50 px-4 py-3">
        <div className="grid grid-cols-3 gap-2">
          {(['VIEW', 'FULL_ACCESS', 'DENY'] as const).map((lvl) => {
            const meta = LEVEL_META[lvl];
            const Icon = meta.Icon;
            return (
              <div
                key={lvl}
                className={`flex items-start gap-1.5 rounded-lg border px-2.5 py-1.5 text-[11px] ${meta.badgeClass}`}
              >
                <Icon className="mt-0.5 h-3.5 w-3.5 shrink-0" />
                <div className="min-w-0">
                  <div className="font-semibold leading-tight">{meta.label}</div>
                  <div className="truncate text-[10px] opacity-85">{meta.desc}</div>
                </div>
              </div>
            );
          })}
        </div>

        {isLocked ? (
          <div className="flex items-center gap-2 rounded-lg border border-outline-variant/50 bg-surface px-3 py-2 text-xs text-on-surface">
            <Lock className="h-3.5 w-3.5 shrink-0 text-primary-container" />
            <span>
              <strong>Admin accounts</strong> always have Full Access to every page.
            </span>
          </div>
        ) : (
          <div className="flex flex-wrap items-center justify-between gap-2">
            <Input
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Filter pages..."
              className="h-8 w-44 text-xs"
            />
            <div className="flex flex-wrap items-center gap-1">
              <Button size="sm" variant="outline" className="h-7 px-2 text-[11px]" onClick={() => setBulkAll('VIEW')}>
                All View
              </Button>
              <Button size="sm" variant="outline" className="h-7 px-2 text-[11px]" onClick={() => setBulkAll('FULL_ACCESS')}>
                All Full
              </Button>
              <Button size="sm" variant="outline" className="h-7 px-2 text-[11px]" onClick={() => setBulkAll('DENY')}>
                All Deny
              </Button>
              <Button
                size="sm"
                variant="outline"
                className="h-7 px-2 text-[11px]"
                onClick={resetDraftToRoleDefaults}
              >
                <RotateCcw className="mr-1 h-3 w-3" />
                Defaults
              </Button>
            </div>
          </div>
        )}
      </div>

      {/* Groups List */}
      <div className="flex-1 space-y-2.5 overflow-y-auto px-4 py-3">
        {pageAccessQuery.isLoading && (
          <div className="py-10 text-center text-xs text-on-surface-variant">
            Loading page access matrix...
          </div>
        )}

        {pageAccessQuery.isError && (
          <div className="rounded-lg border border-error/30 bg-error/10 p-3 text-xs text-error">
            {pageAccessQuery.error instanceof Error
              ? pageAccessQuery.error.message
              : 'Failed to load page access settings.'}
          </div>
        )}

        {data?.groups.map((group) => {
          const visiblePages = normalizedSearch
            ? group.pages.filter(
                (p) =>
                  p.label.toLowerCase().includes(normalizedSearch) ||
                  p.description.toLowerCase().includes(normalizedSearch) ||
                  p.routePath.toLowerCase().includes(normalizedSearch),
              )
            : group.pages;

          if (visiblePages.length === 0) return null;

          const isCollapsed = Boolean(collapsed[group.group]) && !normalizedSearch;
          const modifiedCount = group.pages.filter((p) => {
            const lvl = draft[p.key] ?? p.effectiveLevel;
            return !p.alwaysFullAccess && lvl !== p.defaultLevel;
          }).length;

          return (
            <div
              key={group.group}
              className="overflow-hidden rounded-lg border border-outline-variant/40 bg-surface"
            >
              <div className="flex flex-wrap items-center justify-between gap-2 bg-surface-container-low/70 px-3 py-2">
                <button
                  type="button"
                  onClick={() =>
                    setCollapsed((prev) => ({ ...prev, [group.group]: !prev[group.group] }))
                  }
                  className="flex items-center gap-1.5 text-left text-[11px] font-bold uppercase tracking-wider text-on-surface"
                >
                  {isCollapsed ? (
                    <ChevronRight className="h-3.5 w-3.5 text-on-surface-variant" />
                  ) : (
                    <ChevronDown className="h-3.5 w-3.5 text-on-surface-variant" />
                  )}
                  <span>{group.group}</span>
                  <span className="rounded-full bg-surface-container-high px-1.5 py-0.5 text-[10px] font-semibold text-on-surface-variant">
                    {visiblePages.length}
                  </span>
                  {modifiedCount > 0 && (
                    <span className="rounded-full bg-amber-100 px-1.5 py-0.5 text-[10px] font-semibold normal-case tracking-normal text-amber-800">
                      {modifiedCount} custom
                    </span>
                  )}
                </button>

                {!isLocked && (
                  <div className="flex items-center gap-1">
                    {(['VIEW', 'FULL_ACCESS', 'DENY'] as const).map((lvl) => (
                      <button
                        key={lvl}
                        type="button"
                        onClick={() => setGroupAll(group.pages, lvl)}
                        className="rounded border border-outline-variant/50 bg-surface px-1.5 py-0.5 text-[10px] font-medium text-on-surface-variant hover:bg-surface-container-high hover:text-on-surface"
                      >
                        {LEVEL_META[lvl].shortLabel}
                      </button>
                    ))}
                  </div>
                )}
              </div>

              {!isCollapsed && (
                <div className="divide-y divide-outline-variant/30">
                  {visiblePages.map((page) => {
                    const currentLevel = draft[page.key] ?? page.effectiveLevel;
                    const isCustomized =
                      !isLocked && !page.alwaysFullAccess && currentLevel !== page.defaultLevel;
                    const isDirty =
                      !isLocked && !page.alwaysFullAccess && currentLevel !== page.effectiveLevel;

                    return (
                      <div
                        key={page.key}
                        className={`flex flex-wrap items-center justify-between gap-2 px-3 py-2.5 transition-colors ${
                          isDirty ? 'bg-amber-50/40' : 'hover:bg-surface-container-low/30'
                        }`}
                      >
                        <div className="min-w-[160px] flex-1">
                          <div className="flex flex-wrap items-center gap-1.5">
                            <span className="text-xs font-semibold text-on-surface">{page.label}</span>
                            {page.alwaysFullAccess && (
                              <span className="rounded border border-outline-variant/50 bg-surface-container-low px-1.5 py-0.5 text-[9px] font-medium text-on-surface-variant">
                                Always
                              </span>
                            )}
                            {isCustomized && (
                              <span className="rounded border border-amber-200 bg-amber-50 px-1.5 py-0.5 text-[9px] font-medium text-amber-800">
                                Default: {LEVEL_META[page.defaultLevel].shortLabel}
                              </span>
                            )}
                          </div>
                          <div className="mt-0.5 truncate text-[11px] text-on-surface-variant" title={page.description}>
                            {page.description}
                          </div>
                        </div>

                        <div
                          className="inline-flex shrink-0 rounded-md border border-outline-variant/50 bg-surface-container-low p-0.5"
                          role="group"
                          aria-label={`Access level for ${page.label}`}
                        >
                          {(['VIEW', 'FULL_ACCESS', 'DENY'] as const).map((lvl) => {
                            const active = currentLevel === lvl;
                            const meta = LEVEL_META[lvl];
                            const Icon = meta.Icon;
                            const disabled = isLocked || page.alwaysFullAccess;
                            return (
                              <button
                                key={lvl}
                                type="button"
                                disabled={disabled}
                                onClick={() => setLevel(page, lvl)}
                                className={`flex items-center gap-1 rounded border px-2 py-1 text-[11px] font-medium transition-colors ${
                                  active
                                    ? meta.activeClass
                                    : 'border-transparent text-on-surface-variant hover:bg-surface hover:text-on-surface'
                                } ${disabled ? 'cursor-not-allowed opacity-70' : ''}`}
                              >
                                <Icon className="h-3 w-3" />
                                <span>{meta.shortLabel}</span>
                              </button>
                            );
                          })}
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </div>
          );
        })}
      </div>

      {/* Footer */}
      <div className="border-t border-outline-variant/40 bg-surface px-4 py-3">
        {error && (
          <div className="mb-2 rounded-lg border border-error/30 bg-error/10 px-3 py-1.5 text-xs text-error">
            {error}
          </div>
        )}
        <div className="flex flex-wrap items-center justify-between gap-2">
          {!isLocked ? (
            <Input
              value={reason}
              onChange={(e) => setReason(e.target.value.slice(0, 255))}
              placeholder="Optional audit reason..."
              className="h-8 min-w-[160px] flex-1 text-xs"
            />
          ) : (
            <span className="text-xs text-on-surface-variant">Read-only for Admin role.</span>
          )}

          <div className="flex items-center gap-1.5">
            {!isLocked && dirtyEntries.length > 0 && (
              <Button type="button" size="sm" variant="outline" onClick={handleDiscard} disabled={saving}>
                Discard
              </Button>
            )}
            {!isLocked && (
              <Button
                type="button"
                size="sm"
                onClick={() => void handleSave()}
                disabled={saving || dirtyEntries.length === 0}
              >
                {saving
                  ? 'Saving...'
                  : dirtyEntries.length > 0
                    ? `Save (${dirtyEntries.length})`
                    : 'Saved'}
              </Button>
            )}
          </div>
        </div>
      </div>
    </div>
  );

  if (embedded) return content;

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-end bg-slate-900/50 backdrop-blur-[1px]"
      role="dialog"
      aria-modal="true"
      aria-labelledby="page-access-title"
    >
      <div className="flex h-full w-full max-w-4xl flex-col border-l border-outline-variant/40 bg-surface shadow-2xl">
        {content}
      </div>
    </div>
  );
}
