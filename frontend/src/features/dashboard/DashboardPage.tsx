import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { useAuth } from '@/features/iam/AuthContext';
import { ROLE_LABELS } from '@/features/iam/authTypes';

interface DashboardSummary {
  activeSizeCards?: number;
  waitingQueueCount?: number;
  inProgressPieces?: number;
  outOfToleranceCount?: number;
  openReconciliationCount?: number;
}

export function DashboardPage(): React.JSX.Element {
  const { user } = useAuth();
  const { data, isLoading, isError } = useQuery({
    queryKey: ['dashboard', 'summary'],
    queryFn: () => apiRequest<DashboardSummary>('/api/v1/dashboard/summary'),
  });

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold">Dashboard</h1>
          <p className="text-sm text-text-secondary">
            Live shop-floor metrics for {user ? ROLE_LABELS[user.role] : 'User'} (`DashboardController`).
          </p>
        </div>
        {isLoading && <Badge variant="outline">Loading...</Badge>}
        {isError && <Badge variant="destructive">Offline / Stub</Badge>}
      </div>

      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Card>
          <CardHeader className="pb-2">
            <CardDescription>Active Size Cards</CardDescription>
            <CardTitle className="text-2xl">{data?.activeSizeCards ?? '—'}</CardTitle>
          </CardHeader>
        </Card>
        <Card>
          <CardHeader className="pb-2">
            <CardDescription>Waiting Queue</CardDescription>
            <CardTitle className="text-2xl">{data?.waitingQueueCount ?? '—'}</CardTitle>
          </CardHeader>
        </Card>
        <Card>
          <CardHeader className="pb-2">
            <CardDescription>In-Progress Pieces</CardDescription>
            <CardTitle className="text-2xl">{data?.inProgressPieces ?? '—'}</CardTitle>
          </CardHeader>
        </Card>
        <Card>
          <CardHeader className="pb-2">
            <CardDescription>Out-of-Tolerance</CardDescription>
            <CardTitle className="text-2xl text-error">{data?.outOfToleranceCount ?? '—'}</CardTitle>
          </CardHeader>
        </Card>
      </div>
    </div>
  );
}
