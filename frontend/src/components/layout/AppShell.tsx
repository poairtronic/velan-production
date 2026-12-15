import React from 'react';
import { Link, NavLink, Outlet, useNavigate } from 'react-router-dom';
import { LogOut, User as UserIcon } from 'lucide-react';
import { NotificationBell } from '@/features/notification/NotificationBell';
import { useAuth } from '@/features/iam/AuthContext';
import { ALL_ROLES, ROLE_LABELS, type SystemRole } from '@/features/iam/authTypes';
import { NAV_ITEMS } from '@/routes/navigation';
import { Button } from '@/components/ui/button';
import { Badge } from '@/components/ui/badge';

export function AppShell(): React.JSX.Element {
  const { user, logout, switchDevRole } = useAuth();
  const navigate = useNavigate();

  if (!user) return <Outlet />;

  const visibleNav = NAV_ITEMS.filter((item) => item.roles.includes(user.role));
  const groups = Array.from(new Set(visibleNav.map((i) => i.group)));

  const handleLogout = (): void => {
    logout();
    navigate('/login');
  };

  return (
    <div className="min-h-screen flex bg-surface-dim text-text-primary">
      {/* Glacier Dark Sidebar */}
      <aside className="w-64 shrink-0 bg-neutral text-white flex flex-col border-r border-white/10">
        <div className="h-14 px-4 flex items-center gap-2.5 border-b border-white/10">
          <div className="h-8 w-8 rounded-md bg-primary text-on-primary flex items-center justify-center font-bold text-sm">
            VP
          </div>
          <div className="leading-tight">
            <div className="text-sm font-semibold">Velan Production</div>
            <div className="text-[11px] text-accent">MES · Phase 43</div>
          </div>
        </div>

        <nav className="flex-1 overflow-y-auto px-3 py-4 space-y-5">
          {groups.map((group) => (
            <div key={group} className="space-y-1">
              <div className="px-2.5 text-[11px] font-semibold uppercase tracking-wider text-accent">
                {group}
              </div>
              {visibleNav
                .filter((item) => item.group === group)
                .map((item) => (
                  <NavLink
                    key={item.path}
                    to={item.path}
                    end={item.path === '/'}
                    className={({ isActive }) =>
                      `block rounded-md px-2.5 py-1.5 text-sm transition-colors ${
                        isActive
                          ? 'bg-primary text-on-primary font-medium'
                          : 'text-white/80 hover:bg-white/10 hover:text-white'
                      }`
                    }
                  >
                    {item.label}
                  </NavLink>
                ))}
            </div>
          ))}
        </nav>

        <div className="p-3 border-t border-white/10 text-xs text-accent">
          Role: <span className="text-white font-medium">{ROLE_LABELS[user.role]}</span>
        </div>
      </aside>

      {/* Main Content */}
      <div className="flex-1 flex flex-col min-w-0">
        <header className="h-14 bg-surface border-b border-border px-6 flex items-center justify-between gap-4">
          <div className="flex items-center gap-2">
            <Badge variant="secondary">Dev Role Switcher</Badge>
            <select
              aria-label="Switch Role"
              value={user.role}
              onChange={(e) => switchDevRole(e.target.value as SystemRole)}
              className="h-8 rounded-md border border-border bg-surface-dim px-2 text-xs font-medium text-text-primary"
            >
              {ALL_ROLES.map((r) => (
                <option key={r} value={r}>
                  {ROLE_LABELS[r]}
                </option>
              ))}
            </select>
          </div>

          <div className="flex items-center gap-2">
            <NotificationBell />
            <Link to="/profile">
              <Button variant="ghost" size="sm" className="gap-1.5">
                <UserIcon className="h-4 w-4" />
                <span>{user.fullName}</span>
              </Button>
            </Link>
            <Button variant="outline" size="sm" onClick={handleLogout} className="gap-1.5">
              <LogOut className="h-3.5 w-3.5" />
              <span>Logout</span>
            </Button>
          </div>
        </header>

        <main className="flex-1 p-6 overflow-y-auto">
          <Outlet />
        </main>
      </div>
    </div>
  );
}
