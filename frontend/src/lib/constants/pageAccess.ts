import type { MeResponse, PageAccessLevel } from '@/features/iam/authTypes';
import { NAV_ITEMS, ROUTE_META } from '@/routes/navigation';

/**
 * Maps canonical sidebar route paths to backend PageAccessCatalog keys.
 */
export const PAGE_KEY_BY_ROUTE: Record<string, string> = {
  // 1. Overview
  '/': 'DASHBOARD',
  '/personal-dashboard': 'PERSONAL_DASHBOARD',
  '/reports': 'REPORTS',
  '/analytics': 'ANALYTICS',

  // 2. Intake & Orders
  '/orders/purchase-orders': 'PURCHASE_ORDERS',
  '/orders/size-cards': 'SIZE_CARDS',
  '/orders/sc-stage': 'SC_STAGE',
  '/orders/traceability': 'PIECE_TRACEABILITY',
  '/orders/rm-intake': 'RM_INTAKE',

  // 3. Engineering & Design
  '/engineering/design-inputs': 'DESIGN_INPUTS',
  '/engineering/templates': 'PROCESS_TEMPLATES',
  '/engineering/operations': 'OPERATIONS',
  '/engineering/checklists': 'CHECKLISTS',
  '/engineering/parameters': 'PARAMETERS',
  '/engineering/operation-families': 'OPERATION_FAMILIES',
  '/engineering/units': 'UNITS',
  '/engineering/machines': 'MACHINES',
  '/engineering/vendors': 'VENDORS',
  '/engineering/sections': 'SECTIONS',

  // 4. Shop Floor & Planning
  '/execution/waiting-queue': 'WAITING_QUEUE',
  '/planning/priorities': 'DAILY_PRIORITIES',
  '/execution/pm-board': 'PM_BOARD',
  '/planning/schedule': 'SCHEDULE_FORECAST',
  '/execution/job-board': 'JOB_BOARD',
  '/execution/my-work': 'MY_WORK',

  // 5. Quality & Vendor
  '/quality/qc-queue': 'QC_QUEUE',
  '/quality/attention': 'ATTENTION',
  '/quality/rm-for-rejection': 'RM_FOR_REJECTION',
  '/vendor/rm-dcs': 'RM_VENDOR_DCS',
  '/vendor/dc-tracking': 'VENDOR_DC_TRACKING',
  '/vendor/returns': 'VENDOR_RETURNS',
  '/quality/exceptions': 'EXCEPTIONS_NCR',
  '/reconciliation': 'RECONCILIATION',

  // 6. System & Admin
  '/admin/archive': 'ARCHIVE_PURGE',
  '/admin/integrations': 'INTEGRATIONS_CLEANUP',
  '/admin/users': 'USERS',
  '/admin/departments': 'DEPARTMENTS',
  '/admin/roles': 'ROLES_MATRIX',
  '/admin/audit-logs': 'AUDIT_LOGS',
  '/admin/notifications': 'NOTIFICATION_POLICY',
  '/profile': 'PROFILE',
};

const ALWAYS_FULL_ACCESS_ROUTES = new Set(['/profile', '/change-password', '/design-system']);

export function resolveCanonicalNavPath(pathname: string): string {
  const navPath = ROUTE_META[pathname]?.navPath;
  if (navPath) {
    return navPath;
  }
  if (pathname.startsWith('/orders/traceability/')) {
    return '/orders/traceability';
  }
  return pathname;
}

export function resolvePageAccess(
  user: MeResponse | null | undefined,
  pathname: string,
): PageAccessLevel {
  if (!user) return 'DENY';
  const navPath = resolveCanonicalNavPath(pathname);

  if (ALWAYS_FULL_ACCESS_ROUTES.has(navPath) || ALWAYS_FULL_ACCESS_ROUTES.has(pathname)) {
    return 'FULL_ACCESS';
  }
  if (user.roles?.includes('ADMIN')) {
    return 'FULL_ACCESS';
  }

  const pageKey = PAGE_KEY_BY_ROUTE[navPath];
  if (pageKey && user.pageAccess && Object.prototype.hasOwnProperty.call(user.pageAccess, pageKey)) {
    return user.pageAccess[pageKey] ?? 'DENY';
  }

  // Fallback to static role list when pageAccess map is unavailable.
  const navItem = NAV_ITEMS.find((item) => item.path === navPath);
  if (!navItem) return 'FULL_ACCESS';
  const roleAllowed = !navItem.roles?.length || navItem.roles.some((r) => user.roles?.includes(r));
  return roleAllowed ? 'FULL_ACCESS' : 'DENY';
}
