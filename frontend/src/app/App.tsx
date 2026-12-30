import React from 'react';
import { BrowserRouter } from 'react-router-dom';
import { QueryClientProvider } from '@tanstack/react-query';
import '@/lib/env';
import { queryClient } from '@/lib/api/queryClient';
import { AuthProvider } from '@/features/iam/AuthContext';
import { NotificationDrawer, NotificationProvider } from '@/features/notification';
import { ErrorBoundary } from '@/components/layout/ErrorBoundary';
import { GlobalOverlays } from '@/components/layout/GlobalOverlays';
import { AppRoutes } from '@/routes/AppRoutes';

export default function App(): React.JSX.Element {
  return (
    <ErrorBoundary>
      <QueryClientProvider client={queryClient}>
        <BrowserRouter>
          <AuthProvider>
            <NotificationProvider>
              <GlobalOverlays />
              <NotificationDrawer />
              <AppRoutes />
            </NotificationProvider>
          </AuthProvider>
        </BrowserRouter>
      </QueryClientProvider>
    </ErrorBoundary>
  );
}
