import React, { useEffect, useState } from 'react';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '@/features/iam/AuthContext';
import { PageAccessGuard } from '@/features/iam/PageAccessGuard';
import { useNotifications } from '@/features/notification/NotificationContext';
import { resolvePageAccess } from '@/lib/constants/pageAccess';
import { NAV_ITEMS, ROUTE_META } from '@/routes/navigation';
import { qualityApi } from '@/lib/api/types/quality';

function getInitials(name: string | undefined): string {
  if (!name) return 'VP';
  const parts = name.trim().split(/\s+/);
  if (parts.length >= 2) {
    return `${parts[0]?.[0] ?? ''}${parts[1]?.[0] ?? ''}`.toUpperCase();
  }
  return name.slice(0, 2).toUpperCase();
}

export function AppShell(): React.JSX.Element {
  const { user, logout } = useAuth();
  const { unreadCount, openDrawer } = useNotifications();
  const navigate = useNavigate();
  const location = useLocation();
  const [qcPendingBadge, setQcPendingBadge] = useState(0);

  const canSeeQcQueue = Boolean(
    user?.roles?.some((r) => r === 'ADMIN' || r === 'PM' || r === 'QC'),
  );

  useEffect(() => {
    if (!user || !canSeeQcQueue) {
      setQcPendingBadge(0);
      return;
    }
    let active = true;
    const fetchBadge = async (): Promise<void> => {
      try {
        const res = await qualityApi.getQcSummary();
        if (!active) return;
        const count = (res.items || []).reduce(
          (sum, item) => sum + (item.qcPendingCount || 0) + (item.qcInProgressCount || 0),
          0,
        );
        setQcPendingBadge(count);
      } catch {
        // Leave last known count on transient failure
      }
    };
    void fetchBadge();
    const timer = window.setInterval(() => {
      void fetchBadge();
    }, 30_000);
    const onRefresh = (): void => {
      void fetchBadge();
    };
    window.addEventListener('velan:qc-queue-updated', onRefresh);
    return () => {
      active = false;
      window.clearInterval(timer);
      window.removeEventListener('velan:qc-queue-updated', onRefresh);
    };
  }, [user, canSeeQcQueue]);

  if (!user) return <Outlet />;

  const visibleNav = NAV_ITEMS.filter((item) => {
    const pageLevel = resolvePageAccess(user, item.path);
    if (pageLevel === 'DENY') return false;
    const permMatch = !item.permission || user.permissions.includes(item.permission);
    return permMatch;
  });
  const groups = Array.from(new Set(visibleNav.map((i) => i.group)));
  const meta =
    ROUTE_META[location.pathname] ??
    (location.pathname.startsWith('/orders/traceability/pieces/')
      ? ROUTE_META['/orders/traceability/pieces/:pieceId']
      : location.pathname.includes('/orders/traceability/') && location.pathname.includes('/products/')
        ? ROUTE_META['/orders/traceability/:scId/products/:scProductId']
        : location.pathname.startsWith('/orders/traceability/')
          ? ROUTE_META['/orders/traceability/:scId']
          : undefined) ?? {
      section: 'Velan Production',
      title: 'Workspace',
    };

  const handleLogout = async (): Promise<void> => {
    await logout();
    navigate('/login', { replace: true });
  };

  return (
    <div className="bg-surface font-body text-sm text-on-surface antialiased min-h-screen">
      {/* Stitch 6-Role MES Sidebar */}
      <aside className="fixed left-0 top-0 bottom-0 w-60 bg-surface-container-low border-r border-outline-variant/40 z-50 flex flex-col py-4 overflow-y-auto">
        <div className="px-4 mb-3 flex items-center gap-2">
          <div className="w-7 h-7 rounded-lg bg-primary-container text-on-primary flex items-center justify-center font-bold text-xs">
            VP
          </div>
          <div>
            <div className="font-semibold text-sm text-on-surface leading-tight">Velan Production</div>
            <div className="text-[10px] text-on-surface-variant">6-Role MES Shell</div>
          </div>
        </div>

        <nav className="flex-1 px-2 space-y-2 text-xs">
          {groups.map((group) => (
            <div key={group}>
              <div className="px-2.5 py-1 text-[10px] font-bold uppercase tracking-wider text-on-surface-variant">
                {group}
              </div>
              <div className="space-y-0.5">
                {visibleNav
                  .filter((item) => item.group === group)
                  .map((item) => {
                    const isSubRouteActive =
                      meta.navPath === item.path && location.pathname !== item.path;
                    return (
                      <NavLink
                        key={item.path}
                        to={item.path}
                        end={item.path === '/'}
                        className={({ isActive }) =>
                          isActive || isSubRouteActive
                            ? 'flex items-center gap-2 px-2.5 py-1.5 rounded-lg bg-primary-container text-on-primary font-semibold'
                            : 'flex items-center gap-2 px-2.5 py-1.5 rounded-lg text-on-surface-variant hover:bg-surface-container-high'
                        }
                      >
                        <span className="material-symbols-outlined text-[16px]">{item.icon}</span>
                        <span className="flex-1 truncate">{item.label}</span>
                        {item.path === '/quality/qc-queue' && qcPendingBadge > 0 && (
                          <span
                            data-testid="qc-queue-badge"
                            className="min-w-[18px] h-[18px] px-1.5 rounded-full bg-error text-white text-[10px] font-bold flex items-center justify-center leading-none"
                          >
                            {qcPendingBadge}
                          </span>
                        )}
                      </NavLink>
                    );
                  })}
              </div>
            </div>
          ))}
        </nav>
      </aside>

      {/* Main Content Frame */}
      <div className="pl-60 min-h-screen flex flex-col">
        <header className="fixed top-0 left-60 right-0 h-14 bg-surface border-b border-outline-variant/40 z-40 px-6 flex items-center justify-between">
          <div className="flex items-center gap-2 text-xs">
            <span className="font-semibold text-on-surface-variant">{meta.section}</span>
            <span>/</span>
            <span className="font-semibold text-on-surface">{meta.title}</span>
          </div>

          <div className="flex items-center gap-3">
            <button
              id="global-bell-btn"
              onClick={openDrawer}
              aria-label="Open notifications"
              title="Notifications"
              className="relative w-8 h-8 rounded-lg bg-surface-container-low border border-outline-variant/40 flex items-center justify-center text-on-surface-variant hover:text-on-surface hover:bg-surface-container-high transition-colors"
              type="button"
            >
              <span className="material-symbols-outlined text-[18px]">notifications</span>
              {unreadCount > 0 && (
                <span
                  data-testid="notification-unread-badge"
                  className="absolute -top-1 -right-1 min-w-[16px] h-4 px-1 rounded-full bg-error text-white text-[10px] font-bold flex items-center justify-center leading-none"
                >
                  {unreadCount > 99 ? '99+' : unreadCount}
                </span>
              )}
            </button>

            <span className="px-2 py-0.5 rounded bg-secondary-container text-on-secondary-container text-[10px] font-bold uppercase">
              LIVE
            </span>

            <Link
              to="/profile"
              title={`${user.fullName} — Profile & My Alerts`}
              className="w-8 h-8 rounded-full bg-primary-container text-on-primary flex items-center justify-center font-bold text-xs hover:opacity-90"
            >
              {getInitials(user.fullName)}
            </Link>

            <button
              type="button"
              onClick={handleLogout}
              title="Sign out"
              className="px-2.5 py-1.5 rounded-lg bg-surface-container-low border border-outline-variant/40 text-xs font-semibold text-on-surface-variant hover:bg-surface-container-high hover:text-on-surface flex items-center gap-1"
            >
              <span className="material-symbols-outlined text-[15px]">logout</span>
              <span>Logout</span>
            </button>
          </div>
        </header>

        <div className="pt-14 flex-1 flex flex-col">
          <PageAccessGuard>
            <Outlet />
          </PageAccessGuard>
        </div>
      </div>
    </div>
  );
}
