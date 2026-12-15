import type { SystemRole } from '@/features/iam/authTypes';

export interface NavItem {
  label: string;
  path: string;
  group: 'Overview' | 'Planning & Orders' | 'Engineering' | 'Shop Floor' | 'Quality & Vendor' | 'Admin';
  roles: readonly SystemRole[];
}

export const NAV_ITEMS: readonly NavItem[] = [
  {
    label: 'Dashboard',
    path: '/',
    group: 'Overview',
    roles: ['ADMIN', 'PM', 'DESIGNER', 'OPERATOR', 'QC', 'MANAGEMENT'],
  },
  {
    label: 'Reports (9 AM)',
    path: '/reports',
    group: 'Overview',
    roles: ['ADMIN', 'PM', 'MANAGEMENT'],
  },
  {
    label: 'Purchase Orders',
    path: '/orders/purchase-orders',
    group: 'Planning & Orders',
    roles: ['ADMIN', 'PM', 'DESIGNER'],
  },
  {
    label: 'Size Cards',
    path: '/orders/size-cards',
    group: 'Planning & Orders',
    roles: ['ADMIN', 'PM', 'DESIGNER'],
  },
  {
    label: 'RM Intake & Attention',
    path: '/orders/rm-intake',
    group: 'Planning & Orders',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Daily Priorities',
    path: '/planning/priorities',
    group: 'Planning & Orders',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Schedule & Forecast',
    path: '/planning/schedule',
    group: 'Planning & Orders',
    roles: ['ADMIN', 'PM', 'MANAGEMENT'],
  },
  {
    label: 'Process Templates',
    path: '/engineering/templates',
    group: 'Engineering',
    roles: ['ADMIN', 'PM', 'DESIGNER'],
  },
  {
    label: 'Operations & Parameters',
    path: '/engineering/operations',
    group: 'Engineering',
    roles: ['ADMIN', 'DESIGNER'],
  },
  {
    label: 'Checklists & Units',
    path: '/engineering/checklists',
    group: 'Engineering',
    roles: ['ADMIN', 'DESIGNER'],
  },
  {
    label: 'My Work (Operator)',
    path: '/execution/my-work',
    group: 'Shop Floor',
    roles: ['ADMIN', 'PM', 'OPERATOR'],
  },
  {
    label: 'Waiting Queue & Routing',
    path: '/execution/waiting-queue',
    group: 'Shop Floor',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'PM Section Board',
    path: '/execution/pm-board',
    group: 'Shop Floor',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Machines',
    path: '/execution/machines',
    group: 'Shop Floor',
    roles: ['ADMIN', 'PM', 'MANAGEMENT'],
  },
  {
    label: 'Completion Lifecycle',
    path: '/completion',
    group: 'Shop Floor',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'QC Queue',
    path: '/quality/qc-queue',
    group: 'Quality & Vendor',
    roles: ['ADMIN', 'PM', 'QC'],
  },
  {
    label: 'NCR & Exceptions',
    path: '/quality/exceptions',
    group: 'Quality & Vendor',
    roles: ['ADMIN', 'PM', 'QC'],
  },
  {
    label: 'Vendors & DC Tracking',
    path: '/vendor/dc-tracking',
    group: 'Quality & Vendor',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Reconciliation',
    path: '/reconciliation',
    group: 'Admin',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Integrations (RM / ECR)',
    path: '/admin/integrations',
    group: 'Admin',
    roles: ['ADMIN'],
  },
  {
    label: 'Users & Roles',
    path: '/admin/users',
    group: 'Admin',
    roles: ['ADMIN'],
  },
  {
    label: 'Notification Policy',
    path: '/admin/notifications',
    group: 'Admin',
    roles: ['ADMIN'],
  },
];
