import { apiRequest } from '@/lib/api/client';

export interface RoleSummary {
  id: string;
  name: string;
  description: string;
  permissionCount: number;
}

export interface RoleDetail {
  id: string;
  name: string;
  description: string;
  permissions: string[];
}

export interface ModuleCatalog {
  module: string;
  displayName: string;
  description: string;
  permissions: { code: string; description: string }[];
}

export interface UserAccess {
  userId: string;
  username: string;
  roles: string[];
  permissionOverrides: Record<string, 'ALLOW' | 'DENY'>;
}

export interface UserEffectivePermissions {
  userId: string;
  effectivePermissions: string[];
}

export async function getRoles(): Promise<RoleSummary[]> {
  return apiRequest<RoleSummary[]>('/api/v1/roles');
}

export async function getRoleDetail(roleName: string): Promise<RoleDetail> {
  return apiRequest<RoleDetail>(`/api/v1/roles/${encodeURIComponent(roleName)}`);
}

export async function getPermissionCatalog(): Promise<ModuleCatalog[]> {
  return apiRequest<ModuleCatalog[]>('/api/v1/permissions/catalog');
}

export async function updateRolePermission(
  roleName: string,
  permission: string,
  granted: boolean,
): Promise<RoleDetail> {
  return apiRequest<RoleDetail>(
    `/api/v1/roles/${encodeURIComponent(roleName)}/permissions/${encodeURIComponent(permission)}`,
    {
      method: 'PUT',
      body: JSON.stringify({ granted }),
    },
  );
}

export async function getUserAccess(userId: string): Promise<UserAccess> {
  return apiRequest<UserAccess>(`/api/v1/users/${userId}/access`);
}

export async function getUserEffectivePermissions(userId: string): Promise<UserEffectivePermissions> {
  return apiRequest<UserEffectivePermissions>(`/api/v1/users/${userId}/permissions`);
}

export async function upsertUserPermissionOverride(
  userId: string,
  permission: string,
  effect: 'ALLOW' | 'DENY',
  reason: string,
): Promise<UserAccess> {
  return apiRequest<UserAccess>(
    `/api/v1/users/${userId}/access/permissions/${encodeURIComponent(permission)}`,
    {
      method: 'PUT',
      body: JSON.stringify({ effect, reason }),
    },
  );
}

export async function deleteUserPermissionOverride(
  userId: string,
  permission: string,
  reason: string,
): Promise<UserAccess> {
  return apiRequest<UserAccess>(
    `/api/v1/users/${userId}/access/permissions/${encodeURIComponent(permission)}?reason=${encodeURIComponent(reason)}`,
    { method: 'DELETE' },
  );
}
