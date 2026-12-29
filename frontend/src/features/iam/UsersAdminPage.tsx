import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/react-query';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { useAuth } from '@/features/iam/AuthContext';
import { ALL_ROLES, ROLE_LABELS, type SystemRole } from '@/features/iam/authTypes';
import { PERMISSIONS } from '@/lib/constants/permissions';
import {
  createUser,
  deleteUser,
  getUserStats,
  listDepartments,
  listSections,
  listUsers,
  resetUserPassword,
  unlockUser,
  updateUser,
  updateUserRole,
  updateUserSections,
  updateUserStatus,
  type CreateUserPayload,
  type UpdateUserPayload,
  type UserSummaryItem,
} from '@/lib/api/iam';
import { ConfirmActionModal } from './users/ConfirmActionModal';
import { EmailPreferencesModal } from './users/EmailPreferencesModal';
import { PageAccessModal } from './users/PageAccessModal';
import { TempPasswordModal } from './users/TempPasswordModal';
import { UserFormModal } from './users/UserFormModal';

type PendingConfirm =
  | { kind: 'role'; user: UserSummaryItem; nextRole: SystemRole }
  | { kind: 'status'; user: UserSummaryItem; nextActive: boolean }
  | { kind: 'resetPwd'; user: UserSummaryItem }
  | { kind: 'unlock'; user: UserSummaryItem }
  | { kind: 'delete'; user: UserSummaryItem };

interface TempPasswordState {
  title: string;
  username: string;
  password: string;
}

function formatRelative(iso: string | null): string {
  if (!iso) return 'Never';
  const dt = new Date(iso);
  const diffMs = Date.now() - dt.getTime();
  const mins = Math.floor(diffMs / 60_000);
  if (mins < 1) return 'Just now';
  if (mins < 60) return `${mins}m ago`;
  const hrs = Math.floor(mins / 60);
  if (hrs < 24) return `${hrs}h ago`;
  const days = Math.floor(hrs / 24);
  if (days < 30) return `${days}d ago`;
  return dt.toLocaleDateString();
}

function isUserLocked(u: UserSummaryItem): boolean {
  return Boolean(u.lockedUntil && new Date(u.lockedUntil).getTime() > Date.now());
}

export function UsersAdminPage(): React.JSX.Element {
  const { user: currentUser } = useAuth();
  const queryClient = useQueryClient();

  const canManageUsers = Boolean(
    currentUser?.roles?.includes('ADMIN') ||
      currentUser?.permissions?.includes(PERMISSIONS.USER_LIFECYCLE_MANAGE),
  );
  const canManageAccess = Boolean(
    currentUser?.roles?.includes('ADMIN') ||
      currentUser?.permissions?.includes(PERMISSIONS.ROLE_PERMISSION_MANAGE),
  );

  // Filters & pagination
  const [searchInput, setSearchInput] = useState('');
  const [search, setSearch] = useState('');
  const [roleFilter, setRoleFilter] = useState('');
  const [statusFilter, setStatusFilter] = useState<'ALL' | 'ACTIVE' | 'INACTIVE'>('ALL');
  const [deptFilter, setDeptFilter] = useState('');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(20);

  // Feedback banner
  const [toast, setToast] = useState<{ kind: 'success' | 'error'; message: string } | null>(null);

  // Modals & drawers
  const [formState, setFormState] = useState<{ mode: 'create' | 'edit'; user?: UserSummaryItem } | null>(
    null,
  );
  const [formSubmitting, setFormSubmitting] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);

  const [pendingConfirm, setPendingConfirm] = useState<PendingConfirm | null>(null);
  const [confirmSubmitting, setConfirmSubmitting] = useState(false);
  const [confirmError, setConfirmError] = useState<string | null>(null);

  const [tempPasswordModal, setTempPasswordModal] = useState<TempPasswordState | null>(null);
  const [accessUser, setAccessUser] = useState<UserSummaryItem | null>(null);
  const [emailPrefsUser, setEmailPrefsUser] = useState<UserSummaryItem | null>(null);

  useEffect(() => {
    const t = window.setTimeout(() => {
      setSearch(searchInput.trim());
      setPage(0);
    }, 250);
    return () => window.clearTimeout(t);
  }, [searchInput]);

  useEffect(() => {
    if (!toast) return;
    const t = window.setTimeout(() => setToast(null), 5000);
    return () => window.clearTimeout(t);
  }, [toast]);

  const usersQuery = useQuery({
    queryKey: ['iam', 'users', { page, size, search, roleFilter, statusFilter, deptFilter }],
    queryFn: () =>
      listUsers({
        page,
        size,
        sort: 'name,asc',
        q: search || undefined,
        role: roleFilter || undefined,
        active: statusFilter === 'ALL' ? undefined : statusFilter === 'ACTIVE',
        departmentId: deptFilter || undefined,
      }),
    placeholderData: keepPreviousData,
    enabled: canManageUsers,
  });

  const statsQuery = useQuery({
    queryKey: ['iam', 'users', 'stats'],
    queryFn: getUserStats,
    enabled: canManageUsers,
  });

  const deptsQuery = useQuery({
    queryKey: ['iam', 'departments', 'active'],
    queryFn: () => listDepartments(true),
    enabled: canManageUsers,
  });

  const sectionsQuery = useQuery({
    queryKey: ['iam', 'sections', 'active'],
    queryFn: () => listSections(true),
    enabled: canManageUsers,
  });

  if (!canManageUsers && !canManageAccess) {
    return (
      <div className="p-6">
        <Card>
          <CardHeader>
            <CardTitle>403 — Access Denied</CardTitle>
            <CardDescription>
              You need USER_LIFECYCLE_MANAGE permission to manage Users &amp; Access.
            </CardDescription>
          </CardHeader>
        </Card>
      </div>
    );
  }

  const users = usersQuery.data?.items ?? [];
  const totalElements = usersQuery.data?.totalElements ?? 0;
  const totalPages = usersQuery.data?.totalPages ?? 0;
  const departments = deptsQuery.data?.items ?? [];
  const sections = sectionsQuery.data?.items ?? [];
  const stats = statsQuery.data;
  const hasActiveFilters = Boolean(search || roleFilter || statusFilter !== 'ALL' || deptFilter);

  const refreshUsers = async (): Promise<void> => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ['iam', 'users'] }),
      queryClient.invalidateQueries({ queryKey: ['iam', 'users', 'stats'] }),
    ]);
  };

  const clearFilters = (): void => {
    setSearchInput('');
    setSearch('');
    setRoleFilter('');
    setStatusFilter('ALL');
    setDeptFilter('');
    setPage(0);
  };

  const handleCreateSubmit = async (payload: CreateUserPayload): Promise<void> => {
    setFormSubmitting(true);
    setFormError(null);
    try {
      const created = await createUser(payload);
      setFormState(null);
      await refreshUsers();
      setTempPasswordModal({
        title: `User Created — ${created.user.name}`,
        username: created.user.login,
        password: created.temporaryPassword,
      });
    } catch (err) {
      setFormError(err instanceof Error ? err.message : 'Failed to create user.');
    } finally {
      setFormSubmitting(false);
    }
  };

  const handleEditSubmit = async (
    userId: string,
    payload: UpdateUserPayload,
    sectionIds: string[],
  ): Promise<void> => {
    setFormSubmitting(true);
    setFormError(null);
    try {
      const targetUser = formState?.user;
      await updateUser(userId, payload);
      if (targetUser && (targetUser.role === 'OPERATOR' || targetUser.role === 'QC')) {
        await updateUserSections(userId, sectionIds, 'Updated sections via Users & Access');
      }
      setFormState(null);
      await refreshUsers();
      setToast({ kind: 'success', message: `Saved profile updates for ${payload.name}.` });
    } catch (err) {
      setFormError(err instanceof Error ? err.message : 'Failed to update user.');
    } finally {
      setFormSubmitting(false);
    }
  };

  const handleConfirm = async (reason: string): Promise<void> => {
    if (!pendingConfirm) return;
    setConfirmSubmitting(true);
    setConfirmError(null);
    try {
      switch (pendingConfirm.kind) {
        case 'role':
          await updateUserRole(pendingConfirm.user.id, pendingConfirm.nextRole, reason || undefined);
          setToast({
            kind: 'success',
            message: `Changed ${pendingConfirm.user.name}'s role to ${ROLE_LABELS[pendingConfirm.nextRole]}.`,
          });
          break;
        case 'status':
          await updateUserStatus(pendingConfirm.user.id, pendingConfirm.nextActive, reason || undefined);
          setToast({
            kind: 'success',
            message: `${pendingConfirm.user.name} is now ${pendingConfirm.nextActive ? 'Active' : 'Inactive'}.`,
          });
          break;
        case 'resetPwd': {
          const res = await resetUserPassword(pendingConfirm.user.id, reason || undefined);
          const target = pendingConfirm.user;
          setPendingConfirm(null);
          await refreshUsers();
          setTempPasswordModal({
            title: `Password Reset — ${target.name}`,
            username: target.login,
            password: res.temporaryPassword,
          });
          return;
        }
        case 'unlock':
          await unlockUser(pendingConfirm.user.id, reason || undefined);
          setToast({ kind: 'success', message: `Unlocked account for ${pendingConfirm.user.name}.` });
          break;
        case 'delete':
          await deleteUser(pendingConfirm.user.id, reason || undefined);
          setToast({ kind: 'success', message: `Removed user ${pendingConfirm.user.name}.` });
          break;
      }
      setPendingConfirm(null);
      await refreshUsers();
    } catch (err) {
      setConfirmError(err instanceof Error ? err.message : 'Action failed.');
    } finally {
      setConfirmSubmitting(false);
    }
  };

  const confirmConfig = pendingConfirm
    ? (() => {
        switch (pendingConfirm.kind) {
          case 'role':
            return {
              title: 'Change User Role',
              description: `Change ${pendingConfirm.user.name} (@${pendingConfirm.user.login}) from ${
                ROLE_LABELS[pendingConfirm.user.role]
              } to ${ROLE_LABELS[pendingConfirm.nextRole]}?`,
              impactNotice:
                'This will sign the user out of all sessions and reset any custom page or permission overrides to the new role defaults.',
              confirmLabel: 'Change Role',
              tone: 'primary' as const,
            };
          case 'status':
            return pendingConfirm.nextActive
              ? {
                  title: 'Activate User Account',
                  description: `Re-enable sign-in access for ${pendingConfirm.user.name} (@${pendingConfirm.user.login})?`,
                  confirmLabel: 'Activate',
                  tone: 'primary' as const,
                }
              : {
                  title: 'Deactivate User Account',
                  description: `Deactivate ${pendingConfirm.user.name} (@${pendingConfirm.user.login})?`,
                  impactNotice:
                    'Active sessions will be revoked immediately and the user will not be able to log in until reactivated.',
                  confirmLabel: 'Deactivate',
                  tone: 'warning' as const,
                };
          case 'resetPwd':
            return {
              title: 'Reset User Password',
              description: `Generate a new temporary password for ${pendingConfirm.user.name} (@${pendingConfirm.user.login})?`,
              impactNotice:
                'Their current password stops working immediately, active sessions are revoked, and they must choose a new password at next login.',
              confirmLabel: 'Reset Password',
              tone: 'warning' as const,
            };
          case 'unlock':
            return {
              title: 'Unlock User Account',
              description: `Clear failed login attempts and unlock ${pendingConfirm.user.name} (@${pendingConfirm.user.login})?`,
              confirmLabel: 'Unlock Account',
              tone: 'primary' as const,
            };
          case 'delete':
            return {
              title: 'Delete User Account',
              description: `Remove ${pendingConfirm.user.name} (@${pendingConfirm.user.login}) from the user directory?`,
              impactNotice:
                'The account will be deactivated, signed out everywhere, and hidden from the directory. Historical audit and production records remain intact.',
              confirmLabel: 'Delete User',
              tone: 'destructive' as const,
            };
        }
      })()
    : null;

  const startIdx = totalElements === 0 ? 0 : page * size + 1;
  const endIdx = Math.min(totalElements, (page + 1) * size);

  return (
    <div className="space-y-5 p-6">
      {/* Page Header */}
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold text-on-surface">Users &amp; Access</h1>
          <p className="mt-0.5 text-sm text-on-surface-variant">
            Manage employee accounts, role assignments, account lifecycle, and per-page access control.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Link
            to="/admin/roles"
            className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-outline-variant/60 bg-surface px-3 text-xs font-semibold text-on-surface hover:bg-surface-container-high"
          >
            <span className="material-symbols-outlined text-[16px]">admin_panel_settings</span>
            Role Access Matrix
          </Link>
          <Button
            onClick={() => {
              setFormError(null);
              setFormState({ mode: 'create' });
            }}
          >
            <span className="material-symbols-outlined mr-1 text-[18px]">person_add</span>
            Add User
          </Button>
        </div>
      </div>

      {/* Feedback Toast */}
      {toast && (
        <div
          role="status"
          className={`flex items-center justify-between gap-3 rounded-lg border px-4 py-2.5 text-xs font-medium ${
            toast.kind === 'success'
              ? 'border-emerald-200 bg-emerald-50 text-emerald-900'
              : 'border-error/30 bg-error/10 text-error'
          }`}
        >
          <div className="flex items-center gap-2">
            <span className="material-symbols-outlined text-[16px]">
              {toast.kind === 'success' ? 'check_circle' : 'error'}
            </span>
            <span>{toast.message}</span>
          </div>
          <button
            type="button"
            onClick={() => setToast(null)}
            className="opacity-70 hover:opacity-100"
            aria-label="Dismiss notification"
          >
            <span className="material-symbols-outlined text-[16px]">close</span>
          </button>
        </div>
      )}

      {/* KPI Strip */}
      <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        {[
          { label: 'Total Users', value: stats?.total ?? '—', icon: 'group', tone: 'text-on-surface' },
          { label: 'Active', value: stats?.active ?? '—', icon: 'check_circle', tone: 'text-emerald-700' },
          { label: 'Inactive', value: stats?.inactive ?? '—', icon: 'person_off', tone: 'text-slate-600' },
          { label: 'Locked', value: stats?.locked ?? '—', icon: 'lock', tone: 'text-amber-700' },
        ].map((kpi) => (
          <div
            key={kpi.label}
            className="flex items-center justify-between rounded-xl border border-outline-variant/40 bg-surface px-4 py-3"
          >
            <div>
              <div className="text-[11px] font-semibold uppercase tracking-wider text-on-surface-variant">
                {kpi.label}
              </div>
              <div className={`mt-1 text-2xl font-semibold tabular-nums ${kpi.tone}`}>{kpi.value}</div>
            </div>
            <div className="flex h-9 w-9 items-center justify-center rounded-lg bg-surface-container-low text-on-surface-variant">
              <span className="material-symbols-outlined text-[20px]">{kpi.icon}</span>
            </div>
          </div>
        ))}
      </div>

      {/* Directory Card */}
      <Card>
        <CardHeader className="space-y-3 border-b border-outline-variant/30 pb-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <CardTitle>User Directory</CardTitle>
              <CardDescription>
                {usersQuery.isLoading ? 'Loading users...' : `${totalElements} user account${totalElements === 1 ? '' : 's'}`}
              </CardDescription>
            </div>
            {hasActiveFilters && (
              <Button variant="outline" size="sm" onClick={clearFilters}>
                Clear Filters
              </Button>
            )}
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <Input
              placeholder="Search name, login, employee ID, email..."
              value={searchInput}
              onChange={(e) => setSearchInput(e.target.value)}
              className="w-72"
            />
            <select
              value={roleFilter}
              onChange={(e) => {
                setRoleFilter(e.target.value);
                setPage(0);
              }}
              aria-label="Filter by role"
              className="h-9 rounded-md border border-outline-variant/60 bg-surface px-2.5 text-xs text-on-surface focus:border-primary-container focus:outline-none"
            >
              <option value="">All Roles</option>
              {ALL_ROLES.map((r) => (
                <option key={r} value={r}>
                  {ROLE_LABELS[r]}
                </option>
              ))}
            </select>
            <select
              value={statusFilter}
              onChange={(e) => {
                setStatusFilter(e.target.value as 'ALL' | 'ACTIVE' | 'INACTIVE');
                setPage(0);
              }}
              aria-label="Filter by status"
              className="h-9 rounded-md border border-outline-variant/60 bg-surface px-2.5 text-xs text-on-surface focus:border-primary-container focus:outline-none"
            >
              <option value="ALL">All Statuses</option>
              <option value="ACTIVE">Active</option>
              <option value="INACTIVE">Inactive</option>
            </select>
            <select
              value={deptFilter}
              onChange={(e) => {
                setDeptFilter(e.target.value);
                setPage(0);
              }}
              aria-label="Filter by department"
              className="h-9 rounded-md border border-outline-variant/60 bg-surface px-2.5 text-xs text-on-surface focus:border-primary-container focus:outline-none"
            >
              <option value="">All Departments</option>
              {departments.map((d) => (
                <option key={d.id} value={d.id}>
                  {d.name}
                </option>
              ))}
            </select>
          </div>
        </CardHeader>

        <CardContent className="p-0">
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-outline-variant/40 bg-surface-container-low/70 text-left text-[11px] font-bold uppercase tracking-wider text-on-surface-variant">
                  <th className="px-4 py-3">User &amp; Contact</th>
                  <th className="px-4 py-3">Department</th>
                  <th className="px-4 py-3">Role</th>
                  <th className="px-4 py-3">Status</th>
                  <th className="px-4 py-3">Activity</th>
                  <th className="px-4 py-3 text-right">Access &amp; Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-outline-variant/30">
                {usersQuery.isError ? (
                  <tr>
                    <td colSpan={6} className="px-4 py-6 text-xs text-error">
                      {usersQuery.error instanceof Error
                        ? usersQuery.error.message
                        : 'Failed to load users.'}
                    </td>
                  </tr>
                ) : users.length === 0 && !usersQuery.isLoading ? (
                  <tr>
                    <td colSpan={6} className="px-4 py-8 text-center text-xs text-on-surface-variant">
                      No users match your current filters.
                    </td>
                  </tr>
                ) : (
                  users.map((u) => {
                    const isSelf = u.id === currentUser?.userId;
                    const locked = isUserLocked(u);
                    return (
                      <tr key={u.id} className="hover:bg-surface-container-low/30">
                        <td className="px-4 py-3">
                          <div className="flex items-center gap-1.5">
                            <span className="font-semibold text-on-surface">{u.name}</span>
                            {isSelf && (
                              <span className="rounded bg-surface-container-high px-1.5 py-0.5 text-[10px] font-medium text-on-surface-variant">
                                You
                              </span>
                            )}
                          </div>
                          <div className="mt-0.5 flex flex-wrap items-center gap-x-2 text-xs text-on-surface-variant">
                            <span className="font-mono text-[11px]">@{u.login}</span>
                            <span>·</span>
                            <span>{u.employeeId}</span>
                            {u.email && (
                              <>
                                <span>·</span>
                                <span className="truncate max-w-[180px]" title={u.email}>
                                  {u.email}
                                </span>
                              </>
                            )}
                          </div>
                        </td>

                        <td className="px-4 py-3">
                          <Badge variant="outline">{u.departmentName || u.departmentCode || '—'}</Badge>
                        </td>

                        <td className="px-4 py-3">
                          <select
                            aria-label={`Change role for ${u.name}`}
                            value={u.role}
                            onChange={(e) => {
                              const nextRole = e.target.value as SystemRole;
                              if (nextRole !== u.role) {
                                setConfirmError(null);
                                setPendingConfirm({ kind: 'role', user: u, nextRole });
                              }
                            }}
                            className="h-8 rounded-md border border-outline-variant/60 bg-surface px-2 text-xs font-medium text-on-surface focus:border-primary-container focus:outline-none"
                          >
                            {ALL_ROLES.map((r) => (
                              <option key={r} value={r}>
                                {ROLE_LABELS[r]}
                              </option>
                            ))}
                          </select>
                        </td>

                        <td className="px-4 py-3">
                          <div className="flex flex-wrap items-center gap-1.5">
                            <Badge variant={u.active ? 'success' : 'secondary'}>
                              {u.active ? 'Active' : 'Inactive'}
                            </Badge>
                            {locked && (
                              <Badge variant="warning" title={`Locked until ${new Date(u.lockedUntil!).toLocaleString()}`}>
                                Locked
                              </Badge>
                            )}
                            {u.mustChangePassword && (
                              <span
                                title="User must change password on next sign-in"
                                className="rounded border border-amber-200 bg-amber-50 px-1.5 py-0.5 text-[10px] font-medium text-amber-800"
                              >
                                Reset pending
                              </span>
                            )}
                          </div>
                        </td>

                        <td className="px-4 py-3 text-xs">
                          <div
                            className="text-on-surface"
                            title={u.lastLoginAt ? new Date(u.lastLoginAt).toLocaleString() : 'Never logged in'}
                          >
                            {u.lastLoginAt ? `Login: ${formatRelative(u.lastLoginAt)}` : 'Never logged in'}
                          </div>
                          <div className="mt-0.5 text-[11px] text-on-surface-variant">
                            Joined {new Date(u.createdAt).toLocaleDateString()}
                          </div>
                        </td>

                        <td className="px-4 py-3">
                          <div className="flex flex-wrap items-center justify-end gap-1.5">
                            {canManageAccess && (
                              <Button
                                size="sm"
                                variant="outline"
                                className="h-7 px-2.5 text-xs"
                                onClick={() => setAccessUser(u)}
                              >
                                <span className="material-symbols-outlined mr-1 text-[14px]">shield</span>
                                Access
                              </Button>
                            )}
                            <Button
                              size="sm"
                              variant="outline"
                              className="h-7 px-2.5 text-xs"
                              onClick={() => setEmailPrefsUser(u)}
                              title="Email notification preferences (preview UI)"
                            >
                              <span className="material-symbols-outlined mr-1 text-[14px]">mail</span>
                              Email
                            </Button>

                            <span className="mx-0.5 h-4 w-px bg-outline-variant/50" />

                            <button
                              type="button"
                              title="Edit profile & sections"
                              onClick={() => {
                                setFormError(null);
                                setFormState({ mode: 'edit', user: u });
                              }}
                              className="flex h-7 w-7 items-center justify-center rounded-md border border-outline-variant/50 bg-surface text-on-surface-variant hover:bg-surface-container-high hover:text-on-surface"
                            >
                              <span className="material-symbols-outlined text-[15px]">edit</span>
                            </button>

                            {locked && (
                              <button
                                type="button"
                                title="Unlock account"
                                onClick={() => {
                                  setConfirmError(null);
                                  setPendingConfirm({ kind: 'unlock', user: u });
                                }}
                                className="flex h-7 w-7 items-center justify-center rounded-md border border-amber-300 bg-amber-50 text-amber-800 hover:bg-amber-100"
                              >
                                <span className="material-symbols-outlined text-[15px]">lock_open</span>
                              </button>
                            )}

                            <button
                              type="button"
                              title={
                                isSelf
                                  ? 'Use Profile page to change your own password'
                                  : 'Reset password'
                              }
                              disabled={isSelf}
                              onClick={() => {
                                setConfirmError(null);
                                setPendingConfirm({ kind: 'resetPwd', user: u });
                              }}
                              className="flex h-7 w-7 items-center justify-center rounded-md border border-outline-variant/50 bg-surface text-on-surface-variant hover:bg-amber-50 hover:text-amber-800 disabled:cursor-not-allowed disabled:opacity-40"
                            >
                              <span className="material-symbols-outlined text-[15px]">key</span>
                            </button>

                            <button
                              type="button"
                              title={
                                isSelf && u.active
                                  ? 'You cannot deactivate your own account'
                                  : u.active
                                    ? 'Deactivate user'
                                    : 'Activate user'
                              }
                              disabled={isSelf && u.active}
                              onClick={() => {
                                setConfirmError(null);
                                setPendingConfirm({ kind: 'status', user: u, nextActive: !u.active });
                              }}
                              className={`flex h-7 w-7 items-center justify-center rounded-md border bg-surface disabled:cursor-not-allowed disabled:opacity-40 ${
                                u.active
                                  ? 'border-outline-variant/50 text-on-surface-variant hover:bg-amber-50 hover:text-amber-800'
                                  : 'border-emerald-200 text-emerald-700 hover:bg-emerald-50'
                              }`}
                            >
                              <span className="material-symbols-outlined text-[15px]">
                                {u.active ? 'person_off' : 'person_check'}
                              </span>
                            </button>

                            <button
                              type="button"
                              title={isSelf ? 'You cannot delete your own account' : 'Delete user'}
                              disabled={isSelf}
                              onClick={() => {
                                setConfirmError(null);
                                setPendingConfirm({ kind: 'delete', user: u });
                              }}
                              className="flex h-7 w-7 items-center justify-center rounded-md border border-outline-variant/50 bg-surface text-on-surface-variant hover:border-red-200 hover:bg-red-50 hover:text-red-700 disabled:cursor-not-allowed disabled:opacity-40"
                            >
                              <span className="material-symbols-outlined text-[15px]">delete</span>
                            </button>
                          </div>
                        </td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>

          {/* Pagination */}
          <div className="flex flex-wrap items-center justify-between gap-3 border-t border-outline-variant/30 px-4 py-3 text-xs text-on-surface-variant">
            <div>
              Showing <span className="font-semibold text-on-surface">{startIdx}</span>–
              <span className="font-semibold text-on-surface">{endIdx}</span> of{' '}
              <span className="font-semibold text-on-surface">{totalElements}</span>
            </div>
            <div className="flex items-center gap-2">
              <select
                value={size}
                onChange={(e) => {
                  setSize(Number(e.target.value));
                  setPage(0);
                }}
                aria-label="Rows per page"
                className="h-7 rounded border border-outline-variant/60 bg-surface px-1.5 text-xs text-on-surface"
              >
                <option value={20}>20 / page</option>
                <option value={50}>50 / page</option>
                <option value={100}>100 / page</option>
              </select>
              <Button
                size="sm"
                variant="outline"
                className="h-7 px-2.5 text-xs"
                disabled={page <= 0}
                onClick={() => setPage((p) => Math.max(0, p - 1))}
              >
                Previous
              </Button>
              <span className="px-1">
                Page {totalPages === 0 ? 0 : page + 1} of {totalPages}
              </span>
              <Button
                size="sm"
                variant="outline"
                className="h-7 px-2.5 text-xs"
                disabled={page + 1 >= totalPages}
                onClick={() => setPage((p) => p + 1)}
              >
                Next
              </Button>
            </div>
          </div>
        </CardContent>
      </Card>

      {/* Modals */}
      {formState && (
        <UserFormModal
          mode={formState.mode}
          initialUser={formState.user}
          departments={departments}
          sections={sections}
          isSubmitting={formSubmitting}
          error={formError}
          onSubmitCreate={(payload) => void handleCreateSubmit(payload)}
          onSubmitEdit={(userId, payload, sectionIds) =>
            void handleEditSubmit(userId, payload, sectionIds)
          }
          onCancel={() => {
            if (!formSubmitting) setFormState(null);
          }}
        />
      )}

      {pendingConfirm && confirmConfig && (
        <ConfirmActionModal
          title={confirmConfig.title}
          description={confirmConfig.description}
          impactNotice={confirmConfig.impactNotice}
          confirmLabel={confirmConfig.confirmLabel}
          tone={confirmConfig.tone}
          isSubmitting={confirmSubmitting}
          error={confirmError}
          onConfirm={(reason) => void handleConfirm(reason)}
          onCancel={() => {
            if (!confirmSubmitting) setPendingConfirm(null);
          }}
        />
      )}

      {tempPasswordModal && (
        <TempPasswordModal
          title={tempPasswordModal.title}
          username={tempPasswordModal.username}
          temporaryPassword={tempPasswordModal.password}
          onClose={() => setTempPasswordModal(null)}
        />
      )}

      {accessUser && (
        <PageAccessModal
          user={accessUser}
          onClose={() => setAccessUser(null)}
          onSaved={(msg) => setToast({ kind: 'success', message: msg })}
        />
      )}

      {emailPrefsUser && (
        <EmailPreferencesModal
          user={emailPrefsUser}
          onClose={() => setEmailPrefsUser(null)}
          onSaved={(msg) => setToast({ kind: 'success', message: msg })}
        />
      )}
    </div>
  );
}
