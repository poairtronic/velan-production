import React, { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { apiRequest, unwrapList, type PageResult } from '@/lib/api/client';
import {
  deleteUserPermissionOverride,
  getPermissionCatalog,
  getUserAccess,
  getUserEffectivePermissions,
  upsertUserPermissionOverride,
} from '@/lib/api/iam';
import { useAuth } from '@/features/iam/AuthContext';
import { PERMISSIONS } from '@/lib/constants/permissions';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { ROLE_LABELS, type SystemRole } from './authTypes';

interface UserRow {
  id: string;
  login?: string;
  username?: string;
  name?: string;
  fullName?: string;
  email?: string;
  role: SystemRole;
  departmentName?: string;
  active: boolean;
}

export function UsersAdminPage(): React.JSX.Element {
  const { user: currentUser } = useAuth();
  const canManage = Boolean(
    currentUser?.roles?.includes('ADMIN') ||
      currentUser?.permissions?.includes(PERMISSIONS.ROLE_PERMISSION_MANAGE),
  );
  const queryClient = useQueryClient();
  const [search, setSearch] = useState('');
  const [selectedUser, setSelectedUser] = useState<UserRow | null>(null);
  const [accessError, setAccessError] = useState<string | null>(null);
  const [savingPerm, setSavingPerm] = useState<string | null>(null);

  const { data, isLoading, isError, error } = useQuery({
    queryKey: ['iam', 'users'],
    queryFn: () => apiRequest<UserRow[] | PageResult<UserRow>>('/api/v1/users'),
    enabled: canManage,
  });

  const accessQuery = useQuery({
    queryKey: ['iam', 'user-access', selectedUser?.id],
    queryFn: () => getUserAccess(selectedUser!.id),
    enabled: Boolean(selectedUser && canManage),
  });

  const effectiveQuery = useQuery({
    queryKey: ['iam', 'user-effective', selectedUser?.id],
    queryFn: () => getUserEffectivePermissions(selectedUser!.id),
    enabled: Boolean(selectedUser && canManage),
  });

  const catalogQuery = useQuery({
    queryKey: ['iam', 'permission-catalog'],
    queryFn: getPermissionCatalog,
    enabled: Boolean(selectedUser && canManage),
  });

  if (!canManage) {
    return (
      <div className="p-6">
        <Card>
          <CardHeader>
            <CardTitle>403 — Access Denied</CardTitle>
            <CardDescription>You need ROLE_PERMISSION_MANAGE to view Users &amp; Access.</CardDescription>
          </CardHeader>
        </Card>
      </div>
    );
  }

  const handleOverride = async (permCode: string, action: 'ALLOW' | 'DENY' | 'CLEAR') => {
    if (!selectedUser) return;
    setSavingPerm(permCode);
    setAccessError(null);
    try {
      if (action === 'CLEAR') {
        await deleteUserPermissionOverride(selectedUser.id, permCode, 'Cleared via Users & Access panel');
      } else {
        await upsertUserPermissionOverride(
          selectedUser.id,
          permCode,
          action,
          `Set ${action} via Users & Access panel`,
        );
      }
      await queryClient.invalidateQueries({ queryKey: ['iam', 'user-access', selectedUser.id] });
      await queryClient.invalidateQueries({ queryKey: ['iam', 'user-effective', selectedUser.id] });
    } catch (err) {
      setAccessError(err instanceof Error ? err.message : 'Failed to update override');
    } finally {
      setSavingPerm(null);
    }
  };

  const users = unwrapList(data);

  const filtered = users.filter((u) => {
    const displayName = (u.name ?? u.fullName ?? '').toLowerCase();
    const displayLogin = (u.login ?? u.username ?? '').toLowerCase();
    const roleText = (u.role ?? '').toLowerCase();
    const q = search.toLowerCase();
    return displayName.includes(q) || displayLogin.includes(q) || roleText.includes(q);
  });

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Users &amp; Access</h1>
          <p className="text-sm text-text-secondary">Manage shop-floor user accounts (`UserController`).</p>
        </div>
        <div className="flex items-center gap-2">
          <Input
            placeholder="Search users..."
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            className="w-60"
          />
          <Button>Add User</Button>
        </div>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>User Directory</CardTitle>
          <CardDescription>{isLoading ? 'Loading users...' : `${filtered.length} users`}</CardDescription>
        </CardHeader>
        <CardContent>
          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                  <th className="px-3 py-2.5">Name</th>
                  <th className="px-3 py-2.5">Username</th>
                  <th className="px-3 py-2.5">Role</th>
                  <th className="px-3 py-2.5">Department</th>
                  <th className="px-3 py-2.5">Status</th>
                  <th className="px-3 py-2.5 text-right">Access</th>
                </tr>
              </thead>
              <tbody>
                {isError ? (
                  <tr>
                    <td colSpan={6} className="px-3 py-4 text-xs text-error">
                      {error instanceof Error ? error.message : 'Failed to load users'}
                    </td>
                  </tr>
                ) : filtered.length === 0 && !isLoading ? (
                  <tr>
                    <td colSpan={6} className="px-3 py-4 text-xs text-text-secondary">
                      No users found.
                    </td>
                  </tr>
                ) : (
                  filtered.map((u) => (
                    <tr key={u.id} className="border-b border-border-subtle">
                      <td className="px-3 py-2.5 font-medium">{u.name ?? u.fullName ?? '—'}</td>
                      <td className="px-3 py-2.5 text-text-secondary">{u.login ?? u.username ?? '—'}</td>
                      <td className="px-3 py-2.5">
                        <Badge variant="secondary">{ROLE_LABELS[u.role] ?? u.role}</Badge>
                      </td>
                      <td className="px-3 py-2.5 text-text-secondary">{u.departmentName ?? '—'}</td>
                      <td className="px-3 py-2.5">
                        <Badge variant={u.active ? 'success' : 'destructive'}>
                          {u.active ? 'Active' : 'Disabled'}
                        </Badge>
                      </td>
                      <td className="px-3 py-2.5 text-right">
                        <Button size="sm" variant="outline" onClick={() => setSelectedUser(u)}>
                          Access
                        </Button>
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </CardContent>
      </Card>

      {selectedUser && (
        <Card>
          <CardHeader className="flex flex-row items-center justify-between">
            <div>
              <CardTitle>
                Per-User Access: {selectedUser.name ?? selectedUser.fullName ?? selectedUser.username}
              </CardTitle>
              <CardDescription>
                Precedence: DENY override &gt; ALLOW override &gt; Role.
              </CardDescription>
            </div>
            <Button size="sm" variant="outline" onClick={() => setSelectedUser(null)}>
              Close
            </Button>
          </CardHeader>
          <CardContent className="space-y-4">
            {selectedUser.role === 'ADMIN' ? (
              <div className="rounded border border-border bg-surface-dim p-3 text-xs font-medium">
                Admin always has full access
              </div>
            ) : (
              <>
                {accessError && (
                  <div className="rounded border border-error/30 bg-error/10 p-3 text-xs text-error">
                    {accessError}
                  </div>
                )}
                {(accessQuery.isLoading || effectiveQuery.isLoading || catalogQuery.isLoading) && (
                  <div className="text-xs text-text-secondary">Loading user permissions...</div>
                )}
                {accessQuery.data && effectiveQuery.data && catalogQuery.data && (
                  <div className="overflow-x-auto">
                    <table className="w-full text-xs">
                      <thead>
                        <tr className="border-b border-border bg-surface-dim text-left">
                          <th className="px-3 py-2">Permission</th>
                          <th className="px-3 py-2">Override</th>
                          <th className="px-3 py-2">Effective</th>
                          <th className="px-3 py-2 text-right">Actions</th>
                        </tr>
                      </thead>
                      <tbody>
                        {catalogQuery.data
                          .flatMap((m) => m.permissions)
                          .sort((a, b) =>
                            a.code === PERMISSIONS.DASHBOARD_APP_VIEW
                              ? -1
                              : b.code === PERMISSIONS.DASHBOARD_APP_VIEW
                                ? 1
                                : a.code.localeCompare(b.code),
                          )
                          .map((perm) => {
                            const override = accessQuery.data.permissionOverrides?.[perm.code] ?? null;
                            const effective = effectiveQuery.data.effectivePermissions.includes(perm.code);
                            const isAppDash = perm.code === PERMISSIONS.DASHBOARD_APP_VIEW;
                            return (
                              <tr key={perm.code} className="border-b border-border-subtle">
                                <td className="px-3 py-2">
                                  <div className="font-medium">
                                    {isAppDash ? 'Application dashboard' : perm.code}
                                  </div>
                                  <div className="text-[11px] text-text-secondary">{perm.description}</div>
                                </td>
                                <td className="px-3 py-2 font-mono">{override ?? '—'}</td>
                                <td className="px-3 py-2">
                                  <Badge variant={effective ? 'success' : 'secondary'}>
                                    {effective ? 'ON' : 'OFF'}
                                  </Badge>
                                </td>
                                <td className="px-3 py-2 text-right space-x-1">
                                  <Button
                                    size="sm"
                                    variant={override === 'ALLOW' ? 'default' : 'outline'}
                                    disabled={savingPerm === perm.code}
                                    onClick={() => void handleOverride(perm.code, 'ALLOW')}
                                  >
                                    ALLOW
                                  </Button>
                                  <Button
                                    size="sm"
                                    variant={override === 'DENY' ? 'destructive' : 'outline'}
                                    disabled={savingPerm === perm.code}
                                    onClick={() => void handleOverride(perm.code, 'DENY')}
                                  >
                                    DENY
                                  </Button>
                                  {override && (
                                    <Button
                                      size="sm"
                                      variant="outline"
                                      disabled={savingPerm === perm.code}
                                      onClick={() => void handleOverride(perm.code, 'CLEAR')}
                                    >
                                      Clear
                                    </Button>
                                  )}
                                </td>
                              </tr>
                            );
                          })}
                      </tbody>
                    </table>
                  </div>
                )}
              </>
            )}
          </CardContent>
        </Card>
      )}
    </div>
  );
}
