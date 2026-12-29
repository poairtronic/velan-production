import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertCircle,
  CheckCircle2,
  KeyRound,
  Lock,
  LockOpen,
  Mail,
  Pencil,
  ShieldCheck,
  Trash2,
  UserCheck,
  UserPlus,
  UserX,
  Users,
  X,
} from 'lucide-react';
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

type InspectorTab = 'access' | 'email' | 'profile';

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

  // Docked in-frame side inspector
  const [selectedUserId, setSelectedUserId] = useState<string | null>(null);
  const [inspectorTab, setInspectorTab] = useState<InspectorTab>('access');

  // Create modal
  const [showCreateModal, setShowCreateModal] = useState(false);
  const [formSubmitting, setFormSubmitting] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);

  const [pendingConfirm, setPendingConfirm] = useState<PendingConfirm | null>(null);
  const [confirmSubmitting, setConfirmSubmitting] = useState(false);
  const [confirmError, setConfirmError] = useState<string | null>(null);

  const [tempPasswordModal, setTempPasswordModal] = useState<TempPasswordState | null>(null);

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
  const selectedUser = selectedUserId ? users.find((u) => u.id === selectedUserId) ?? null : null;

  const openInspector = (u: UserSummaryItem, tab: InspectorTab): void => {
    setFormError(null);
    setSelectedUserId(u.id);
    setInspectorTab(tab);
  };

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
      setShowCreateModal(false);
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
      const targetUser = users.find((u) => u.id === userId);
      await updateUser(userId, payload);
      if (targetUser && (targetUser.role === 'OPERATOR' || targetUser.role === 'QC')) {
        await updateUserSections(userId, sectionIds, 'Updated sections via Users & Access');
      }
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
          await queryClient.invalidateQueries({ queryKey: ['iam', 'user-page-access', pendingConfirm.user.id] });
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
          if (selectedUserId === pendingConfirm.user.id) {
            setSelectedUserId(null);
          }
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
  const splitOpen = Boolean(selectedUser);

  return (
    <div className="space-y-4 p-5">
      {/* Page Header */}
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold text-on-surface">Users &amp; Access</h1>
          <p className="mt-0.5 text-sm text-on-surface-variant">
            Manage accounts, roles, lifecycle actions, email preferences, and per-page access control.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Link
            to="/admin/roles"
            className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-outline-variant/60 bg-surface px-3 text-xs font-semibold text-on-surface hover:bg-surface-container-high"
          >
            <ShieldCheck className="h-4 w-4" />
            Role Access Matrix
          </Link>
          <Button
            onClick={() => {
              setFormError(null);
              setShowCreateModal(true);
            }}
          >
            <UserPlus className="mr-1.5 h-4 w-4" />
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
            {toast.kind === 'success' ? (
              <CheckCircle2 className="h-4 w-4" />
            ) : (
              <AlertCircle className="h-4 w-4" />
            )}
            <span>{toast.message}</span>
          </div>
          <button
            type="button"
            onClick={() => setToast(null)}
            className="opacity-70 hover:opacity-100"
            aria-label="Dismiss notification"
          >
            <X className="h-4 w-4" />
          </button>
        </div>
      )}

      {/* KPI Strip */}
      <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        {[
          { label: 'Total Users', value: stats?.total ?? '—', Icon: Users, tone: 'text-on-surface' },
          { label: 'Active', value: stats?.active ?? '—', Icon: CheckCircle2, tone: 'text-emerald-700' },
          { label: 'Inactive', value: stats?.inactive ?? '—', Icon: UserX, tone: 'text-slate-600' },
          { label: 'Locked', value: stats?.locked ?? '—', Icon: Lock, tone: 'text-amber-700' },
        ].map(({ label, value, Icon, tone }) => (
          <div
            key={label}
            className="flex items-center justify-between rounded-xl border border-outline-variant/40 bg-surface px-4 py-2.5"
          >
            <div>
              <div className="text-[11px] font-semibold uppercase tracking-wider text-on-surface-variant">
                {label}
              </div>
              <div className={`mt-0.5 text-xl font-semibold tabular-nums ${tone}`}>{value}</div>
            </div>
            <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-surface-container-low text-on-surface-variant">
              <Icon className="h-4 w-4" />
            </div>
          </div>
        ))}
      </div>

      {/* Main In-Frame Workspace: Full Table OR Split Directory + Docked Side Inspector */}
      <div className={splitOpen ? 'grid grid-cols-1 gap-4 xl:grid-cols-[minmax(380px,42%)_1fr]' : ''}>
        {/* Directory Card */}
        <Card className="min-w-0 overflow-hidden">
          <CardHeader className="space-y-3 border-b border-outline-variant/30 pb-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <CardTitle>User Directory</CardTitle>
                <CardDescription>
                  {usersQuery.isLoading
                    ? 'Loading users...'
                    : `${totalElements} user account${totalElements === 1 ? '' : 's'}`}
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
                placeholder="Search name, login, employee ID..."
                value={searchInput}
                onChange={(e) => setSearchInput(e.target.value)}
                className={splitOpen ? 'h-8 flex-1 min-w-[160px] text-xs' : 'w-64'}
              />
              <select
                value={roleFilter}
                onChange={(e) => {
                  setRoleFilter(e.target.value);
                  setPage(0);
                }}
                aria-label="Filter by role"
                className={`${splitOpen ? 'h-8' : 'h-9'} rounded-md border border-outline-variant/60 bg-surface px-2 text-xs text-on-surface focus:border-primary-container focus:outline-none`}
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
                className={`${splitOpen ? 'h-8' : 'h-9'} rounded-md border border-outline-variant/60 bg-surface px-2 text-xs text-on-surface focus:border-primary-container focus:outline-none`}
              >
                <option value="ALL">All Statuses</option>
                <option value="ACTIVE">Active</option>
                <option value="INACTIVE">Inactive</option>
              </select>
              {!splitOpen && (
                <select
                  value={deptFilter}
                  onChange={(e) => {
                    setDeptFilter(e.target.value);
                    setPage(0);
                  }}
                  aria-label="Filter by department"
                  className="h-9 rounded-md border border-outline-variant/60 bg-surface px-2 text-xs text-on-surface focus:border-primary-container focus:outline-none"
                >
                  <option value="">All Departments</option>
                  {departments.map((d) => (
                    <option key={d.id} value={d.id}>
                      {d.name}
                    </option>
                  ))}
                </select>
              )}
            </div>
          </CardHeader>

          <CardContent className="p-0">
            <div className={splitOpen ? 'max-h-[68vh] overflow-y-auto' : 'overflow-x-auto'}>
              {splitOpen ? (
                /* Compact selectable list when side inspector is open */
                <div className="divide-y divide-outline-variant/30">
                  {users.map((u) => {
                    const isSelected = u.id === selectedUserId;
                    const locked = isUserLocked(u);
                    return (
                      <button
                        key={u.id}
                        type="button"
                        onClick={() => openInspector(u, inspectorTab)}
                        className={`flex w-full items-center justify-between gap-2 px-4 py-3 text-left transition-colors ${
                          isSelected
                            ? 'border-l-4 border-l-primary-container bg-primary-container/5'
                            : 'hover:bg-surface-container-low/40'
                        }`}
                      >
                        <div className="min-w-0 flex-1">
                          <div className="flex items-center gap-1.5">
                            <span className="truncate text-sm font-semibold text-on-surface">
                              {u.name}
                            </span>
                            <Badge variant={u.active ? 'success' : 'secondary'} className="px-1.5 py-0 text-[10px]">
                              {u.active ? 'Active' : 'Inactive'}
                            </Badge>
                            {locked && (
                              <Badge variant="warning" className="px-1.5 py-0 text-[10px]">
                                Locked
                              </Badge>
                            )}
                          </div>
                          <div className="mt-0.5 truncate text-xs text-on-surface-variant">
                            @{u.login} · {ROLE_LABELS[u.role]} · {u.departmentName || u.departmentCode}
                          </div>
                        </div>
                        <span className="text-[11px] font-medium text-on-surface-variant">
                          {formatRelative(u.lastLoginAt)}
                        </span>
                      </button>
                    );
                  })}
                </div>
              ) : (
                /* Full Directory Table */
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
                                    <span className="max-w-[180px] truncate" title={u.email}>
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
                                  <Badge
                                    variant="warning"
                                    title={`Locked until ${new Date(u.lockedUntil!).toLocaleString()}`}
                                  >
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
                                title={
                                  u.lastLoginAt
                                    ? new Date(u.lastLoginAt).toLocaleString()
                                    : 'Never logged in'
                                }
                              >
                                {u.lastLoginAt
                                  ? `Login: ${formatRelative(u.lastLoginAt)}`
                                  : 'Never logged in'}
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
                                    onClick={() => openInspector(u, 'access')}
                                  >
                                    <ShieldCheck className="mr-1 h-3.5 w-3.5" />
                                    Access
                                  </Button>
                                )}
                                <Button
                                  size="sm"
                                  variant="outline"
                                  className="h-7 px-2.5 text-xs"
                                  onClick={() => openInspector(u, 'email')}
                                  title="Email notification preferences (preview UI)"
                                >
                                  <Mail className="mr-1 h-3.5 w-3.5" />
                                  Email
                                </Button>

                                <span className="mx-0.5 h-4 w-px bg-outline-variant/50" />

                                <button
                                  type="button"
                                  title="Edit profile & sections"
                                  onClick={() => openInspector(u, 'profile')}
                                  className="flex h-7 w-7 items-center justify-center rounded-md border border-outline-variant/50 bg-surface text-on-surface-variant hover:bg-surface-container-high hover:text-on-surface"
                                >
                                  <Pencil className="h-3.5 w-3.5" />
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
                                    <LockOpen className="h-3.5 w-3.5" />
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
                                  <KeyRound className="h-3.5 w-3.5" />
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
                                    setPendingConfirm({
                                      kind: 'status',
                                      user: u,
                                      nextActive: !u.active,
                                    });
                                  }}
                                  className={`flex h-7 w-7 items-center justify-center rounded-md border bg-surface disabled:cursor-not-allowed disabled:opacity-40 ${
                                    u.active
                                      ? 'border-outline-variant/50 text-on-surface-variant hover:bg-amber-50 hover:text-amber-800'
                                      : 'border-emerald-200 text-emerald-700 hover:bg-emerald-50'
                                  }`}
                                >
                                  {u.active ? (
                                    <UserX className="h-3.5 w-3.5" />
                                  ) : (
                                    <UserCheck className="h-3.5 w-3.5" />
                                  )}
                                </button>

                                <button
                                  type="button"
                                  title={
                                    isSelf ? 'You cannot delete your own account' : 'Delete user'
                                  }
                                  disabled={isSelf}
                                  onClick={() => {
                                    setConfirmError(null);
                                    setPendingConfirm({ kind: 'delete', user: u });
                                  }}
                                  className="flex h-7 w-7 items-center justify-center rounded-md border border-outline-variant/50 bg-surface text-on-surface-variant hover:border-red-200 hover:bg-red-50 hover:text-red-700 disabled:cursor-not-allowed disabled:opacity-40"
                                >
                                  <Trash2 className="h-3.5 w-3.5" />
                                </button>
                              </div>
                            </td>
                          </tr>
                        );
                      })
                    )}
                  </tbody>
                </table>
              )}
            </div>

            {/* Pagination */}
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-outline-variant/30 px-4 py-2.5 text-xs text-on-surface-variant">
              <div>
                <span className="font-semibold text-on-surface">{startIdx}</span>–
                <span className="font-semibold text-on-surface">{endIdx}</span> of{' '}
                <span className="font-semibold text-on-surface">{totalElements}</span>
              </div>
              <div className="flex items-center gap-1.5">
                {!splitOpen && (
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
                )}
                <Button
                  size="sm"
                  variant="outline"
                  className="h-7 px-2 text-xs"
                  disabled={page <= 0}
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                >
                  Prev
                </Button>
                <span className="px-1">
                  {totalPages === 0 ? 0 : page + 1}/{totalPages}
                </span>
                <Button
                  size="sm"
                  variant="outline"
                  className="h-7 px-2 text-xs"
                  disabled={page + 1 >= totalPages}
                  onClick={() => setPage((p) => p + 1)}
                >
                  Next
                </Button>
              </div>
            </div>
          </CardContent>
        </Card>

        {/* Docked In-Frame Side Inspector */}
        {selectedUser && (
          <Card className="flex min-h-[540px] max-h-[78vh] flex-col overflow-hidden">
            {/* Inspector Header */}
            <div className="space-y-3 border-b border-outline-variant/40 bg-surface px-4 pt-4">
              <div className="flex items-start justify-between gap-2">
                <div className="min-w-0">
                  <div className="flex flex-wrap items-center gap-2">
                    <h2 className="truncate text-base font-semibold text-on-surface">
                      {selectedUser.name}
                    </h2>
                    <Badge variant={selectedUser.active ? 'success' : 'secondary'}>
                      {selectedUser.active ? 'Active' : 'Inactive'}
                    </Badge>
                    {isUserLocked(selectedUser) && <Badge variant="warning">Locked</Badge>}
                  </div>
                  <p className="mt-0.5 text-xs text-on-surface-variant">
                    @{selectedUser.login} · {selectedUser.employeeId}
                    {selectedUser.email ? ` · ${selectedUser.email}` : ''}
                  </p>
                </div>

                <div className="flex shrink-0 items-center gap-1.5">
                  <select
                    aria-label={`Change role for ${selectedUser.name}`}
                    value={selectedUser.role}
                    onChange={(e) => {
                      const nextRole = e.target.value as SystemRole;
                      if (nextRole !== selectedUser.role) {
                        setConfirmError(null);
                        setPendingConfirm({ kind: 'role', user: selectedUser, nextRole });
                      }
                    }}
                    className="h-7 rounded-md border border-outline-variant/60 bg-surface px-2 text-xs font-medium text-on-surface"
                  >
                    {ALL_ROLES.map((r) => (
                      <option key={r} value={r}>
                        {ROLE_LABELS[r]}
                      </option>
                    ))}
                  </select>
                  <button
                    type="button"
                    onClick={() => setSelectedUserId(null)}
                    aria-label="Close side panel"
                    title="Close panel"
                    className="flex h-7 w-7 items-center justify-center rounded-md border border-outline-variant/50 text-on-surface-variant hover:bg-surface-container-high hover:text-on-surface"
                  >
                    <X className="h-4 w-4" />
                  </button>
                </div>
              </div>

              {/* Quick Actions Bar */}
              <div className="flex flex-wrap items-center justify-between gap-2 pb-1">
                <div className="flex items-center gap-1" role="tablist">
                  {canManageAccess && (
                    <button
                      type="button"
                      role="tab"
                      aria-selected={inspectorTab === 'access'}
                      onClick={() => setInspectorTab('access')}
                      className={`inline-flex items-center gap-1.5 rounded-t-md border-b-2 px-3 py-2 text-xs font-semibold transition-colors ${
                        inspectorTab === 'access'
                          ? 'border-primary-container text-primary-container'
                          : 'border-transparent text-on-surface-variant hover:text-on-surface'
                      }`}
                    >
                      <ShieldCheck className="h-3.5 w-3.5" />
                      Page Access
                    </button>
                  )}
                  <button
                    type="button"
                    role="tab"
                    aria-selected={inspectorTab === 'email'}
                    onClick={() => setInspectorTab('email')}
                    className={`inline-flex items-center gap-1.5 rounded-t-md border-b-2 px-3 py-2 text-xs font-semibold transition-colors ${
                      inspectorTab === 'email'
                        ? 'border-primary-container text-primary-container'
                        : 'border-transparent text-on-surface-variant hover:text-on-surface'
                    }`}
                  >
                    <Mail className="h-3.5 w-3.5" />
                    Email Prefs
                  </button>
                  <button
                    type="button"
                    role="tab"
                    aria-selected={inspectorTab === 'profile'}
                    onClick={() => setInspectorTab('profile')}
                    className={`inline-flex items-center gap-1.5 rounded-t-md border-b-2 px-3 py-2 text-xs font-semibold transition-colors ${
                      inspectorTab === 'profile'
                        ? 'border-primary-container text-primary-container'
                        : 'border-transparent text-on-surface-variant hover:text-on-surface'
                    }`}
                  >
                    <Pencil className="h-3.5 w-3.5" />
                    Profile
                  </button>
                </div>

                <div className="flex items-center gap-1 pb-1.5">
                  {isUserLocked(selectedUser) && (
                    <Button
                      size="sm"
                      variant="outline"
                      className="h-7 px-2 text-[11px] border-amber-300 bg-amber-50 text-amber-800 hover:bg-amber-100"
                      onClick={() => {
                        setConfirmError(null);
                        setPendingConfirm({ kind: 'unlock', user: selectedUser });
                      }}
                    >
                      <LockOpen className="mr-1 h-3 w-3" />
                      Unlock
                    </Button>
                  )}
                  <Button
                    size="sm"
                    variant="outline"
                    className="h-7 px-2 text-[11px]"
                    disabled={selectedUser.id === currentUser?.userId}
                    onClick={() => {
                      setConfirmError(null);
                      setPendingConfirm({ kind: 'resetPwd', user: selectedUser });
                    }}
                  >
                    <KeyRound className="mr-1 h-3 w-3" />
                    Reset PWD
                  </Button>
                  <Button
                    size="sm"
                    variant="outline"
                    className="h-7 px-2 text-[11px]"
                    disabled={selectedUser.id === currentUser?.userId && selectedUser.active}
                    onClick={() => {
                      setConfirmError(null);
                      setPendingConfirm({
                        kind: 'status',
                        user: selectedUser,
                        nextActive: !selectedUser.active,
                      });
                    }}
                  >
                    {selectedUser.active ? (
                      <>
                        <UserX className="mr-1 h-3 w-3" />
                        Deactivate
                      </>
                    ) : (
                      <>
                        <UserCheck className="mr-1 h-3 w-3" />
                        Activate
                      </>
                    )}
                  </Button>
                  <Button
                    size="sm"
                    variant="outline"
                    className="h-7 px-2 text-[11px] text-red-700 hover:border-red-200 hover:bg-red-50"
                    disabled={selectedUser.id === currentUser?.userId}
                    onClick={() => {
                      setConfirmError(null);
                      setPendingConfirm({ kind: 'delete', user: selectedUser });
                    }}
                  >
                    <Trash2 className="mr-1 h-3 w-3" />
                    Delete
                  </Button>
                </div>
              </div>
            </div>

            {/* Active Tab Body */}
            <div className="min-h-0 flex-1 overflow-hidden">
              {inspectorTab === 'access' && canManageAccess && (
                <PageAccessModal
                  embedded
                  user={selectedUser}
                  onClose={() => setSelectedUserId(null)}
                  onSaved={(msg) => setToast({ kind: 'success', message: msg })}
                />
              )}
              {inspectorTab === 'email' && (
                <EmailPreferencesModal
                  embedded
                  user={selectedUser}
                  onClose={() => setSelectedUserId(null)}
                  onSaved={(msg) => setToast({ kind: 'success', message: msg })}
                />
              )}
              {inspectorTab === 'profile' && (
                <UserFormModal
                  embedded
                  mode="edit"
                  initialUser={selectedUser}
                  departments={departments}
                  sections={sections}
                  isSubmitting={formSubmitting}
                  error={formError}
                  onSubmitCreate={(payload) => void handleCreateSubmit(payload)}
                  onSubmitEdit={(userId, payload, sectionIds) =>
                    void handleEditSubmit(userId, payload, sectionIds)
                  }
                  onCancel={() => setSelectedUserId(null)}
                />
              )}
            </div>
          </Card>
        )}
      </div>

      {/* Create User Modal */}
      {showCreateModal && (
        <UserFormModal
          mode="create"
          departments={departments}
          sections={sections}
          isSubmitting={formSubmitting}
          error={formError}
          onSubmitCreate={(payload) => void handleCreateSubmit(payload)}
          onSubmitEdit={(userId, payload, sectionIds) =>
            void handleEditSubmit(userId, payload, sectionIds)
          }
          onCancel={() => {
            if (!formSubmitting) setShowCreateModal(false);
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
    </div>
  );
}
