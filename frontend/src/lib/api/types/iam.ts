import { apiRequest } from '@/lib/api/client';
import type { PageResult } from './common';

export interface LoginRequest {
  login: string;
  password: string;
}

export interface MeDto {
  userId: string;
  login: string;
  name: string;
  roles: string[];
  permissions: string[];
  mustChangePassword?: boolean;
}

export interface UserSummary {
  id: string;
  name: string;
  employeeId: string;
  login: string;
  email: string | null;
  phone: string | null;
  role: string;
  active: boolean;
  lockedUntil: string | null;
  departmentId: string;
}

export interface DepartmentDto {
  id: string;
  code: string;
  name: string;
  active: boolean;
}

export interface SectionDto {
  id: string;
  code: string;
  name: string;
  departmentId: string;
  active: boolean;
}

export const iamApi = {
  me: () => apiRequest<MeDto>('/api/v1/auth/me'),
  listUsers: (page = 0, size = 20, search = '') =>
    apiRequest<PageResult<UserSummary>>(`/api/v1/users?page=${page}&size=${size}&search=${encodeURIComponent(search)}`),
  createUser: (body: Record<string, unknown>) =>
    apiRequest<{ id: string; temporaryPassword: string }>('/api/v1/users', { method: 'POST', body }),
  activateUser: (id: string) => apiRequest<void>(`/api/v1/users/${id}/activate`, { method: 'POST' }),
  deactivateUser: (id: string) => apiRequest<void>(`/api/v1/users/${id}/deactivate`, { method: 'POST' }),
  resetPassword: (id: string) =>
    apiRequest<{ temporaryPassword: string }>(`/api/v1/users/${id}/reset-password`, { method: 'POST' }),
  unlockUser: (id: string) => apiRequest<void>(`/api/v1/users/${id}/unlock`, { method: 'POST' }),
  listDepartments: (page = 0, size = 50) =>
    apiRequest<PageResult<DepartmentDto>>(`/api/v1/departments?page=${page}&size=${size}`),
  listSections: (page = 0, size = 50) =>
    apiRequest<PageResult<SectionDto>>(`/api/v1/sections?page=${page}&size=${size}`),
  roleMatrix: () => apiRequest<unknown>('/api/v1/roles/matrix'),
};
