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

export interface BackendUserSummary {
  id: string;
  employeeCode: string;
  name: string;
  roles: string[];
  mustChangePassword: boolean;
}

export interface SectionScope {
  allSections: boolean;
  sectionIds: string[];
}

export interface AuthTokenResponse {
  accessToken: string;
  refreshToken: string;
  tokenType: string;
  expiresInSeconds: number;
  accessTokenExpiresAt: string;
  user: BackendUserSummary;
}

export type PageAccessLevel = 'FULL_ACCESS' | 'VIEW' | 'DENY';

export interface BackendMeResponse {
  user: BackendUserSummary;
  permissions: string[];
  sectionScope: SectionScope;
  pageAccess?: Record<string, PageAccessLevel>;
}

export interface MeResponse {
  userId: string;
  employeeCode: string;
  username: string;
  fullName: string;
  email?: string;
  role: SystemRole;
  roles: SystemRole[];
  permissions: string[];
  pageAccess?: Record<string, PageAccessLevel>;
  sectionScope?: SectionScope;
  departmentName?: string;
  sectionName?: string;
  mustChangePassword: boolean;
}

function isSystemRole(value: string): value is SystemRole {
  return (ALL_ROLES as readonly string[]).includes(value);
}

export function normalizeMeResponse(raw: BackendMeResponse): MeResponse {
  const validRoles = (raw.user.roles ?? []).filter(isSystemRole);
  const primaryRole: SystemRole = validRoles[0] ?? 'OPERATOR';
  return {
    userId: raw.user.id,
    employeeCode: raw.user.employeeCode,
    username: raw.user.employeeCode,
    fullName: raw.user.name,
    role: primaryRole,
    roles: validRoles,
    permissions: raw.permissions ?? [],
    pageAccess: raw.pageAccess ?? {},
    sectionScope: raw.sectionScope,
    mustChangePassword: Boolean(raw.user.mustChangePassword),
  };
}
