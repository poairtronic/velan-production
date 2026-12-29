import React, { createContext, useContext } from 'react';
import { Link, useLocation } from 'react-router-dom';
import { useAuth } from '@/features/iam/AuthContext';
import type { PageAccessLevel } from '@/features/iam/authTypes';
import { resolvePageAccess } from '@/lib/constants/pageAccess';

interface PageAccessContextValue {
  level: PageAccessLevel;
  canEdit: boolean;
  isViewOnly: boolean;
}

const PageAccessContext = createContext<PageAccessContextValue>({
  level: 'FULL_ACCESS',
  canEdit: true,
  isViewOnly: false,
});

export function usePageAccess(): PageAccessContextValue {
  return useContext(PageAccessContext);
}

const SAFE_READ_KEYWORDS = [
  'search',
  'filter',
  'clear filter',
  'reset filter',
  'prev',
  'previous',
  'next',
  'close',
  'cancel',
  'dismiss',
  'refresh',
  'reload',
  'back',
  'export',
  'download',
  'print',
  'view',
  'inspect',
  'details',
  'timeline',
  'tab',
  'expand',
  'collapse',
  'sort',
  'show',
  'hide',
];

const MUTATING_KEYWORDS = [
  'add',
  'create',
  'new',
  'save',
  'submit',
  'update',
  'edit',
  'delete',
  'remove',
  'deactivate',
  'activate',
  'disable',
  'enable',
  'reset pwd',
  'reset password',
  'approve',
  'reject',
  'assign',
  'release',
  'short-close',
  'close dc',
  'upload',
  'import',
  'sync',
  'purge',
  'archive',
  'retry',
  'unlock',
  'bypass',
  'reopen',
  'insert',
  'start production',
  'decide',
  'tag',
  'mark',
  'flag',
  'confirm',
  'apply',
  'clone',
];

function isLikelyMutatingButton(btn: HTMLButtonElement): boolean {
  if (btn.dataset.allowView === 'true') return false;
  if (btn.getAttribute('role') === 'tab') return false;
  if (btn.type === 'submit') return true;
  const label = `${btn.innerText || ''} ${btn.getAttribute('aria-label') || ''} ${btn.title || ''}`
    .trim()
    .toLowerCase();
  if (!label) return false;
  if (SAFE_READ_KEYWORDS.some((kw) => label === kw || label.startsWith(`${kw} `))) {
    return false;
  }
  return MUTATING_KEYWORDS.some((kw) => label.includes(kw));
}

export function PageAccessGuard({ children }: { children: React.ReactNode }): React.JSX.Element {
  const { user } = useAuth();
  const location = useLocation();
  const level = resolvePageAccess(user, location.pathname);

  if (level === 'DENY') {
    return (
      <div className="p-8">
        <div className="max-w-lg mx-auto rounded-xl border border-outline-variant/40 bg-surface p-8 text-center shadow-sm">
          <div className="mx-auto mb-3 flex h-12 w-12 items-center justify-center rounded-full bg-error/10 text-error">
            <span className="material-symbols-outlined text-[24px]">lock</span>
          </div>
          <h2 className="text-lg font-semibold text-on-surface">Access Restricted</h2>
          <p className="mt-1.5 text-sm text-on-surface-variant">
            You do not have permission to open this page. Contact an administrator if you need access.
          </p>
          <div className="mt-5 flex justify-center gap-2">
            <Link
              to="/personal-dashboard"
              className="inline-flex items-center gap-1.5 rounded-lg bg-primary-container px-4 py-2 text-xs font-semibold text-on-primary hover:opacity-90"
            >
              <span className="material-symbols-outlined text-[16px]">home</span>
              Go to Personal Dashboard
            </Link>
          </div>
        </div>
      </div>
    );
  }

  const isViewOnly = level === 'VIEW';

  const handleSubmitCapture = (e: React.FormEvent<HTMLDivElement>): void => {
    if (!isViewOnly) return;
    e.preventDefault();
    e.stopPropagation();
  };

  const handleClickCapture = (e: React.MouseEvent<HTMLDivElement>): void => {
    if (!isViewOnly) return;
    const target = e.target as HTMLElement | null;
    const btn = target?.closest('button');
    if (btn && isLikelyMutatingButton(btn)) {
      e.preventDefault();
      e.stopPropagation();
    }
  };

  return (
    <PageAccessContext.Provider value={{ level, canEdit: !isViewOnly, isViewOnly }}>
      <div
        data-page-access={isViewOnly ? 'view' : 'full'}
        onSubmitCapture={handleSubmitCapture}
        onClickCapture={handleClickCapture}
        className="flex-1 flex flex-col"
      >
        {isViewOnly && (
          <div
            role="status"
            className="mx-6 mt-4 flex items-center gap-2.5 rounded-lg border border-sky-200 bg-sky-50 px-3.5 py-2 text-xs text-sky-900"
          >
            <span className="material-symbols-outlined text-[16px] text-sky-700">visibility</span>
            <span>
              <strong>View-only access:</strong> You can inspect data, search, and filter on this page,
              but creating, editing, and deleting are disabled.
            </span>
          </div>
        )}
        {children}
      </div>
    </PageAccessContext.Provider>
  );
}
