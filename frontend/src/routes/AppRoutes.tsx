import React from 'react';
import { Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { AppShell } from '@/components/layout/AppShell';
import { useAuth } from '@/features/iam/AuthContext';
import { RequirePermission } from '@/features/iam/PermissionGuards';
import type { SystemRole } from '@/features/iam/authTypes';
import { LoginPage } from '@/features/iam/LoginPage';
import { ChangePasswordPage } from '@/features/iam/ChangePasswordPage';
import { ProfilePage } from '@/features/iam/ProfilePage';
import { UnifiedPoScCreatePage } from '@/features/orders/UnifiedPoScCreatePage';
import { SizeCardsListPage } from '@/features/orders/SizeCardsListPage';
import { PurchaseOrdersListPage } from '@/features/orders/PurchaseOrdersListPage';
import { SizeCardDetailPage } from '@/features/orders/SizeCardDetailPage';
import { ScStagePage } from '@/features/orders/ScStagePage';
import { PieceTraceScListPage } from '@/features/traceability/PieceTraceScListPage';
import { PieceTraceProductListPage } from '@/features/traceability/PieceTraceProductListPage';
import { PieceTracePieceListPage } from '@/features/traceability/PieceTracePieceListPage';
import { PieceTraceDetailPage } from '@/features/traceability/PieceTraceDetailPage';
import { RmIntakeAttentionPage } from '@/features/orders/RmIntakeAttentionPage';
import { WaitingQueuePage } from '@/features/execution/WaitingQueuePage';
import { RouteDecisionPage } from '@/features/execution/RouteDecisionPage';
import { DailyPrioritiesPage } from '@/features/execution/DailyPrioritiesPage';
import { PmSectionBoardPage } from '@/features/execution/PmSectionBoardPage';
import { PmOpControlsPage } from '@/features/execution/PmOpControlsPage';
import { VendorDcTrackingPage } from '@/features/vendor/VendorDcTrackingPage';
import { RmVendorDcsPage } from '@/features/vendor/RmVendorDcsPage';
import { VendorReturnsPage } from '@/features/vendor/VendorReturnsPage';
import { MyWorkPage } from '@/features/execution/MyWorkPage';
import { MyWorkOperationPage } from '@/features/execution/MyWorkOperationPage';
import { JobBoardPage } from '@/features/execution/JobBoardPage';
import { OperatorChecksheetPage } from '@/features/execution/OperatorChecksheetPage';
import { QcQueuePage } from '@/features/quality/QcQueuePage';
import { QcOperationPage } from '@/features/quality/QcOperationPage';
import { AttentionPage } from '@/features/quality/AttentionPage';
import { RmForRejectionPage } from '@/features/quality/RmForRejectionPage';
import { ExceptionsNcrPage } from '@/features/qcexception/ExceptionsNcrPage';
import { SizeCardTimelinePage } from '@/features/completion/SizeCardTimelinePage';
import { ManagementAnalyticsPage } from '@/features/dashboard/ManagementAnalyticsPage';
import { ApplicationDashboardPage } from '@/features/dashboard/ApplicationDashboardPage';
import { PersonalDashboardPage } from '@/features/dashboard/PersonalDashboardPage';
import { ReportsPage } from '@/features/report/ReportsPage';
import { ReconciliationPage } from '@/features/reconciliation/ReconciliationPage';
import { NotificationPolicyPage } from '@/features/notification/NotificationPolicyPage';
import { IntegrationsAdminPage } from '@/features/integration/IntegrationsAdminPage';
import { AuditLogsPage } from '@/features/iam/AuditLogsPage';
import { RolesMatrixPage } from '@/features/iam/RolesMatrixPage';
import { UsersAdminPage } from '@/features/iam/UsersAdminPage';
import { ScheduleForecastPage } from '@/features/execution/ScheduleForecastPage';
import { ArchivePurgePage } from '@/features/integration/ArchivePurgePage';
import { UnitsPage } from '@/features/engineering/UnitsPage';
import { SectionsPage } from '@/features/engineering/SectionsPage';
import { MachinesPage } from '@/features/engineering/MachinesPage';
import { VendorsPage } from '@/features/engineering/VendorsPage';
import { ParametersPage } from '@/features/engineering/ParametersPage';
import { ChecklistsPage } from '@/features/engineering/ChecklistsPage';
import { OperationsPage } from '@/features/engineering/OperationsPage';
import { OperationFamiliesPage } from '@/features/engineering/OperationFamiliesPage';
import { ProcessTemplatesPage } from '@/features/engineering/ProcessTemplatesPage';
import { DesignInputsPage } from '@/features/engineering/DesignInputsPage';
import { STITCH_SCREENS } from '@/stitch/registry';
import { StitchScreenHost } from '@/stitch/StitchScreenHost';

function ProtectedRoute({ children }: { children: React.ReactNode }): React.JSX.Element {
  const { isAuthenticated, isLoading, user } = useAuth();
  const location = useLocation();

  if (isLoading) {
    return (
      <div className="min-h-screen flex items-center justify-center bg-surface text-sm text-on-surface-variant">
        Restoring session...
      </div>
    );
  }

  if (!isAuthenticated) {
    return <Navigate to="/login" replace state={{ from: location }} />;
  }

  if (user?.mustChangePassword && location.pathname !== '/change-password') {
    return <Navigate to="/change-password" replace />;
  }

  return <>{children}</>;
}

function RoleGuard({
  roles,
  children,
}: {
  roles: readonly SystemRole[];
  children: React.ReactNode;
}): React.JSX.Element {
  const { user } = useAuth();
  const userRoles = user?.roles ?? [];
  const allowed = roles.some((r) => userRoles.includes(r));
  if (!allowed) {
    if (userRoles.includes('OPERATOR')) return <Navigate to="/execution/my-work" replace />;
    if (userRoles.includes('QC')) return <Navigate to="/execution/job-board" replace />;
    return <Navigate to="/personal-dashboard" replace />;
  }
  return <>{children}</>;
}

function HomeLanding(): React.JSX.Element {
  const { user } = useAuth();
  const userRoles = user?.roles ?? [];
  const hasDashboardRole = userRoles.some((r) => ['ADMIN', 'PM', 'DESIGNER', 'MANAGEMENT'].includes(r));
  if (!hasDashboardRole) {
    if (userRoles.includes('OPERATOR')) return <Navigate to="/execution/my-work" replace />;
    if (userRoles.includes('QC')) return <Navigate to="/execution/job-board" replace />;
  }
  return <ApplicationDashboardPage />;
}

const SHELL_SCREENS = STITCH_SCREENS.filter((s) => !s.standaloneShell);
const STANDALONE_SCREENS = STITCH_SCREENS.filter((s) => s.standaloneShell);

export function AppRoutes(): React.JSX.Element {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route
        path="/change-password"
        element={
          <ProtectedRoute>
            <ChangePasswordPage />
          </ProtectedRoute>
        }
      />

      {STANDALONE_SCREENS.filter(
        (s) =>
          s.route !== '/execution/waiting-queue' &&
          s.route !== '/execution/route-decision' &&
          s.route !== '/vendor/dc-tracking' &&
          s.route !== '/execution/operator-checksheet' &&
          s.route !== '/analytics',
      ).map((screen) => (
        <Route
          key={screen.id}
          path={screen.route}
          element={
            <ProtectedRoute>
              <StitchScreenHost screen={screen} />
            </ProtectedRoute>
          }
        />
      ))}

      <Route
        element={
          <ProtectedRoute>
            <AppShell />
          </ProtectedRoute>
        }
      >
        <Route path="/orders/purchase-orders" element={<PurchaseOrdersListPage />} />
        <Route path="/orders/purchase-orders/edit" element={<UnifiedPoScCreatePage />} />
        <Route path="/orders/size-cards" element={<SizeCardsListPage />} />
        <Route path="/orders/size-cards/details" element={<SizeCardDetailPage />} />
        <Route path="/orders/sc-stage" element={<ScStagePage />} />
        <Route
          path="/orders/traceability"
          element={
            <RoleGuard roles={['ADMIN', 'PM', 'MANAGEMENT', 'QC', 'DESIGNER']}>
              <PieceTraceScListPage />
            </RoleGuard>
          }
        />
        <Route
          path="/orders/traceability/pieces/:pieceId"
          element={
            <RoleGuard roles={['ADMIN', 'PM', 'MANAGEMENT', 'QC', 'DESIGNER']}>
              <PieceTraceDetailPage />
            </RoleGuard>
          }
        />
        <Route
          path="/orders/traceability/:scId/products/:scProductId"
          element={
            <RoleGuard roles={['ADMIN', 'PM', 'MANAGEMENT', 'QC', 'DESIGNER']}>
              <PieceTracePieceListPage />
            </RoleGuard>
          }
        />
        <Route
          path="/orders/traceability/:scId"
          element={
            <RoleGuard roles={['ADMIN', 'PM', 'MANAGEMENT', 'QC', 'DESIGNER']}>
              <PieceTraceProductListPage />
            </RoleGuard>
          }
        />
        <Route path="/orders/rm-intake" element={<RmIntakeAttentionPage />} />
        <Route path="/execution/waiting-queue" element={<WaitingQueuePage />} />
        <Route path="/execution/route-decision" element={<RouteDecisionPage />} />
        <Route
          path="/planning/priorities"
          element={
            <RequirePermission code="WORK_RELEASE">
              <DailyPrioritiesPage />
            </RequirePermission>
          }
        />
        <Route path="/execution/pm-board" element={<PmSectionBoardPage />} />
        <Route path="/execution/pm-board/controls" element={<PmOpControlsPage />} />
        <Route path="/vendor/rm-dcs" element={<RoleGuard roles={['ADMIN', 'PM', 'QC']}><RmVendorDcsPage /></RoleGuard>} />
        <Route path="/vendor/dc-tracking" element={<VendorDcTrackingPage />} />
        <Route path="/vendor/returns" element={<VendorReturnsPage />} />
        <Route path="/execution/job-board" element={<RoleGuard roles={['ADMIN', 'PM', 'OPERATOR', 'QC']}><JobBoardPage /></RoleGuard>} />
        <Route path="/execution/my-work" element={<RoleGuard roles={['ADMIN', 'PM', 'OPERATOR', 'QC']}><MyWorkPage /></RoleGuard>} />
        <Route path="/execution/my-work/operation" element={<RoleGuard roles={['ADMIN', 'PM', 'OPERATOR']}><MyWorkOperationPage /></RoleGuard>} />
        <Route path="/execution/operator-checksheet" element={<OperatorChecksheetPage />} />
        <Route path="/quality/qc-queue" element={<QcQueuePage />} />
        <Route path="/quality/qc-queue/operation" element={<QcOperationPage />} />
        <Route path="/quality/attention" element={<RoleGuard roles={['ADMIN', 'PM']}><AttentionPage /></RoleGuard>} />
        <Route path="/quality/rm-for-rejection" element={<RoleGuard roles={['ADMIN', 'PM']}><RmForRejectionPage /></RoleGuard>} />
        <Route path="/quality/exceptions" element={<ExceptionsNcrPage />} />
        <Route path="/orders/size-cards/timeline" element={<SizeCardTimelinePage />} />
        <Route path="/" element={<HomeLanding />} />
        <Route path="/personal-dashboard" element={<PersonalDashboardPage />} />
        <Route path="/analytics" element={<ManagementAnalyticsPage />} />
        <Route path="/reports" element={<ReportsPage />} />
        <Route path="/reconciliation" element={<ReconciliationPage />} />
        <Route path="/admin/notifications" element={<NotificationPolicyPage />} />
        <Route path="/profile" element={<ProfilePage />} />
        <Route path="/admin/integrations" element={<IntegrationsAdminPage />} />
        <Route path="/admin/audit-logs" element={<AuditLogsPage />} />
        <Route path="/admin/roles" element={<RolesMatrixPage />} />
        <Route path="/admin/users" element={<UsersAdminPage />} />
        <Route path="/planning/schedule" element={<ScheduleForecastPage />} />
        <Route path="/admin/archive" element={<ArchivePurgePage />} />
        <Route path="/engineering/units" element={<UnitsPage />} />
        <Route path="/engineering/sections" element={<SectionsPage />} />
        <Route path="/engineering/machines" element={<MachinesPage />} />
        <Route path="/engineering/vendors" element={<RoleGuard roles={['ADMIN', 'PM']}><VendorsPage /></RoleGuard>} />
        <Route path="/engineering/parameters" element={<ParametersPage />} />
        <Route path="/engineering/checklists" element={<ChecklistsPage />} />
        <Route path="/engineering/operations" element={<OperationsPage />} />
        <Route path="/engineering/operation-families" element={<OperationFamiliesPage />} />
        <Route path="/engineering/templates" element={<ProcessTemplatesPage />} />
        <Route path="/engineering/design-inputs" element={<DesignInputsPage />} />
        {SHELL_SCREENS.filter(
          (s) =>
            s.route !== '/' &&
            s.route !== '/planning/priorities' &&
            s.route !== '/execution/pm-board' &&
            s.route !== '/execution/pm-board/controls' &&
            s.route !== '/vendor/returns' &&
            s.route !== '/execution/my-work' &&
            s.route !== '/execution/my-work/operation' &&
            s.route !== '/quality/qc-queue' &&
            s.route !== '/quality/qc-queue/operation' &&
            s.route !== '/quality/exceptions' &&
            s.route !== '/orders/size-cards/timeline' &&
            s.route !== '/orders/rm-intake' &&
            s.route !== '/analytics' &&
            s.route !== '/reports' &&
            s.route !== '/reconciliation' &&
            s.route !== '/admin/notifications' &&
            s.route !== '/profile' &&
            s.route !== '/admin/integrations' &&
            s.route !== '/admin/audit-logs' &&
            s.route !== '/admin/roles' &&
            s.route !== '/admin/users' &&
            s.route !== '/planning/schedule' &&
            s.route !== '/admin/archive' &&
            s.route !== '/engineering/units' &&
            s.route !== '/engineering/sections' &&
            s.route !== '/engineering/machines' &&
            s.route !== '/engineering/vendors' &&
            s.route !== '/engineering/parameters' &&
            s.route !== '/engineering/checklists' &&
            s.route !== '/engineering/operations' &&
            s.route !== '/engineering/templates' &&
            s.route !== '/engineering/design-inputs',
        ).map((screen) => (
          <Route
            key={screen.id}
            path={screen.route}
            element={<StitchScreenHost screen={screen} />}
          />
        ))}
        <Route path="/execution/machines" element={<Navigate to="/engineering/machines" replace />} />
        <Route path="/completion" element={<Navigate to="/orders/size-cards/timeline" replace />} />
      </Route>

      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}
