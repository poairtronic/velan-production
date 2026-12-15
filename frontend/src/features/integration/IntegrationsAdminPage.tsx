import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';

interface IntegrationStatus {
  status?: string;
  lastRunAt?: string;
  pendingCount?: number;
}

export function IntegrationsAdminPage(): React.JSX.Element {
  const rmQuery = useQuery({
    queryKey: ['integrations', 'rm', 'status'],
    queryFn: () => apiRequest<IntegrationStatus>('/api/v1/admin/integrations/rm/status'),
  });
  const ecrQuery = useQuery({
    queryKey: ['integrations', 'ecr', 'status'],
    queryFn: () => apiRequest<IntegrationStatus>('/api/v1/admin/integrations/ecr/status'),
  });

  const cards = [
    {
      name: 'RM Sync Connector',
      data: rmQuery.data,
      loading: rmQuery.isLoading,
      details: 'Polls Size Cards, Material Issues, and Vendor DCs from RM.',
    },
    {
      name: 'ECR Outbox',
      data: ecrQuery.data,
      loading: ecrQuery.isLoading,
      details: 'Send-only outbox for QC exceptions (no auto-resend on ambiguous timeout).',
    },
  ];

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">Integrations (RM &amp; ECR)</h1>
        <p className="text-sm text-text-secondary">
          Monitor RM sync runs (`RmSyncAdminController`) and ECR outbox delivery (`EcrOutboxAdminController`).
        </p>
      </div>

      <div className="grid gap-4 md:grid-cols-2">
        {cards.map((item) => (
          <Card key={item.name}>
            <CardHeader>
              <div className="flex items-center justify-between">
                <CardTitle>{item.name}</CardTitle>
                <Badge variant={item.data?.status === 'HEALTHY' ? 'success' : 'secondary'}>
                  {item.loading ? 'Loading...' : (item.data?.status ?? 'UNKNOWN')}
                </Badge>
              </div>
              <CardDescription>{item.details}</CardDescription>
            </CardHeader>
            <CardContent className="space-y-2 text-sm">
              <div className="flex justify-between">
                <span className="text-text-secondary">Last Run</span>
                <span className="font-medium">{item.data?.lastRunAt ?? '—'}</span>
              </div>
              <div className="flex justify-between">
                <span className="text-text-secondary">Pending / Attention</span>
                <span className="font-medium">{item.data?.pendingCount ?? 0}</span>
              </div>
            </CardContent>
          </Card>
        ))}
      </div>
    </div>
  );
}
