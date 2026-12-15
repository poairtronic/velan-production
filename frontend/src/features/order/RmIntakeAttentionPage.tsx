import React from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiRequest, unwrapList, type PageResult } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

interface AttentionItem {
  id: string;
  scNumber: string;
  reasonCode: string;
  severity: 'HIGH' | 'MEDIUM' | 'LOW';
  status: string;
}

export function RmIntakeAttentionPage(): React.JSX.Element {
  const qc = useQueryClient();

  const { data, isLoading } = useQuery({
    queryKey: ['orders', 'rm-attention'],
    queryFn: () => apiRequest<AttentionItem[] | PageResult<AttentionItem>>('/api/v1/rm-intake/attention'),
  });
  const items = unwrapList(data);

  const resolveMutation = useMutation({
    mutationFn: (id: string) =>
      apiRequest<void>(`/api/v1/rm-intake/attention/${id}/resolve`, { method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['orders', 'rm-attention'] }),
  });

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">RM Intake &amp; Attention Queue</h1>
          <p className="text-sm text-text-secondary">
            Review RM attention items (`RmAttentionController`) and post-start SC revisions (`RmRevisionController`).
          </p>
        </div>
        <Button variant="outline">Re-evaluate All</Button>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Attention &amp; Revision Queue</CardTitle>
          <CardDescription>
            {isLoading ? 'Loading RM attention queue...' : 'Acknowledge, dismiss, or resolve RM intake discrepancies.'}
          </CardDescription>
        </CardHeader>
        <CardContent>
          <table className="w-full text-sm">
            <thead>
              <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                <th className="px-3 py-2">SC Number</th>
                <th className="px-3 py-2">Reason Code</th>
                <th className="px-3 py-2">Severity</th>
                <th className="px-3 py-2">Status</th>
                <th className="px-3 py-2 text-right">Action</th>
              </tr>
            </thead>
            <tbody>
              {items.map((item) => (
                <tr key={item.id} className="border-b border-border-subtle">
                  <td className="px-3 py-2 font-medium">{item.scNumber}</td>
                  <td className="px-3 py-2 font-mono text-xs">{item.reasonCode}</td>
                  <td className="px-3 py-2">
                    <Badge variant={item.severity === 'HIGH' ? 'destructive' : 'secondary'}>
                      {item.severity}
                    </Badge>
                  </td>
                  <td className="px-3 py-2">
                    <Badge variant={item.status === 'OPEN' ? 'outline' : 'success'}>{item.status}</Badge>
                  </td>
                  <td className="px-3 py-2 text-right">
                    {item.status === 'OPEN' && (
                      <Button
                        variant="outline"
                        size="sm"
                        disabled={resolveMutation.isPending}
                        onClick={() => resolveMutation.mutate(item.id)}
                      >
                        Resolve
                      </Button>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </CardContent>
      </Card>
    </div>
  );
}
