import React from 'react';
import { Navigate, Route, Routes } from 'react-router-dom';
import { AppShell } from '@/components/layout/AppShell';
import { useAuth } from '@/features/iam/AuthContext';
import { LoginPage } from '@/features/iam/LoginPage';
import { ChangePasswordPage } from '@/features/iam/ChangePasswordPage';
import { ProfilePage } from '@/features/iam/ProfilePage';
import { UsersAdminPage } from '@/features/iam/UsersAdminPage';
import { IntegrationsAdminPage } from '@/features/integration/IntegrationsAdminPage';
import { NotificationPolicyPage } from '@/features/notification/NotificationPolicyPage';
import { ReconciliationPage } from '@/features/reconciliation/ReconciliationPage';
import { DashboardPage } from '@/features/dashboard/DashboardPage';
import { ReportsPage } from '@/features/report/ReportsPage';
import { OperationsParametersPage } from '@/features/engineering/OperationsParametersPage';
import { ChecklistsUnitsPage } from '@/features/engineering/ChecklistsUnitsPage';
import { ProcessTemplatesPage } from '@/features/engineering/ProcessTemplatesPage';
import { PurchaseOrdersPage } from '@/features/order/PurchaseOrdersPage';
import { SizeCardsPage } from '@/features/order/SizeCardsPage';
import { RmIntakeAttentionPage } from '@/features/order/RmIntakeAttentionPage';
import { MyWorkPage } from '@/features/execution/MyWorkPage';
import { WaitingQueueRoutingPage } from '@/features/execution/WaitingQueueRoutingPage';
import { PmSectionBoardPage } from '@/features/execution/PmSectionBoardPage';
import { MachinesPage } from '@/features/execution/MachinesPage';
import { DailyPrioritiesPage } from '@/features/execution/DailyPrioritiesPage';
import { ScheduleForecastPage } from '@/features/execution/ScheduleForecastPage';
import { QcQueuePage } from '@/features/quality/QcQueuePage';
import { ExceptionsNcrPage } from '@/features/qcexception/ExceptionsNcrPage';
import { VendorDcTrackingPage } from '@/features/vendor/VendorDcTrackingPage';
import { CompletionLifecyclePage } from '@/features/completion/CompletionLifecyclePage';

function ProtectedRoute({ children }: { children: React.ReactNode }): React.JSX.Element {
  const { isAuthenticated } = useAuth();
  if (!isAuthenticated) {
    return <Navigate to="/login" replace />;
  }
  return <>{children}</>;
}

export function AppRoutes(): React.JSX.Element {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route
        element={
          <ProtectedRoute>
            <AppShell />
          </ProtectedRoute>
        }
      >
        <Route path="/" element={<DashboardPage />} />
        <Route path="/reports" element={<ReportsPage />} />
        <Route path="/profile" element={<ProfilePage />} />
        <Route path="/change-password" element={<ChangePasswordPage />} />
        <Route path="/completion" element={<CompletionLifecyclePage />} />
        <Route path="/admin/users" element={<UsersAdminPage />} />
        <Route path="/admin/integrations" element={<IntegrationsAdminPage />} />
        <Route path="/admin/notifications" element={<NotificationPolicyPage />} />
        <Route path="/reconciliation" element={<ReconciliationPage />} />
        <Route path="/engineering/operations" element={<OperationsParametersPage />} />
        <Route path="/engineering/checklists" element={<ChecklistsUnitsPage />} />
        <Route path="/engineering/templates" element={<ProcessTemplatesPage />} />
        <Route path="/orders/purchase-orders" element={<PurchaseOrdersPage />} />
        <Route path="/orders/size-cards" element={<SizeCardsPage />} />
        <Route path="/orders/rm-intake" element={<RmIntakeAttentionPage />} />
        <Route path="/planning/priorities" element={<DailyPrioritiesPage />} />
        <Route path="/planning/schedule" element={<ScheduleForecastPage />} />
        <Route path="/execution/my-work" element={<MyWorkPage />} />
        <Route path="/execution/waiting-queue" element={<WaitingQueueRoutingPage />} />
        <Route path="/execution/pm-board" element={<PmSectionBoardPage />} />
        <Route path="/execution/machines" element={<MachinesPage />} />
        <Route path="/quality/qc-queue" element={<QcQueuePage />} />
        <Route path="/quality/exceptions" element={<ExceptionsNcrPage />} />
        <Route path="/vendor/dc-tracking" element={<VendorDcTrackingPage />} />
      </Route>
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}
