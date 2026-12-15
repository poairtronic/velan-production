import React, { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';

interface ReconciliationItem {
  id: string;
  category: string;
  severity: 'HIGH' | 'MEDIUM' | 'LOW';
  reference: string;
  summary: string;
  status: 'OPEN' | 'ACKNOWLEDGED';
}

export function ReconciliationPage(): React.JSX.Element {
  const qc = useQueryClient();
  const [reason, setReason] = useState('');

  const { data: items = [], isLoading } = useQuery({
    queryKey: ['reconciliation', 'items'],
    queryFn: () => apiRequest<ReconciliationItem[]>('/api/v1/reconciliation/items'),
  });

  const runMutation = useMutation({
    mutationFn: () => apiRequest<void>('/api/v1/reconciliation/run', { method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['reconciliation', 'items'] }),
  });

  const ackMutation = useMutation({
    mutationFn: (id: string) =>
      apiRequest<void>(`/api/v1/reconciliation/items/${id}/acknowledge`, {
        method: 'POST',
        body: { reason },
      }),
    onSuccess: () => {
      setReason('');
      qc.invalidateQueries({ queryKey: ['reconciliation', 'items'] });
    },
  });

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Reconciliation (Production vs RM &amp; ECR)</h1>
          <p className="text-sm text-text-secondary">
            Admin &amp; PM only (`ReconciliationController`). Acknowledge items with a mandatory reason.
          </p>
        </div>
        <Button onClick={() => runMutation.mutate()} disabled={runMutation.isPending}>
          {runMutation.isPending ? 'Running...' : 'Run Reconciliation Now'}
        </Button>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Mismatch Queue</CardTitle>
          <CardDescription>
            {isLoading ? 'Loading reconciliation items...' : 'Enter a reason before acknowledging an open item.'}
          </CardDescription>
        </CardHeader>
        <CardContent className="space-y-4">
          <Input
            placeholder="Mandatory reason for acknowledgement..."
            value={reason}
            onChange={(e) => setReason(e.target.value)}
            className="max-w-md"
          />

          <div className="overflow-x-auto">
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                  <th className="px-3 py-2.5">Reference</th>
                  <th className="px-3 py-2.5">Category</th>
                  <th className="px-3 py-2.5">Severity</th>
                  <th className="px-3 py-2.5">Summary</th>
                  <th className="px-3 py-2.5">Status</th>
                  <th className="px-3 py-2.5 text-right">Action</th>
                </tr>
              </thead>
              <tbody>
                {items.map((item) => (
                  <tr key={item.id} className="border-b border-border-subtle">
                    <td className="px-3 py-2.5 font-medium">{item.reference}</td>
                    <td className="px-3 py-2.5 font-mono text-xs">{item.category}</td>
                    <td className="px-3 py-2.5">
                      <Badge variant={item.severity === 'HIGH' ? 'destructive' : 'secondary'}>
                        {item.severity}
                      </Badge>
                    </td>
                    <td className="px-3 py-2.5 text-text-secondary">{item.summary}</td>
                    <td className="px-3 py-2.5">
                      <Badge variant={item.status === 'OPEN' ? 'outline' : 'success'}>
                        {item.status}
                      </Badge>
                    </td>
                    <td className="px-3 py-2.5 text-right">
                      {item.status === 'OPEN' && (
                        <Button
                          variant="outline"
                          size="sm"
                          disabled={!reason.trim() || ackMutation.isPending}
                          onClick={() => ackMutation.mutate(item.id)}
                        >
                          Acknowledge
                        </Button>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </CardContent>
      </Card>
    </div>
  );
}
