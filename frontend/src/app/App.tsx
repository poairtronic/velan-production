import React from 'react';
import { BrowserRouter } from 'react-router-dom';
import { QueryClientProvider } from '@tanstack/react-query';
import '@/lib/env';
import { queryClient } from '@/lib/api/queryClient';
import { AuthProvider } from '@/features/iam/AuthContext';
import { AppRoutes } from '@/routes/AppRoutes';

export default function App(): React.JSX.Element {
  return (
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </BrowserRouter>
    </QueryClientProvider>
  );
}
