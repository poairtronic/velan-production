import React, { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  getPermissionCatalog,
  getRoleDetail,
  getRoles,
  updateRolePermission,
} from '@/lib/api/iam';
import { useAuth } from '@/features/iam/AuthContext';
import { PERMISSIONS } from '@/lib/constants/permissions';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';

export function RolesMatrixPage(): React.JSX.Element {
  const { user } = useAuth();
  const canManage = Boolean(
    user?.roles?.includes('ADMIN') || user?.permissions?.includes(PERMISSIONS.ROLE_PERMISSION_MANAGE),
  );
  const queryClient = useQueryClient();
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [savingCell, setSavingCell] = useState<string | null>(null);

  const rolesQuery = useQuery({
    queryKey: ['iam', 'roles'],
    queryFn: async () => {
      const summaries = await getRoles();
      const details = await Promise.all(summaries.map((r) => getRoleDetail(r.name)));
      return details;
    },
    enabled: canManage,
  });

  const catalogQuery = useQuery({
    queryKey: ['iam', 'permission-catalog'],
    queryFn: getPermissionCatalog,
    enabled: canManage,
  });

  if (!canManage) {
    return (
      <div className="p-6">
        <Card>
          <CardHeader>
            <CardTitle>403 — Access Denied</CardTitle>
            <CardDescription>You need ROLE_PERMISSION_MANAGE to view Roles &amp; Access Matrix.</CardDescription>
          </CardHeader>
        </Card>
      </div>
    );
  }

  const roles = rolesQuery.data ?? [];
  const catalog = catalogQuery.data ?? [];

  const handleToggle = async (roleName: string, permCode: string, nextGranted: boolean) => {
    const key = `${roleName}:${permCode}`;
    setSavingCell(key);
    setErrorMsg(null);
    try {
      await updateRolePermission(roleName, permCode, nextGranted);
      await queryClient.invalidateQueries({ queryKey: ['iam', 'roles'] });
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : 'Failed to update role permission');
    } finally {
      setSavingCell(null);
    }
  };

  return (
    <div className="space-y-6 p-6">
      <div>
        <h1 className="text-2xl font-semibold">Roles &amp; Access Matrix</h1>
        <p className="text-sm text-text-secondary">
          Changes reach an affected user at their next login or page refresh (`/api/v1/auth/me`).
        </p>
      </div>

      {errorMsg && (
        <div className="rounded border border-error/30 bg-error/10 p-3 text-xs text-error">
          {errorMsg}
        </div>
      )}

      {(rolesQuery.isError || catalogQuery.isError) && (
        <div className="rounded border border-error/30 bg-error/10 p-3 text-xs text-error">
          {(rolesQuery.error as Error)?.message || (catalogQuery.error as Error)?.message || 'Failed to load matrix'}
        </div>
      )}

      <Card>
        <CardHeader>
          <CardTitle>Permission Matrix</CardTitle>
          <CardDescription>
            {rolesQuery.isLoading || catalogQuery.isLoading
              ? 'Loading roles and permissions...'
              : `${roles.length} roles, ${catalog.length} modules`}
          </CardDescription>
        </CardHeader>
        <CardContent className="overflow-x-auto">
          <table className="w-full text-xs">
            <thead>
              <tr className="border-b border-border bg-surface-dim text-left">
                <th className="px-3 py-2">Module / Permission</th>
                {roles.map((r) => (
                  <th key={r.name} className="px-3 py-2 text-center">
                    {r.name}
                    {r.name === 'ADMIN' && (
                      <Badge variant="outline" className="ml-1 text-[10px]">
                        Locked
                      </Badge>
                    )}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {catalog.map((mod) => (
                <React.Fragment key={mod.module}>
                  <tr className="bg-surface-dim/60 font-semibold">
                    <td colSpan={roles.length + 1} className="px-3 py-2">
                      {mod.displayName}
                    </td>
                  </tr>
                  {mod.permissions.map((perm) => {
                    const isAppDash = perm.code === PERMISSIONS.DASHBOARD_APP_VIEW;
                    const label = isAppDash ? 'Application dashboard' : perm.code;
                    const desc = isAppDash
                      ? 'Can open the whole-application dashboard'
                      : perm.description;
                    return (
                      <tr key={perm.code} className="border-b border-border-subtle">
                        <td className="px-3 py-2">
                          <div className="font-medium">{label}</div>
                          <div className="text-[11px] text-text-secondary">{desc}</div>
                        </td>
                        {roles.map((r) => {
                          const isAdmin = r.name === 'ADMIN';
                          const checked = isAdmin || r.permissions.includes(perm.code);
                          const cellKey = `${r.name}:${perm.code}`;
                          return (
                            <td key={cellKey} className="px-3 py-2 text-center">
                              <input
                                type="checkbox"
                                checked={checked}
                                disabled={isAdmin || savingCell === cellKey}
                                onChange={(e) => void handleToggle(r.name, perm.code, e.target.checked)}
                              />
                            </td>
                          );
                        })}
                      </tr>
                    );
                  })}
                </React.Fragment>
              ))}
            </tbody>
          </table>
        </CardContent>
      </Card>
    </div>
  );
}
