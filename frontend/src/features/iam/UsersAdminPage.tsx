import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertCircle,
  Calendar,
  CheckCircle2,
  KeyRound,
  LockOpen,
  Mail,
  Pencil,
  Plus,
  Search,
  Shield,
  SlidersHorizontal,
  Trash2,
  UserCheck,
  X,
} from 'lucide-react';
import { useAuth } from '@/features/iam/AuthContext';
import { ALL_ROLES, ROLE_LABELS, type SystemRole } from '@/features/iam/authTypes';
import { PERMISSIONS } from '@/lib/constants/permissions';
import {
  createUser,
  deleteUser,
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

const ROLE_BADGE_STYLES: Record<SystemRole, string> = {
  ADMIN: 'border-indigo-200 bg-indigo-50 text-indigo-700',
  PM: 'border-amber-200 bg-amber-50 text-amber-700',
  DESIGNER: 'border-purple-200 bg-purple-50 text-purple-700',
  OPERATOR: 'border-blue-200 bg-blue-50 text-blue-700',
  QC: 'border-emerald-200 bg-emerald-50 text-emerald-700',
  MANAGEMENT: 'border-slate-300 bg-slate-100 text-slate-700',
};

const SHORT_ROLE_LABELS: Record<SystemRole, string> = {
  ADMIN: 'Admin',
  PM: 'PM',
  DESIGNER: 'Designer',
  OPERATOR: 'Operator',
  QC: 'QC',
  MANAGEMENT: 'Mgmt',
};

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

  // Search, filters & pagination
  const [searchInput, setSearchInput] = useState('');
  const [search, setSearch] = useState('');
  const [roleFilter, setRoleFilter] = useState('');
  const [statusFilter, setStatusFilter] = useState<'ALL' | 'ACTIVE' | 'INACTIVE'>('ALL');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(20);

  // Toast banner
  const [toast, setToast] = useState<{ kind: 'success' | 'error'; message: string } | null>(null);

  // Modals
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
    queryKey: ['iam', 'users', { page, size, search, roleFilter, statusFilter }],
    queryFn: () =>
      listUsers({
        page,
        size,
        sort: 'name,asc',
        q: search || undefined,
        role: roleFilter || undefined,
        active: statusFilter === 'ALL' ? undefined : statusFilter === 'ACTIVE',
      }),
    placeholderData: keepPreviousData,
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
        <div className="rounded-xl border border-slate-200 bg-white p-6">
          <h2 className="text-lg font-semibold text-slate-900">403 — Access Denied</h2>
          <p className="mt-1 text-sm text-slate-500">
            You need USER_LIFECYCLE_MANAGE permission to manage Users &amp; Access.
          </p>
        </div>
      </div>
    );
  }

  const users = usersQuery.data?.items ?? [];
  const totalElements = usersQuery.data?.totalElements ?? 0;
  const totalPages = usersQuery.data?.totalPages ?? 0;
  const departments = deptsQuery.data?.items ?? [];
  const sections = sectionsQuery.data?.items ?? [];

  const refreshUsers = async (): Promise<void> => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ['iam', 'users'] }),
      queryClient.invalidateQueries({ queryKey: ['iam', 'users', 'stats'] }),
    ]);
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
      const targetUser = users.find((u) => u.id === userId);
      await updateUser(userId, payload);
      if (targetUser && (targetUser.role === 'OPERATOR' || targetUser.role === 'QC')) {
        await updateUserSections(userId, sectionIds, 'Updated sections via Users Master');
      }
      setFormState(null);
      await refreshUsers();
      setToast({ kind: 'success', message: `Updated profile for ${payload.name}.` });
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
          await queryClient.invalidateQueries({
            queryKey: ['iam', 'user-page-access', pendingConfirm.user.id],
          });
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
          setToast({ kind: 'success', message: `Deleted user ${pendingConfirm.user.name}.` });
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
                'This will sign the user out of all sessions and reset custom module/page access overrides to the new role defaults.',
              confirmLabel: 'Change Role',
              tone: 'primary' as const,
            };
          case 'status':
            return pendingConfirm.nextActive
              ? {
                  title: 'Activate User',
                  description: `Re-enable access for ${pendingConfirm.user.name} (@${pendingConfirm.user.login})?`,
                  confirmLabel: 'Activate',
                  tone: 'primary' as const,
                }
              : {
                  title: 'Deactivate User',
                  description: `Deactivate ${pendingConfirm.user.name} (@${pendingConfirm.user.login})?`,
                  impactNotice:
                    'Active sessions are revoked immediately and the user cannot sign in until reactivated.',
                  confirmLabel: 'Deactivate',
                  tone: 'warning' as const,
                };
          case 'resetPwd':
            return {
              title: 'Reset Password',
              description: `Generate a new temporary password for ${pendingConfirm.user.name} (@${pendingConfirm.user.login})?`,
              impactNotice:
                'Their current password stops working immediately and they must set a new password at next login.',
              confirmLabel: 'Reset PWD',
              tone: 'warning' as const,
            };
          case 'unlock':
            return {
              title: 'Unlock Account',
              description: `Clear failed login attempts and unlock ${pendingConfirm.user.name}?`,
              confirmLabel: 'Unlock',
              tone: 'primary' as const,
            };
          case 'delete':
            return {
              title: 'Delete User',
              description: `Delete ${pendingConfirm.user.name} (@${pendingConfirm.user.login}) from Users Master?`,
              impactNotice:
                'The account is deactivated, signed out everywhere, and hidden from the directory. Historical audit records remain intact.',
              confirmLabel: 'Delete',
              tone: 'destructive' as const,
            };
        }
      })()
    : null;

  const startIdx = totalElements === 0 ? 0 : page * size + 1;
  const endIdx = Math.min(totalElements, (page + 1) * size);

  return (
    <div className="min-h-full bg-slate-50/60 p-6 space-y-5">
      {/* Header matching reference screenshot */}
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold tracking-tight text-slate-900">
            Users Master &amp; Access Control
          </h1>
          <p className="mt-1 text-sm text-slate-500">
            Manage employee accounts, assign system roles, configure departments, and control active access.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2.5">
          <Link
            to="/admin/roles"
            className="inline-flex h-10 items-center gap-2 rounded-lg border border-slate-200 bg-white px-4 text-sm font-medium text-slate-700 shadow-sm transition-colors hover:bg-slate-50"
          >
            <SlidersHorizontal className="h-4 w-4 text-slate-500" />
            Role Access Matrix
          </Link>
          <button
            type="button"
            onClick={() => {
              setFormError(null);
              setFormState({ mode: 'create' });
            }}
            className="inline-flex h-10 items-center gap-1.5 rounded-lg bg-indigo-600 px-4 text-sm font-semibold text-white shadow-sm transition-colors hover:bg-indigo-700"
          >
            <Plus className="h-4 w-4" />
            New User
          </button>
        </div>
      </div>

      {/* Toast */}
      {toast && (
        <div
          role="status"
          className={`flex items-center justify-between gap-3 rounded-lg border px-4 py-2.5 text-sm font-medium ${
            toast.kind === 'success'
              ? 'border-emerald-200 bg-emerald-50 text-emerald-800'
              : 'border-red-200 bg-red-50 text-red-700'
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
          <button type="button" onClick={() => setToast(null)} aria-label="Dismiss">
            <X className="h-4 w-4 opacity-70 hover:opacity-100" />
          </button>
        </div>
      )}

      {/* Search & optional filters bar */}
      <div className="flex flex-wrap items-center gap-3">
        <div className="relative w-full max-w-sm">
          <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
          <input
            type="text"
            value={searchInput}
            onChange={(e) => setSearchInput(e.target.value)}
            placeholder="Search..."
            className="h-10 w-full rounded-lg border border-slate-200 bg-white pl-9 pr-3 text-sm text-slate-900 shadow-sm placeholder:text-slate-400 focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-100"
          />
        </div>

        <select
          value={roleFilter}
          onChange={(e) => {
            setRoleFilter(e.target.value);
            setPage(0);
          }}
          aria-label="Filter by role"
          className="h-10 rounded-lg border border-slate-200 bg-white px-3 text-sm text-slate-700 shadow-sm focus:border-indigo-500 focus:outline-none"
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
          className="h-10 rounded-lg border border-slate-200 bg-white px-3 text-sm text-slate-700 shadow-sm focus:border-indigo-500 focus:outline-none"
        >
          <option value="ALL">All Status</option>
          <option value="ACTIVE">Active</option>
          <option value="INACTIVE">Inactive</option>
        </select>
      </div>

      {/* Main Users Table matching reference screenshot */}
      <div className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-sm">
        <div className="overflow-x-auto">
          <table className="w-full min-w-[1040px] border-collapse text-left">
            <thead>
              <tr className="border-b border-slate-200 bg-slate-50/80 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                <th className="px-5 py-3.5">User / Department</th>
                <th className="px-4 py-3.5">Assigned Role</th>
                <th className="px-4 py-3.5">Active Status</th>
                <th className="px-4 py-3.5">Access &amp; Notifications</th>
                <th className="px-5 py-3.5">Member Since / Last Login</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {usersQuery.isError ? (
                <tr>
                  <td colSpan={5} className="px-5 py-8 text-sm text-red-600">
                    {usersQuery.error instanceof Error
                      ? usersQuery.error.message
                      : 'Failed to load users.'}
                  </td>
                </tr>
              ) : usersQuery.isLoading ? (
                <tr>
                  <td colSpan={5} className="px-5 py-8 text-sm text-slate-500">
                    Loading users...
                  </td>
                </tr>
              ) : users.length === 0 ? (
                <tr>
                  <td colSpan={5} className="px-5 py-10 text-center text-sm text-slate-500">
                    No users found.
                  </td>
                </tr>
              ) : (
                users.map((u) => {
                  const isSelf = u.id === currentUser?.userId;
                  const locked = isUserLocked(u);
                  return (
                    <tr key={u.id} className="align-middle transition-colors hover:bg-slate-50/70">
                      {/* 1. USER / DEPARTMENT */}
                      <td className="px-5 py-4">
                        <div className="flex items-center gap-2">
                          <span className="text-sm font-semibold text-slate-900">{u.name}</span>
                          {isSelf && (
                            <span className="rounded bg-slate-100 px-1.5 py-0.5 text-[10px] font-semibold text-slate-500">
                              You
                            </span>
                          )}
                          <button
                            type="button"
                            title="Edit user profile & department"
                            onClick={() => {
                              setFormError(null);
                              setFormState({ mode: 'edit', user: u });
                            }}
                            className="rounded p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
                          >
                            <Pencil className="h-3.5 w-3.5" />
                          </button>
                        </div>
                        <div className="mt-0.5 text-xs text-slate-400">
                          {u.email ?? `@${u.login}`}
                        </div>
                        <div className="mt-0.5 text-xs italic text-slate-500">
                          {u.departmentName || 'No Department'}
                        </div>
                      </td>

                      {/* 2. ASSIGNED ROLE */}
                      <td className="px-4 py-4">
                        <div className="flex items-center gap-2">
                          <span
                            className={`inline-flex shrink-0 items-center rounded-full border px-2.5 py-0.5 text-xs font-semibold ${
                              ROLE_BADGE_STYLES[u.role] ?? 'border-slate-200 bg-slate-50 text-slate-700'
                            }`}
                          >
                            {SHORT_ROLE_LABELS[u.role] ?? u.role}
                          </span>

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
                            className="h-9 min-w-[190px] cursor-pointer rounded-lg border border-slate-300 bg-white px-3 text-xs font-medium text-slate-800 shadow-sm focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                          >
                            {ALL_ROLES.map((r) => (
                              <option key={r} value={r}>
                                {r === u.role
                                  ? `${ROLE_LABELS[r]} (Current)`
                                  : `Change to ${ROLE_LABELS[r]}`}
                              </option>
                            ))}
                          </select>
                        </div>
                      </td>

                      {/* 3. ACTIVE STATUS + INLINE ACTION PILLS */}
                      <td className="px-4 py-4">
                        <div className="flex flex-wrap items-center gap-2">
                          <span
                            className={`inline-flex h-8 items-center rounded-lg px-3 text-xs font-semibold ${
                              u.active
                                ? 'bg-emerald-100 text-emerald-800'
                                : 'bg-slate-200 text-slate-600'
                            }`}
                          >
                            {u.active ? 'Active' : 'Inactive'}
                          </span>

                          {locked && (
                            <button
                              type="button"
                              onClick={() => {
                                setConfirmError(null);
                                setPendingConfirm({ kind: 'unlock', user: u });
                              }}
                              className="inline-flex h-8 items-center gap-1 rounded-lg border border-amber-300 bg-amber-50 px-2.5 text-xs font-semibold text-amber-800 hover:bg-amber-100"
                            >
                              <LockOpen className="h-3.5 w-3.5" />
                              Unlock
                            </button>
                          )}

                          <button
                            type="button"
                            disabled={isSelf && u.active}
                            title={
                              isSelf && u.active
                                ? 'You cannot deactivate your own account'
                                : u.active
                                  ? 'Deactivate account'
                                  : 'Activate account'
                            }
                            onClick={() => {
                              setConfirmError(null);
                              setPendingConfirm({
                                kind: 'status',
                                user: u,
                                nextActive: !u.active,
                              });
                            }}
                            className={`inline-flex h-8 items-center gap-1 rounded-lg border px-3 text-xs font-semibold transition-colors disabled:cursor-not-allowed disabled:opacity-45 ${
                              u.active
                                ? 'border-rose-200 bg-rose-50 text-rose-700 hover:bg-rose-100'
                                : 'border-emerald-200 bg-emerald-50 text-emerald-700 hover:bg-emerald-100'
                            }`}
                          >
                            {!u.active && <UserCheck className="h-3.5 w-3.5" />}
                            {u.active ? 'Deactivate' : 'Activate'}
                          </button>

                          <button
                            type="button"
                            disabled={isSelf}
                            title={
                              isSelf
                                ? 'Use Profile page to change your own password'
                                : 'Reset password'
                            }
                            onClick={() => {
                              setConfirmError(null);
                              setPendingConfirm({ kind: 'resetPwd', user: u });
                            }}
                            className="inline-flex h-8 items-center gap-1 rounded-lg border border-amber-200 bg-amber-50 px-2.5 text-xs font-semibold text-amber-800 transition-colors hover:bg-amber-100 disabled:cursor-not-allowed disabled:opacity-45"
                          >
                            <KeyRound className="h-3.5 w-3.5" />
                            <span>Reset PWD</span>
                          </button>

                          <button
                            type="button"
                            disabled={isSelf}
                            title={isSelf ? 'You cannot delete your own account' : 'Delete user'}
                            onClick={() => {
                              setConfirmError(null);
                              setPendingConfirm({ kind: 'delete', user: u });
                            }}
                            className="inline-flex h-8 items-center gap-1 rounded-lg border border-rose-200 bg-white px-2.5 text-xs font-semibold text-rose-600 transition-colors hover:bg-rose-50 disabled:cursor-not-allowed disabled:opacity-45"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                            Delete
                          </button>
                        </div>
                        {u.mustChangePassword && (
                          <div className="mt-1 text-[10px] font-medium text-amber-700">
                            Password reset pending next login
                          </div>
                        )}
                      </td>

                      {/* 4. ACCESS & NOTIFICATIONS */}
                      <td className="px-4 py-4">
                        <div className="flex flex-col items-start gap-2">
                          {canManageAccess && (
                            <button
                              type="button"
                              onClick={() => setAccessUser(u)}
                              className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-blue-200 bg-blue-50 px-3 text-xs font-semibold text-blue-700 transition-colors hover:bg-blue-100"
                            >
                              <Shield className="h-3.5 w-3.5" />
                              Manage Access
                            </button>
                          )}
                          <button
                            type="button"
                            onClick={() => setEmailPrefsUser(u)}
                            className="inline-flex h-8 items-center gap-1.5 rounded-lg border border-purple-200 bg-purple-50 px-3 text-xs font-semibold text-purple-700 transition-colors hover:bg-purple-100"
                          >
                            <Mail className="h-3.5 w-3.5" />
                            Email Preferences
                          </button>
                        </div>
                      </td>

                      {/* 5. MEMBER SINCE / LAST LOGIN */}
                      <td className="px-5 py-4 text-xs">
                        <div className="flex items-center gap-1.5 font-medium text-slate-700">
                          <Calendar className="h-3.5 w-3.5 text-slate-400" />
                          <span>{new Date(u.createdAt).toLocaleDateString()}</span>
                        </div>
                        <div className="mt-1 text-[11px] text-slate-400">
                          {u.lastLoginAt
                            ? `Last login: ${new Date(u.lastLoginAt).toLocaleString()}`
                            : 'Login tracking: Via JWT session'}
                        </div>
                      </td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>

        {/* Pagination footer */}
        <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-200 bg-slate-50/50 px-5 py-3 text-xs text-slate-500">
          <div>
            Showing <span className="font-semibold text-slate-800">{startIdx}</span>–
            <span className="font-semibold text-slate-800">{endIdx}</span> of{' '}
            <span className="font-semibold text-slate-800">{totalElements}</span> users
          </div>
          <div className="flex items-center gap-2">
            <select
              value={size}
              onChange={(e) => {
                setSize(Number(e.target.value));
                setPage(0);
              }}
              aria-label="Rows per page"
              className="h-7 rounded border border-slate-300 bg-white px-2 text-xs text-slate-700"
            >
              <option value={20}>20 / page</option>
              <option value={50}>50 / page</option>
              <option value={100}>100 / page</option>
            </select>
            <button
              type="button"
              disabled={page <= 0}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
              className="h-7 rounded border border-slate-300 bg-white px-2.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-45"
            >
              Previous
            </button>
            <span className="px-1">
              Page {totalPages === 0 ? 0 : page + 1} of {totalPages}
            </span>
            <button
              type="button"
              disabled={page + 1 >= totalPages}
              onClick={() => setPage((p) => p + 1)}
              className="h-7 rounded border border-slate-300 bg-white px-2.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-45"
            >
              Next
            </button>
          </div>
        </div>
      </div>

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
