import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

interface QcQueueItem {
  id: string;
  pieceCode: string;
  operation: string;
  type: string;
  status: string;
}

export function QcQueuePage(): React.JSX.Element {
  const { data: queue = [], isLoading } = useQuery({
    queryKey: ['quality', 'qc-queue'],
    queryFn: () => apiRequest<QcQueueItem[]>('/api/v1/qc/queue'),
  });

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">QC Queue (Blind Inspection)</h1>
        <p className="text-sm text-text-secondary">
          Independent blind QC (`QcExecutionController`, `FinalQcController`). Operator readings are hidden.
        </p>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Pending Inspections</CardTitle>
          <CardDescription>
            {isLoading ? 'Loading QC queue...' : 'Select a piece to open the blind QC measurement grid.'}
          </CardDescription>
        </CardHeader>
        <CardContent>
          <table className="w-full text-sm">
            <thead>
              <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                <th className="px-3 py-2">Piece</th>
                <th className="px-3 py-2">Operation</th>
                <th className="px-3 py-2">Type</th>
                <th className="px-3 py-2">Status</th>
                <th className="px-3 py-2 text-right">Action</th>
              </tr>
            </thead>
            <tbody>
              {queue.map((q) => (
                <tr key={q.id} className="border-b border-border-subtle">
                  <td className="px-3 py-2 font-mono text-xs font-medium">{q.pieceCode}</td>
                  <td className="px-3 py-2">{q.operation}</td>
                  <td className="px-3 py-2">
                    <Badge variant="secondary">{q.type}</Badge>
                  </td>
                  <td className="px-3 py-2">
                    <Badge variant="outline">{q.status}</Badge>
                  </td>
                  <td className="px-3 py-2 text-right">
                    <Button size="sm">Inspect</Button>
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
