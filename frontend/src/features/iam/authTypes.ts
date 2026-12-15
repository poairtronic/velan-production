export type SystemRole = 'ADMIN' | 'PM' | 'DESIGNER' | 'OPERATOR' | 'QC' | 'MANAGEMENT';

export const ALL_ROLES: readonly SystemRole[] = [
  'ADMIN',
  'PM',
  'DESIGNER',
  'OPERATOR',
  'QC',
  'MANAGEMENT',
] as const;

export const ROLE_LABELS: Record<SystemRole, string> = {
  ADMIN: 'Admin',
  PM: 'Project Manager',
  DESIGNER: 'Designer',
  OPERATOR: 'Operator',
  QC: 'Quality Control',
  MANAGEMENT: 'Management',
};

export interface LoginRequest {
  login: string;
  password: string;
}

export interface RefreshRequest {
  refreshToken: string;
}

export interface LogoutRequest {
  refreshToken: string;
  allSessions?: boolean;
}

export interface ChangePasswordRequest {
  currentPassword: string;
  newPassword: string;
}

export interface AuthTokenResponse {
  accessToken: string;
  refreshToken: string;
  expiresInSeconds: number;
}

export interface MeResponse {
  userId: string;
  username: string;
  fullName: string;
  email: string;
  role: SystemRole;
  departmentName?: string;
  sectionName?: string;
  mustChangePassword?: boolean;
}
