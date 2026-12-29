import { apiRequest, type PageResult } from '@/lib/api/client';
import type { PageAccessLevel, SystemRole } from '@/features/iam/authTypes';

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

export interface PermissionAccessItem {
  code: string;
  description: string;
  effective: boolean;
  source: 'ROLE' | 'OVERRIDE_ALLOW' | 'OVERRIDE_DENY' | 'NONE';
  reason: string | null;
  grantedBy: string | null;
  grantedAt: string | null;
}

export interface ModuleAccessItem {
  module: string;
  displayName: string;
  description: string;
  state: 'ROLE_DEFAULT' | 'ALLOW' | 'DENY' | 'MIXED';
  permissions: PermissionAccessItem[];
}

export interface UserAccess {
  userId: string;
  role: string;
  modules: ModuleAccessItem[];
}

export interface UserEffectivePermissions {
  userId: string;
  role: string;
  rolePermissions: string[];
  overrides: {
    permission: string;
    effect: 'ALLOW' | 'DENY';
    reason: string | null;
    grantedBy: string | null;
    grantedAt: string | null;
  }[];
  effectivePermissions: string[];
}

export interface PageAccessItem {
  key: string;
  label: string;
  description: string;
  routePath: string;
  defaultLevel: PageAccessLevel;
  effectiveLevel: PageAccessLevel;
  customized: boolean;
  alwaysFullAccess: boolean;
  reason: string | null;
  updatedBy: string | null;
  updatedAt: string | null;
}

export interface PageAccessGroup {
  group: string;
  pages: PageAccessItem[];
}

export interface UserPageAccess {
  userId: string;
  role: string;
  lockedToFullAccess: boolean;
  groups: PageAccessGroup[];
}

export interface DepartmentItem {
  id: string;
  code: string;
  name: string;
  active: boolean;
}

export interface SectionItem {
  id: string;
  code: string;
  name: string;
  active: boolean;
}

export interface UserSummaryItem {
  id: string;
  name: string;
  employeeId: string;
  login: string;
  email: string | null;
  phone: string | null;
  active: boolean;
  mustChangePassword: boolean;
  failedLoginCount: number;
  lockedUntil: string | null;
  lastLoginAt: string | null;
  departmentId: string;
  departmentCode: string;
  departmentName: string;
  role: SystemRole;
  sectionIds: string[];
  createdAt: string;
  updatedAt: string;
}

export interface UserDetailItem {
  id: string;
  name: string;
  employeeId: string;
  login: string;
  phone: string | null;
  email: string | null;
  active: boolean;
  department: DepartmentItem;
  role: SystemRole;
  sections: SectionItem[];
  mustChangePassword: boolean;
  failedLoginCount: number;
  lockedUntil: string | null;
  lastLoginAt: string | null;
  passwordChangedAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface UserDirectoryStats {
  total: number;
  active: number;
  inactive: number;
  locked: number;
}

export interface ListUsersParams {
  page?: number | undefined;
  size?: number | undefined;
  sort?: string | undefined;
  q?: string | undefined;
  departmentId?: string | undefined;
  sectionId?: string | undefined;
  role?: string | undefined;
  active?: boolean | undefined;
}

export interface CreateUserPayload {
  name: string;
  employeeId: string;
  departmentId: string;
  phone?: string | undefined;
  email?: string | undefined;
  login: string;
  role: SystemRole;
  sectionIds?: string[] | undefined;
}

export interface UpdateUserPayload {
  name: string;
  employeeId: string;
  departmentId: string;
  phone?: string | undefined;
  email?: string | undefined;
}

export interface UserCreatedResponse {
  user: UserDetailItem;
  temporaryPassword: string;
}

export interface PasswordResetResponse {
  userId: string;
  temporaryPassword: string;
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
      body: { granted },
    },
  );
}

export async function listUsers(params: ListUsersParams = {}): Promise<PageResult<UserSummaryItem>> {
  const sp = new URLSearchParams();
  if (params.page !== undefined) sp.set('page', String(params.page));
  if (params.size !== undefined) sp.set('size', String(params.size));
  if (params.sort) sp.set('sort', params.sort);
  if (params.q?.trim()) sp.set('q', params.q.trim());
  if (params.departmentId) sp.set('departmentId', params.departmentId);
  if (params.sectionId) sp.set('sectionId', params.sectionId);
  if (params.role) sp.set('role', params.role);
  if (params.active !== undefined) sp.set('active', String(params.active));
  const qs = sp.toString();
  return apiRequest<PageResult<UserSummaryItem>>(`/api/v1/users${qs ? `?${qs}` : ''}`);
}

export async function getUserStats(): Promise<UserDirectoryStats> {
  return apiRequest<UserDirectoryStats>('/api/v1/users/stats');
}

export async function getUserDetail(userId: string): Promise<UserDetailItem> {
  return apiRequest<UserDetailItem>(`/api/v1/users/${userId}`);
}

export async function createUser(payload: CreateUserPayload): Promise<UserCreatedResponse> {
  return apiRequest<UserCreatedResponse>('/api/v1/users', {
    method: 'POST',
    body: payload,
  });
}

export async function updateUser(userId: string, payload: UpdateUserPayload): Promise<UserDetailItem> {
  return apiRequest<UserDetailItem>(`/api/v1/users/${userId}`, {
    method: 'PUT',
    body: payload,
  });
}

export async function updateUserStatus(
  userId: string,
  active: boolean,
  reason?: string,
): Promise<UserDetailItem> {
  return apiRequest<UserDetailItem>(`/api/v1/users/${userId}/status`, {
    method: 'PATCH',
    body: { active, reason: reason?.trim() || undefined },
  });
}

export async function updateUserRole(
  userId: string,
  role: SystemRole,
  reason?: string,
): Promise<UserDetailItem> {
  return apiRequest<UserDetailItem>(`/api/v1/users/${userId}/role`, {
    method: 'PUT',
    body: { role, reason: reason?.trim() || undefined },
  });
}

export async function updateUserSections(
  userId: string,
  sectionIds: string[],
  reason?: string,
): Promise<UserDetailItem> {
  return apiRequest<UserDetailItem>(`/api/v1/users/${userId}/sections`, {
    method: 'PUT',
    body: { sectionIds, reason: reason?.trim() || undefined },
  });
}

export async function resetUserPassword(
  userId: string,
  reason?: string,
): Promise<PasswordResetResponse> {
  return apiRequest<PasswordResetResponse>(`/api/v1/users/${userId}/reset-password`, {
    method: 'POST',
    body: reason?.trim() ? { reason: reason.trim() } : {},
  });
}

export async function unlockUser(userId: string, reason?: string): Promise<UserDetailItem> {
  return apiRequest<UserDetailItem>(`/api/v1/users/${userId}/unlock`, {
    method: 'POST',
    body: reason?.trim() ? { reason: reason.trim() } : {},
  });
}

export async function deleteUser(userId: string, reason?: string): Promise<void> {
  const qs = reason?.trim() ? `?reason=${encodeURIComponent(reason.trim())}` : '';
  return apiRequest<void>(`/api/v1/users/${userId}${qs}`, {
    method: 'DELETE',
  });
}

export async function listDepartments(active = true): Promise<PageResult<DepartmentItem>> {
  return apiRequest<PageResult<DepartmentItem>>(`/api/v1/departments?size=100&active=${active}`);
}

export async function listSections(active = true): Promise<PageResult<SectionItem>> {
  return apiRequest<PageResult<SectionItem>>(`/api/v1/sections?size=100&active=${active}`);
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
      body: { effect, reason },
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

export async function getUserPageAccess(userId: string): Promise<UserPageAccess> {
  return apiRequest<UserPageAccess>(`/api/v1/users/${userId}/access/pages`);
}

export async function updateUserPageAccess(
  userId: string,
  payload: {
    overrides?: { pageKey: string; level: PageAccessLevel }[] | undefined;
    resetToDefaults?: boolean | undefined;
    reason?: string | undefined;
  },
): Promise<UserPageAccess> {
  return apiRequest<UserPageAccess>(`/api/v1/users/${userId}/access/pages`, {
    method: 'PUT',
    body: payload,
  });
}
