import type { SystemRole } from '@/features/iam/authTypes';

export interface NavItem {
  label: string;
  path: string;
  icon: string;
  group:
    | '1. Overview'
    | '2. Intake & Orders'
    | '3. Engineering & Design'
    | '4. Shop Floor & Planning'
    | '5. Quality & Vendor'
    | '6. System & Admin';
  roles: readonly SystemRole[];
  permission?: string;
}

export const NAV_ITEMS: readonly NavItem[] = [
  // 1. Overview
  {
    label: 'Dashboard',
    path: '/',
    icon: 'dashboard',
    group: '1. Overview',
    roles: ['ADMIN', 'PM', 'DESIGNER', 'MANAGEMENT'],
  },
  {
    label: 'Personal Dashboard',
    path: '/personal-dashboard',
    icon: 'person',
    group: '1. Overview',
    roles: ['ADMIN', 'PM', 'DESIGNER', 'OPERATOR', 'QC', 'MANAGEMENT'],
  },
  {
    label: 'Reports & 9AM Export',
    path: '/reports',
    icon: 'summarize',
    group: '1. Overview',
    roles: ['ADMIN', 'PM', 'MANAGEMENT'],
  },
  {
    label: 'Management Analytics',
    path: '/analytics',
    icon: 'monitoring',
    group: '1. Overview',
    roles: ['ADMIN', 'PM', 'MANAGEMENT'],
  },

  // 2. Intake & Orders
  {
    label: 'Purchase Orders',
    path: '/orders/purchase-orders',
    icon: 'receipt_long',
    group: '2. Intake & Orders',
    roles: ['ADMIN', 'PM', 'DESIGNER'],
  },
  {
    label: 'Size Cards',
    path: '/orders/size-cards',
    icon: 'style',
    group: '2. Intake & Orders',
    roles: ['ADMIN', 'PM', 'DESIGNER', 'MANAGEMENT'],
  },
  {
    label: 'SC Stage',
    path: '/orders/sc-stage',
    icon: 'timeline',
    group: '2. Intake & Orders',
    roles: ['ADMIN', 'PM', 'DESIGNER', 'MANAGEMENT'],
  },
  {
    label: 'Piece Traceability',
    path: '/orders/traceability',
    icon: 'fact_check',
    group: '2. Intake & Orders',
    roles: ['ADMIN', 'PM', 'MANAGEMENT', 'QC', 'DESIGNER'],
  },
  {
    label: 'RM Intake & Attention',
    path: '/orders/rm-intake',
    icon: 'inbox',
    group: '2. Intake & Orders',
    roles: ['ADMIN', 'PM'],
  },

  // 3. Engineering & Design
  {
    label: 'Design Inputs & Tolerance',
    path: '/engineering/design-inputs',
    icon: 'upload_file',
    group: '3. Engineering & Design',
    roles: ['ADMIN', 'DESIGNER', 'PM'],
  },
  {
    label: 'Process Templates',
    path: '/engineering/templates',
    icon: 'account_tree',
    group: '3. Engineering & Design',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Operations',
    path: '/engineering/operations',
    icon: 'precision_manufacturing',
    group: '3. Engineering & Design',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Checklists',
    path: '/engineering/checklists',
    icon: 'checklist',
    group: '3. Engineering & Design',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Parameters',
    path: '/engineering/parameters',
    icon: 'tune',
    group: '3. Engineering & Design',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Operation Families',
    path: '/engineering/operation-families',
    icon: 'category',
    group: '3. Engineering & Design',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Units',
    path: '/engineering/units',
    icon: 'straighten',
    group: '3. Engineering & Design',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Machines',
    path: '/engineering/machines',
    icon: 'conveyor_belt',
    group: '3. Engineering & Design',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Vendors',
    path: '/engineering/vendors',
    icon: 'local_shipping',
    group: '3. Engineering & Design',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Sections',
    path: '/engineering/sections',
    icon: 'workspaces',
    group: '3. Engineering & Design',
    roles: ['ADMIN', 'PM'],
  },

  // 4. Shop Floor & Planning
  {
    label: 'Waiting Queue & Scheduling',
    path: '/execution/waiting-queue',
    icon: 'hourglass_top',
    group: '4. Shop Floor & Planning',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Assign Work',
    path: '/planning/priorities',
    icon: 'low_priority',
    group: '4. Shop Floor & Planning',
    roles: ['ADMIN', 'PM'],
    permission: 'WORK_RELEASE',
  },
  {
    label: 'PM Section Board',
    path: '/execution/pm-board',
    icon: 'view_kanban',
    group: '4. Shop Floor & Planning',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Schedule & Forecast',
    path: '/planning/schedule',
    icon: 'calendar_month',
    group: '4. Shop Floor & Planning',
    roles: ['ADMIN', 'PM', 'MANAGEMENT'],
  },
  {
    label: 'Job Board',
    path: '/execution/job-board',
    icon: 'view_agenda',
    group: '4. Shop Floor & Planning',
    roles: ['ADMIN', 'PM', 'OPERATOR', 'QC'],
  },
  {
    label: 'My Work',
    path: '/execution/my-work',
    icon: 'engineering',
    group: '4. Shop Floor & Planning',
    roles: ['ADMIN', 'PM', 'OPERATOR', 'QC'],
  },

  // 5. Quality & Vendor
  {
    label: 'QC Queue',
    path: '/quality/qc-queue',
    icon: 'verified',
    group: '5. Quality & Vendor',
    roles: ['ADMIN', 'PM', 'QC'],
  },
  {
    label: 'Attention',
    path: '/quality/attention',
    icon: 'report_problem',
    group: '5. Quality & Vendor',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'RM for Rejection',
    path: '/quality/rm-for-rejection',
    icon: 'inventory_2',
    group: '5. Quality & Vendor',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'RM Vendor DCs',
    path: '/vendor/rm-dcs',
    icon: 'local_shipping',
    group: '5. Quality & Vendor',
    roles: ['ADMIN', 'PM', 'QC'],
  },
  {
    label: 'Vendor DCs & Attention',
    path: '/vendor/dc-tracking',
    icon: 'local_shipping',
    group: '5. Quality & Vendor',
    roles: ['ADMIN', 'PM'],
  },
  {
    label: 'Vendor Returns',
    path: '/vendor/returns',
    icon: 'assignment_return',
    group: '5. Quality & Vendor',
    roles: ['ADMIN', 'PM', 'QC'],
  },
  {
    label: 'Exceptions & NCR',
    path: '/quality/exceptions',
    icon: 'warning',
    group: '5. Quality & Vendor',
    roles: ['ADMIN', 'PM', 'QC'],
  },
  {
    label: 'Reconciliation',
    path: '/reconciliation',
    icon: 'sync_alt',
    group: '5. Quality & Vendor',
    roles: ['ADMIN', 'PM', 'MANAGEMENT'],
  },

  // 6. System & Admin
  {
    label: 'Archive & Purge',
    path: '/admin/archive',
    icon: 'archive',
    group: '6. System & Admin',
    roles: ['ADMIN'],
  },
  {
    label: 'Integrations & Cleanup',
    path: '/admin/integrations',
    icon: 'hub',
    group: '6. System & Admin',
    roles: ['ADMIN'],
  },
  {
    label: 'Users',
    path: '/admin/users',
    icon: 'group',
    group: '6. System & Admin',
    roles: ['ADMIN'],
  },
  {
    label: 'Departments',
    path: '/admin/departments',
    icon: 'corporate_fare',
    group: '6. System & Admin',
    roles: ['ADMIN'],
  },
  {
    label: 'Roles & Access Matrix',
    path: '/admin/roles',
    icon: 'admin_panel_settings',
    group: '6. System & Admin',
    roles: ['ADMIN'],
  },
  {
    label: 'Audit Logs',
    path: '/admin/audit-logs',
    icon: 'history',
    group: '6. System & Admin',
    roles: ['ADMIN', 'MANAGEMENT'],
  },
  {
    label: 'Notification Policy',
    path: '/admin/notifications',
    icon: 'notifications_active',
    group: '6. System & Admin',
    roles: ['ADMIN'],
  },
  {
    label: 'Profile & My Alerts',
    path: '/profile',
    icon: 'person',
    group: '6. System & Admin',
    roles: ['ADMIN', 'PM', 'DESIGNER', 'OPERATOR', 'QC', 'MANAGEMENT'],
  },
];

export interface RouteMeta {
  section: string;
  title: string;
  navPath?: string;
}

export const ROUTE_META: Record<string, RouteMeta> = {
  '/': { section: '1. Overview', title: 'Dashboard', navPath: '/' },
  '/personal-dashboard': { section: '1. Overview', title: 'Personal Dashboard', navPath: '/personal-dashboard' },
  '/reports': { section: '1. Overview', title: 'Reports & 9AM Export', navPath: '/reports' },
  '/analytics': { section: '1. Overview', title: 'Management Analytics', navPath: '/analytics' },
  '/orders/purchase-orders': {
    section: '2. Intake & Orders',
    title: 'Purchase Orders',
    navPath: '/orders/purchase-orders',
  },
  '/orders/purchase-orders/edit': {
    section: '2. Intake & Orders',
    title: 'Create / Edit PO & Size Card',
    navPath: '/orders/purchase-orders',
  },
  '/orders/size-cards': {
    section: '2. Intake & Orders',
    title: 'Size Cards',
    navPath: '/orders/size-cards',
  },
  '/orders/size-cards/details': {
    section: '2. Intake & Orders',
    title: 'SC 002 Product Lines & Material Gate',
    navPath: '/orders/size-cards',
  },
  '/orders/size-cards/timeline': {
    section: '2. Intake & Orders',
    title: 'Component Timeline & Tracking',
    navPath: '/orders/size-cards',
  },
  '/orders/sc-stage': {
    section: '2. Intake & Orders',
    title: 'SC Stage',
    navPath: '/orders/sc-stage',
  },
  '/orders/traceability': {
    section: '2. Intake & Orders',
    title: 'Piece Traceability',
    navPath: '/orders/traceability',
  },
  '/orders/traceability/:scId': {
    section: '2. Intake & Orders',
    title: 'SC Products Traceability',
    navPath: '/orders/traceability',
  },
  '/orders/traceability/:scId/products/:scProductId': {
    section: '2. Intake & Orders',
    title: 'Product Pieces Traceability',
    navPath: '/orders/traceability',
  },
  '/orders/traceability/pieces/:pieceId': {
    section: '2. Intake & Orders',
    title: 'Piece Full Trace',
    navPath: '/orders/traceability',
  },
  '/orders/rm-intake': {
    section: '2. Intake & Orders',
    title: 'RM Intake & Attention',
    navPath: '/orders/rm-intake',
  },
  '/engineering/design-inputs': {
    section: '3. Engineering & Design',
    title: 'Design Inputs & Tolerance Import',
    navPath: '/engineering/design-inputs',
  },
  '/engineering/templates': {
    section: '3. Engineering & Design',
    title: 'Process Templates',
    navPath: '/engineering/templates',
  },
  '/engineering/templates/builder': {
    section: '3. Engineering & Design',
    title: '5-Step Process Flow Builder',
    navPath: '/engineering/templates',
  },
  '/engineering/operations': {
    section: '3. Engineering & Design',
    title: 'Operations',
    navPath: '/engineering/operations',
  },
  '/engineering/operations/edit': {
    section: '3. Engineering & Design',
    title: 'Create / Edit Operation',
    navPath: '/engineering/operations',
  },
  '/engineering/checklists': {
    section: '3. Engineering & Design',
    title: 'Checklists',
    navPath: '/engineering/checklists',
  },
  '/engineering/checklists/edit': {
    section: '3. Engineering & Design',
    title: 'Create / Edit Static Checklist',
    navPath: '/engineering/checklists',
  },
  '/engineering/parameters': {
    section: '3. Engineering & Design',
    title: 'Parameters',
    navPath: '/engineering/parameters',
  },
  '/engineering/parameters/edit': {
    section: '3. Engineering & Design',
    title: 'Create / Edit Parameter',
    navPath: '/engineering/parameters',
  },
  '/engineering/operation-families': {
    section: '3. Engineering & Design',
    title: 'Operation Families',
    navPath: '/engineering/operation-families',
  },
  '/engineering/units': {
    section: '3. Engineering & Design',
    title: 'Units',
    navPath: '/engineering/units',
  },
  '/engineering/machines': {
    section: '3. Engineering & Design',
    title: 'Machines',
    navPath: '/engineering/machines',
  },
  '/execution/machines': {
    section: '3. Engineering & Design',
    title: 'Machines',
    navPath: '/engineering/machines',
  },
  '/engineering/vendors': {
    section: '3. Engineering & Design',
    title: 'Vendors',
    navPath: '/engineering/vendors',
  },
  '/engineering/sections': {
    section: '3. Engineering & Design',
    title: 'Sections',
    navPath: '/engineering/sections',
  },
  '/execution/waiting-queue': {
    section: '4. Shop Floor & Planning',
    title: 'Waiting Queue & Scheduling',
    navPath: '/execution/waiting-queue',
  },
  '/execution/route-decision': {
    section: '4. Shop Floor & Planning',
    title: 'Piece Operation Route & Turn Decision',
    navPath: '/execution/waiting-queue',
  },
  '/execution/operator-checksheet': {
    section: '4. Shop Floor & Planning',
    title: 'Operator Scheduled-Only Checksheet',
    navPath: '/execution/my-work',
  },
  '/planning/priorities': {
    section: '4. Shop Floor & Planning',
    title: 'Assign Work',
    navPath: '/planning/priorities',
  },
  '/execution/pm-board': {
    section: '4. Shop Floor & Planning',
    title: 'PM Section Board',
    navPath: '/execution/pm-board',
  },
  '/execution/pm-board/controls': {
    section: '4. Shop Floor & Planning',
    title: 'PM Operation Controls & Ad-Hoc Insert',
    navPath: '/execution/pm-board',
  },
  '/planning/schedule': {
    section: '4. Shop Floor & Planning',
    title: 'Schedule & Forecast',
    navPath: '/planning/schedule',
  },
  '/execution/job-board': {
    section: '4. Shop Floor & Planning',
    title: 'Job Board',
    navPath: '/execution/job-board',
  },
  '/execution/my-work': {
    section: '4. Shop Floor & Planning',
    title: 'My Work',
    navPath: '/execution/my-work',
  },
  '/execution/my-work/operation': {
    section: '4. Shop Floor & Planning',
    title: 'Operator Bulk Entry Grid',
    navPath: '/execution/my-work',
  },
  '/quality/qc-queue': {
    section: '5. Quality & Vendor',
    title: 'QC Queue',
    navPath: '/quality/qc-queue',
  },
  '/quality/qc-queue/operation': {
    section: '5. Quality & Vendor',
    title: 'Bulk QC Grid',
    navPath: '/quality/qc-queue',
  },
  '/quality/attention': {
    section: '5. Quality & Vendor',
    title: 'Attention',
    navPath: '/quality/attention',
  },
  '/quality/rm-for-rejection': {
    section: '5. Quality & Vendor',
    title: 'RM for Rejection',
    navPath: '/quality/rm-for-rejection',
  },
  '/vendor/rm-dcs': {
    section: '5. Quality & Vendor',
    title: 'RM Vendor DCs',
    navPath: '/vendor/rm-dcs',
  },
  '/vendor/dc-tracking': {
    section: '5. Quality & Vendor',
    title: 'Vendor DCs & Attention',
    navPath: '/vendor/dc-tracking',
  },
  '/vendor/returns': {
    section: '5. Quality & Vendor',
    title: 'Vendor Returns',
    navPath: '/vendor/returns',
  },
  '/quality/exceptions': {
    section: '5. Quality & Vendor',
    title: 'Exceptions & NCR',
    navPath: '/quality/exceptions',
  },
  '/reconciliation': {
    section: '5. Quality & Vendor',
    title: 'Reconciliation',
    navPath: '/reconciliation',
  },
  '/admin/archive': {
    section: '6. System & Admin',
    title: 'Archive & Purge',
    navPath: '/admin/archive',
  },
  '/admin/integrations': {
    section: '6. System & Admin',
    title: 'Integrations & Cleanup',
    navPath: '/admin/integrations',
  },
  '/admin/users': {
    section: '6. System & Admin',
    title: 'Users',
    navPath: '/admin/users',
  },
  '/admin/departments': {
    section: '6. System & Admin',
    title: 'Departments',
    navPath: '/admin/departments',
  },
  '/admin/roles': {
    section: '6. System & Admin',
    title: 'Roles & Access Matrix',
    navPath: '/admin/roles',
  },
  '/admin/audit-logs': {
    section: '6. System & Admin',
    title: 'Audit Logs',
    navPath: '/admin/audit-logs',
  },
  '/admin/notifications': {
    section: '6. System & Admin',
    title: 'Notification Policy',
    navPath: '/admin/notifications',
  },
  '/profile': {
    section: '6. System & Admin',
    title: 'Profile & My Alerts',
    navPath: '/profile',
  },
  '/design-system': {
    section: 'Velan Production',
    title: 'AppShell & Design System',
    navPath: '/design-system',
  },
};
