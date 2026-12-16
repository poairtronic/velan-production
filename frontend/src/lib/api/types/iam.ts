import { apiRequest } from '@/lib/api/client';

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

export const iamApi = {
  me: () => apiRequest<MeDto>('/api/v1/auth/me'),
};
