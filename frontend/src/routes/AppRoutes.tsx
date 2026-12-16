import React from 'react';
import { Navigate, Route, Routes, useLocation } from 'react-router-dom';
import { AppShell } from '@/components/layout/AppShell';
import { useAuth } from '@/features/iam/AuthContext';
import { LoginPage } from '@/features/iam/LoginPage';
import { ChangePasswordPage } from '@/features/iam/ChangePasswordPage';
import { UnifiedPoScCreatePage } from '@/features/orders/UnifiedPoScCreatePage';
import { SizeCardsListPage } from '@/features/orders/SizeCardsListPage';
import { PurchaseOrdersListPage } from '@/features/orders/PurchaseOrdersListPage';
import { SizeCardDetailPage } from '@/features/orders/SizeCardDetailPage';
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

      {STANDALONE_SCREENS.map((screen) => (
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
        {SHELL_SCREENS.map((screen) => (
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
