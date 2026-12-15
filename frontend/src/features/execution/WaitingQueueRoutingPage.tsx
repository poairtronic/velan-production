import React from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

interface WaitingPiece {
  id: string;
  pieceCode: string;
  operation: string;
  route: 'IN_HOUSE' | 'VENDOR';
  state: 'WAITING' | 'PENDING';
}

export function WaitingQueueRoutingPage(): React.JSX.Element {
  const qc = useQueryClient();

  const { data: queue = [], isLoading } = useQuery({
    queryKey: ['execution', 'waiting-queue'],
    queryFn: () => apiRequest<WaitingPiece[]>('/api/v1/waiting-queue'),
  });

  const scheduleMutation = useMutation({
    mutationFn: (id: string) =>
      apiRequest<void>(`/api/v1/waiting-queue/${id}/schedule`, { method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['execution', 'waiting-queue'] }),
  });

  const routeMutation = useMutation({
    mutationFn: ({ id, route }: { id: string; route: 'IN_HOUSE' | 'VENDOR' }) =>
      apiRequest<void>(`/api/v1/piece-operation-routes/${id}/route`, {
        method: 'POST',
        body: { route },
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['execution', 'waiting-queue'] }),
  });

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">Waiting Queue &amp; Flexible Routing</h1>
        <p className="text-sm text-text-secondary">
          Phase 52.2 route turn decision (`PieceOperationRouteController`) &amp; Phase 52.3 calculated waiting queue (`WaitingQueueController`).
        </p>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Calculated Waiting Queue</CardTitle>
          <CardDescription>
            {isLoading ? 'Loading waiting queue...' : 'Decide In-House vs Vendor route and schedule WAITING pieces to PENDING.'}
          </CardDescription>
        </CardHeader>
        <CardContent>
          <table className="w-full text-sm">
            <thead>
              <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                <th className="px-3 py-2">Piece</th>
                <th className="px-3 py-2">Operation</th>
                <th className="px-3 py-2">Route</th>
                <th className="px-3 py-2">State</th>
                <th className="px-3 py-2 text-right">Actions</th>
              </tr>
            </thead>
            <tbody>
              {queue.map((q) => (
                <tr key={q.id} className="border-b border-border-subtle">
                  <td className="px-3 py-2 font-mono text-xs font-medium">{q.pieceCode}</td>
                  <td className="px-3 py-2">{q.operation}</td>
                  <td className="px-3 py-2">
                    <Badge variant={q.route === 'VENDOR' ? 'secondary' : 'default'}>{q.route}</Badge>
                  </td>
                  <td className="px-3 py-2">
                    <Badge variant={q.state === 'PENDING' ? 'success' : 'outline'}>{q.state}</Badge>
                  </td>
                  <td className="px-3 py-2 text-right space-x-2">
                    <Button
                      variant="outline"
                      size="sm"
                      disabled={routeMutation.isPending}
                      onClick={() =>
                        routeMutation.mutate({
                          id: q.id,
                          route: q.route === 'IN_HOUSE' ? 'VENDOR' : 'IN_HOUSE',
                        })
                      }
                    >
                      Switch Route
                    </Button>
                    {q.state === 'WAITING' && (
                      <Button
                        size="sm"
                        disabled={scheduleMutation.isPending}
                        onClick={() => scheduleMutation.mutate(q.id)}
                      >
                        Schedule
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
