import React, { useEffect, useState } from 'react';
import { useInfiniteQuery, useMutation } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import {
  notificationApi,
  type NotificationItem,
  type NotificationPriority,
} from '@/lib/api/types/notification';
import { NOTIFICATION_QUERY_KEYS, useNotifications } from './NotificationContext';
import { resolveNotificationRoute } from './notificationLinks';

type InboxFilter = 'all' | 'unread' | 'critical' | 'high';

const PAGE_SIZE = 20;

function formatRelativeTime(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  const diffSec = Math.round((Date.now() - date.getTime()) / 1000);
  if (diffSec < 60) return 'Just now';
  if (diffSec < 3600) return `${Math.floor(diffSec / 60)}m ago`;
  if (diffSec < 86400) return `${Math.floor(diffSec / 3600)}h ago`;
  if (diffSec < 86400 * 7) return `${Math.floor(diffSec / 86400)}d ago`;
  return date.toLocaleDateString();
}

function priorityBadgeClasses(priority: NotificationPriority): string {
  switch (priority) {
    case 'CRITICAL':
      return 'bg-error/10 text-error';
    case 'HIGH':
      return 'bg-amber-100 text-amber-800';
    case 'NORMAL':
    default:
      return 'bg-secondary-container/60 text-on-secondary-container';
  }
}

function cardClasses(item: NotificationItem): string {
  if (item.priority === 'CRITICAL') {
    return item.isRead
      ? 'bg-error/[0.03] border-error/20'
      : 'bg-error/5 border-error/30';
  }
  if (item.priority === 'HIGH') {
    return item.isRead
      ? 'bg-amber-50/30 border-amber-200/50'
      : 'bg-amber-50/70 border-amber-300/70';
  }
  return item.isRead
    ? 'bg-surface-container-low border-outline-variant/30'
    : 'bg-secondary-container/15 border-secondary/30';
}

function filterToParams(filter: InboxFilter): {
  unreadOnly?: boolean;
  priority?: NotificationPriority;
} {
  switch (filter) {
    case 'unread':
      return { unreadOnly: true };
    case 'critical':
      return { priority: 'CRITICAL' };
    case 'high':
      return { priority: 'HIGH' };
    case 'all':
    default:
      return {};
  }
}

export function NotificationDrawer(): React.JSX.Element | null {
  const navigate = useNavigate();
  const {
    drawerOpen,
    closeDrawer,
    unreadCount,
    sseConnected,
    invalidateNotifications,
  } = useNotifications();
  const [filter, setFilter] = useState<InboxFilter>('all');

  const queryParams = filterToParams(filter);

  const inboxQuery = useInfiniteQuery({
    queryKey: [...NOTIFICATION_QUERY_KEYS.inbox, filter],
    queryFn: ({ pageParam }) =>
      notificationApi.list({
        page: pageParam,
        size: PAGE_SIZE,
        ...queryParams,
      }),
    initialPageParam: 0,
    getNextPageParam: (lastPage) => {
      const loaded = (lastPage.page + 1) * lastPage.size;
      return loaded < lastPage.totalElements ? lastPage.page + 1 : undefined;
    },
    enabled: drawerOpen,
  });

  const markReadMutation = useMutation({
    mutationFn: (id: string) => notificationApi.markRead(id),
    onSuccess: () => void invalidateNotifications(),
  });

  const markAllReadMutation = useMutation({
    mutationFn: () => notificationApi.markAllRead(),
    onSuccess: () => {
      void invalidateNotifications();
      window.showToast?.('All notifications marked as read');
    },
  });

  const dismissMutation = useMutation({
    mutationFn: (id: string) => notificationApi.dismiss(id),
    onSuccess: () => void invalidateNotifications(),
  });

  useEffect(() => {
    if (!drawerOpen) return;
    const onKeyDown = (e: KeyboardEvent): void => {
      if (e.key === 'Escape') {
        closeDrawer();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [drawerOpen, closeDrawer]);

  if (!drawerOpen) return null;

  const pages = inboxQuery.data?.pages ?? [];
  const items = pages.flatMap((p) => p.items);
  const totalElements = pages[0]?.totalElements ?? 0;
  const remaining = Math.max(0, totalElements - items.length);

  const handleOpenItem = (item: NotificationItem): void => {
    const route = resolveNotificationRoute(item);
    if (!item.isRead) {
      markReadMutation.mutate(item.id);
    }
    if (route) {
      closeDrawer();
      navigate(route);
    }
  };

  const handleNavigate = (route: string): void => {
    closeDrawer();
    navigate(route);
  };

  const filterButtons: Array<{ key: InboxFilter; label: string }> = [
    { key: 'all', label: 'All' },
    { key: 'unread', label: unreadCount > 0 ? `Unread (${unreadCount})` : 'Unread' },
    { key: 'critical', label: 'Critical' },
    { key: 'high', label: 'High' },
  ];

  const actionError =
    markReadMutation.error ?? markAllReadMutation.error ?? dismissMutation.error;

  return (
    <div
      id="global-notif-drawer"
      className="fixed inset-0 z-[90]"
      role="dialog"
      aria-modal="true"
      aria-label="Notifications"
    >
      <div
        onClick={closeDrawer}
        className="absolute inset-0 bg-primary/30 backdrop-blur-[1px]"
      />
      <div className="absolute right-0 top-0 bottom-0 w-full max-w-md bg-surface-container-lowest border-l border-outline-variant/40 shadow-2xl flex flex-col text-xs">
        <div className="px-5 py-4 border-b border-outline-variant/40 flex items-center justify-between">
          <div className="flex items-center gap-2">
            <span className="material-symbols-outlined text-[20px] text-primary">
              notifications
            </span>
            <h3 className="text-sm font-bold text-on-surface">Notifications</h3>
            <span className="px-2 py-0.5 rounded-full bg-error/10 text-error font-mono text-[10px] font-bold">
              {unreadCount} Unread
            </span>
            {sseConnected && (
              <span
                title="Live updates connected"
                className="px-1.5 py-0.5 rounded bg-emerald-100 text-emerald-700 font-mono text-[9px] font-bold uppercase"
              >
                Live
              </span>
            )}
          </div>
          <button
            onClick={closeDrawer}
            className="px-2.5 py-1 rounded-lg bg-surface-container-low text-on-surface-variant font-semibold hover:bg-surface-container-high"
            type="button"
          >
            Close
          </button>
        </div>

        <div className="px-5 py-2.5 border-b border-outline-variant/40 flex items-center justify-between gap-2 bg-surface-container-low/50">
          <div className="flex items-center gap-1 flex-wrap">
            {filterButtons.map((btn) => (
              <button
                key={btn.key}
                onClick={() => setFilter(btn.key)}
                className={
                  filter === btn.key
                    ? 'px-2.5 py-1 rounded-lg bg-primary-container text-on-primary font-semibold'
                    : 'px-2.5 py-1 rounded-lg bg-surface-container-low text-on-surface-variant font-semibold hover:bg-surface-container-high'
                }
                type="button"
              >
                {btn.label}
              </button>
            ))}
          </div>
          <button
            onClick={() => markAllReadMutation.mutate()}
            disabled={unreadCount === 0 || markAllReadMutation.isPending}
            className="px-2.5 py-1 rounded-lg bg-secondary-container text-on-secondary-container font-semibold whitespace-nowrap disabled:opacity-50"
            type="button"
          >
            {markAllReadMutation.isPending ? 'Marking...' : 'Mark all read'}
          </button>
        </div>

        {actionError && (
          <div className="mx-4 mt-3 px-3 py-2 rounded-lg bg-error/10 border border-error/30 text-error">
            {actionError instanceof Error ? actionError.message : 'Notification action failed'}
          </div>
        )}

        <div className="flex-1 overflow-y-auto p-4 space-y-2.5">
          {inboxQuery.isLoading ? (
            <div className="p-6 rounded-xl bg-surface-container-low text-on-surface-variant text-center">
              Loading notifications...
            </div>
          ) : inboxQuery.isError ? (
            <div className="p-4 rounded-xl bg-error/5 border border-error/30 text-error space-y-2 text-center">
              <div>
                {inboxQuery.error instanceof Error
                  ? inboxQuery.error.message
                  : 'Failed to load notifications'}
              </div>
              <button
                type="button"
                onClick={() => void inboxQuery.refetch()}
                className="px-3 py-1 rounded-lg bg-primary-container text-on-primary font-semibold"
              >
                Retry
              </button>
            </div>
          ) : items.length === 0 ? (
            <div className="p-6 rounded-xl bg-surface-container-low text-on-surface-variant text-center">
              All caught up — no notifications in this view.
            </div>
          ) : (
            <>
              {items.map((item) => {
                const route = resolveNotificationRoute(item);
                const busy =
                  (markReadMutation.isPending && markReadMutation.variables === item.id) ||
                  (dismissMutation.isPending && dismissMutation.variables === item.id);

                return (
                  <div
                    key={item.id}
                    className={`p-3 rounded-xl border ${cardClasses(item)} space-y-2`}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <div className="flex items-center gap-1.5">
                        <span
                          className={`px-2 py-0.5 rounded font-mono text-[10px] font-bold ${priorityBadgeClasses(item.priority)}`}
                        >
                          {item.priority}
                        </span>
                        {!item.isRead && (
                          <span
                            aria-label="Unread"
                            className="w-1.5 h-1.5 rounded-full bg-error"
                          />
                        )}
                      </div>
                      <span
                        title={new Date(item.createdAt).toLocaleString()}
                        className="font-mono text-[10px] text-on-surface-variant"
                      >
                        {formatRelativeTime(item.createdAt)}
                      </span>
                    </div>

                    {route ? (
                      <button
                        type="button"
                        onClick={() => handleOpenItem(item)}
                        className="block text-left font-bold text-on-surface hover:text-secondary hover:underline"
                      >
                        {item.title}
                      </button>
                    ) : (
                      <div className="font-bold text-on-surface">{item.title}</div>
                    )}

                    <div className="text-on-surface-variant leading-relaxed">
                      {item.body}
                    </div>

                    <div className="flex items-center justify-between gap-2 pt-1">
                      <div>
                        {route && (
                          <button
                            type="button"
                            onClick={() => handleOpenItem(item)}
                            className="text-secondary font-semibold hover:underline"
                          >
                            Open →
                          </button>
                        )}
                      </div>
                      <div className="flex items-center gap-1.5">
                        {!item.isRead ? (
                          <button
                            onClick={() => markReadMutation.mutate(item.id)}
                            disabled={busy}
                            className="px-2 py-0.5 rounded bg-primary-container text-on-primary font-semibold disabled:opacity-50"
                            type="button"
                          >
                            Mark Read
                          </button>
                        ) : (
                          <span className="font-mono text-[10px] text-on-surface-variant px-1">
                            Read
                          </span>
                        )}
                        <button
                          onClick={() => dismissMutation.mutate(item.id)}
                          disabled={busy}
                          className="px-2 py-0.5 rounded bg-surface-container text-on-surface-variant font-semibold hover:bg-surface-container-high disabled:opacity-50"
                          type="button"
                        >
                          Dismiss
                        </button>
                      </div>
                    </div>
                  </div>
                );
              })}

              {inboxQuery.hasNextPage && (
                <button
                  type="button"
                  onClick={() => void inboxQuery.fetchNextPage()}
                  disabled={inboxQuery.isFetchingNextPage}
                  className="w-full py-2 rounded-xl bg-surface-container-low border border-outline-variant/40 text-on-surface font-semibold hover:bg-surface-container-high disabled:opacity-50"
                >
                  {inboxQuery.isFetchingNextPage
                    ? 'Loading...'
                    : `Load more (${remaining} remaining)`}
                </button>
              )}
            </>
          )}
        </div>

        <div className="px-5 py-3 border-t border-outline-variant/40 flex items-center justify-between bg-surface-container-low/40">
          <button
            type="button"
            onClick={() => handleNavigate('/profile')}
            className="font-semibold text-secondary hover:underline"
          >
            Profile / My Alerts →
          </button>
          <button
            type="button"
            onClick={() => handleNavigate('/admin/notifications')}
            className="text-on-surface-variant hover:text-on-surface"
          >
            Policy Rules
          </button>
        </div>
      </div>
    </div>
  );
}
