import React, { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';

interface GlobalNotification {
  id: number;
  priority: 'CRITICAL' | 'HIGH' | 'NORMAL';
  title: string;
  msg: string;
  time: string;
  unread: boolean;
  route: string;
}

const INITIAL_NOTIFS: GlobalNotification[] = [
  {
    id: 1,
    priority: 'CRITICAL',
    title: 'QC Failure -> PM Disposition',
    msg: 'SC 002 • SRG 001 failed Turning inspection (Bore 10.009 mm).',
    time: '09:18 AM',
    unread: true,
    route: '/quality/exceptions',
  },
  {
    id: 2,
    priority: 'HIGH',
    title: 'RM Attention: Material Reduced',
    msg: 'SC 004 • PO 122 bar stock reduced by Stores; review before release.',
    time: '09:10 AM',
    unread: true,
    route: '/orders/rm-intake',
  },
  {
    id: 3,
    priority: 'CRITICAL',
    title: 'ECR Outbox Delivery Failed',
    msg: 'ECR-2026-0194 failed webhook dispatch; manual retry required.',
    time: '09:07 AM',
    unread: true,
    route: '/quality/exceptions',
  },
  {
    id: 4,
    priority: 'HIGH',
    title: 'Vendor DC Overdue (DC-2026-088)',
    msg: 'Precision Heat Treaters DC overdue by 2 days for SC 001.',
    time: '09:05 AM',
    unread: true,
    route: '/vendor/returns',
  },
  {
    id: 5,
    priority: 'NORMAL',
    title: 'Daily Priorities Published',
    msg: '4 operations dispatched to R. Kumar, M. Velu, and S. Karthik.',
    time: '09:02 AM',
    unread: true,
    route: '/planning/priorities',
  },
  {
    id: 6,
    priority: 'NORMAL',
    title: '9:00 AM Plant Digest Exported',
    msg: 'Scheduled plant summary (.xlsx) delivered to Management & PM.',
    time: '09:00 AM',
    unread: false,
    route: '/reports',
  },
];

declare global {
  interface Window {
    showToast?: (message: string) => void;
    openGlobalNotifPanel?: () => void;
    closeGlobalNotifPanel?: () => void;
    openAppShellNotifDrawer?: () => void;
    closeAppShellNotifDrawer?: () => void;
    __velanNavigate?: (to: string) => void;
    __velanNotifUnreadCount?: number;
  }
}

export function GlobalOverlays(): React.JSX.Element {
  const navigate = useNavigate();
  const [toastMessage, setToastMessage] = useState<string | null>(null);
  const toastTimerRef = useRef<number | null>(null);
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [filter, setFilter] = useState<'all' | 'unread' | 'high'>('all');
  const [notifs, setNotifs] = useState<GlobalNotification[]>(INITIAL_NOTIFS);

  const unreadCount = notifs.filter((n) => n.unread).length;

  useEffect(() => {
    window.__velanNotifUnreadCount = unreadCount;
    const badge = document.getElementById('global-bell-badge');
    if (badge) {
      badge.textContent = String(unreadCount);
      badge.style.display = unreadCount > 0 ? 'flex' : 'none';
    }
  }, [unreadCount]);

  useEffect(() => {
    const showToastFn = (message: string): void => {
      setToastMessage(message);
      if (toastTimerRef.current !== null) {
        window.clearTimeout(toastTimerRef.current);
      }
      toastTimerRef.current = window.setTimeout(() => {
        setToastMessage(null);
      }, 2600);
    };

    const openPanel = (): void => setDrawerOpen(true);
    const closePanel = (): void => setDrawerOpen(false);

    window.showToast = showToastFn;
    window.openGlobalNotifPanel = openPanel;
    window.closeGlobalNotifPanel = closePanel;
    window.openAppShellNotifDrawer = openPanel;
    window.closeAppShellNotifDrawer = closePanel;
    window.__velanNavigate = (to: string) => navigate(to);

    return () => {
      if (toastTimerRef.current !== null) {
        window.clearTimeout(toastTimerRef.current);
      }
    };
  }, [navigate]);

  const filteredNotifs = notifs.filter((n) => {
    if (filter === 'unread') return n.unread;
    if (filter === 'high') return n.priority === 'CRITICAL' || n.priority === 'HIGH';
    return true;
  });

  const markRead = (id: number): void => {
    setNotifs((prev) => prev.map((n) => (n.id === id ? { ...n, unread: false } : n)));
  };

  const markAllRead = (): void => {
    setNotifs((prev) => prev.map((n) => ({ ...n, unread: false })));
    window.showToast?.('All notifications marked as read');
  };

  const openRoute = (route: string): void => {
    setDrawerOpen(false);
    navigate(route);
  };

  return (
    <>
      {toastMessage && (
        <div
          id="velan-toast"
          className="fixed bottom-5 right-5 z-[100] bg-primary-container text-on-primary px-4 py-2.5 rounded-lg shadow-lg text-xs font-semibold flex items-center gap-2"
        >
          <span className="material-symbols-outlined text-[16px] text-secondary-container">check_circle</span>
          <span id="velan-toast-msg">{toastMessage}</span>
        </div>
      )}

      {drawerOpen && (
        <div
          id="global-notif-drawer"
          className="fixed inset-0 z-[90]"
          role="dialog"
          aria-modal="true"
          aria-label="Notifications"
        >
          <div
            onClick={() => setDrawerOpen(false)}
            className="absolute inset-0 bg-primary/30 backdrop-blur-[1px]"
          />
          <div className="absolute right-0 top-0 bottom-0 w-full max-w-md bg-surface-container-lowest border-l border-outline-variant/40 shadow-2xl flex flex-col text-xs">
            <div className="px-5 py-4 border-b border-outline-variant/40 flex items-center justify-between">
              <div className="flex items-center gap-2">
                <span className="material-symbols-outlined text-[20px] text-primary">notifications</span>
                <h3 className="text-sm font-bold text-on-surface">Notifications</h3>
                <span
                  id="gn-unread-pill"
                  className="px-2 py-0.5 rounded-full bg-error/10 text-error font-mono text-[10px] font-bold"
                >
                  {unreadCount} Unread
                </span>
              </div>
              <button
                onClick={() => setDrawerOpen(false)}
                className="px-2.5 py-1 rounded-lg bg-surface-container-low text-on-surface-variant font-semibold hover:bg-surface-container-high"
                type="button"
              >
                Close
              </button>
            </div>

            <div className="px-5 py-2.5 border-b border-outline-variant/40 flex items-center justify-between gap-2 bg-surface-container-low/50">
              <div className="flex items-center gap-1">
                <button
                  onClick={() => setFilter('all')}
                  className={
                    filter === 'all'
                      ? 'px-2.5 py-1 rounded-lg bg-primary-container text-on-primary font-semibold'
                      : 'px-2.5 py-1 rounded-lg bg-surface-container-low text-on-surface-variant font-semibold'
                  }
                  type="button"
                >
                  All ({notifs.length})
                </button>
                <button
                  onClick={() => setFilter('unread')}
                  className={
                    filter === 'unread'
                      ? 'px-2.5 py-1 rounded-lg bg-primary-container text-on-primary font-semibold'
                      : 'px-2.5 py-1 rounded-lg bg-surface-container-low text-on-surface-variant font-semibold'
                  }
                  type="button"
                >
                  Unread
                </button>
                <button
                  onClick={() => setFilter('high')}
                  className={
                    filter === 'high'
                      ? 'px-2.5 py-1 rounded-lg bg-primary-container text-on-primary font-semibold'
                      : 'px-2.5 py-1 rounded-lg bg-surface-container-low text-on-surface-variant font-semibold'
                  }
                  type="button"
                >
                  High Priority
                </button>
              </div>
              <button
                onClick={markAllRead}
                className="px-2.5 py-1 rounded-lg bg-secondary-container text-on-secondary-container font-semibold whitespace-nowrap"
                type="button"
              >
                Mark all as read
              </button>
            </div>

            <div className="flex-1 overflow-y-auto p-4 space-y-2.5">
              {filteredNotifs.length === 0 ? (
                <div className="p-6 rounded-xl bg-surface-container-low text-on-surface-variant text-center">
                  All caught up — no notifications in this view.
                </div>
              ) : (
                filteredNotifs.map((n) => {
                  const pCls =
                    n.priority === 'CRITICAL'
                      ? 'bg-error/10 text-error'
                      : n.priority === 'HIGH'
                        ? 'bg-amber-100 text-amber-800'
                        : 'bg-surface-container text-on-surface-variant';
                  const cardCls =
                    n.priority === 'CRITICAL'
                      ? 'bg-error/5 border-error/30'
                      : n.priority === 'HIGH'
                        ? 'bg-amber-50/60 border-amber-300/60'
                        : n.unread
                          ? 'bg-secondary-container/15 border-secondary/30'
                          : 'bg-surface-container-low border-outline-variant/30';

                  return (
                    <div key={n.id} className={`p-3 rounded-xl border ${cardCls} space-y-2`}>
                      <div className="flex items-center justify-between gap-2">
                        <span className={`px-2 py-0.5 rounded font-mono text-[10px] font-bold ${pCls}`}>
                          {n.priority}
                        </span>
                        <span className="font-mono text-[10px] text-on-surface-variant">{n.time}</span>
                      </div>
                      <button
                        type="button"
                        onClick={() => openRoute(n.route)}
                        className="block text-left font-bold text-on-surface hover:text-secondary hover:underline"
                      >
                        {n.title}
                      </button>
                      <div className="text-on-surface-variant leading-relaxed">{n.msg}</div>
                      <div className="flex items-center justify-between pt-1">
                        <button
                          type="button"
                          onClick={() => openRoute(n.route)}
                          className="text-secondary font-semibold hover:underline"
                        >
                          Open Screen →
                        </button>
                        {n.unread ? (
                          <button
                            onClick={() => markRead(n.id)}
                            className="px-2 py-0.5 rounded bg-primary-container text-on-primary font-semibold"
                            type="button"
                          >
                            Mark Read
                          </button>
                        ) : (
                          <span className="font-mono text-[10px] text-on-surface-variant">Read</span>
                        )}
                      </div>
                    </div>
                  );
                })
              )}
            </div>

            <div className="px-5 py-3 border-t border-outline-variant/40 flex items-center justify-between bg-surface-container-low/40">
              <button
                type="button"
                onClick={() => openRoute('/profile')}
                className="font-semibold text-secondary hover:underline"
              >
                Profile / My Alerts →
              </button>
              <button
                type="button"
                onClick={() => openRoute('/admin/notifications')}
                className="text-on-surface-variant hover:text-on-surface"
              >
                Policy Rules
              </button>
            </div>
          </div>
        </div>
      )}
    </>
  );
}
