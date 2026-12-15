import React, { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';

interface ScheduledPiece {
  id: string;
  pieceCode: string;
  scNumber: string;
  operation: string;
  machine: string;
  status: string;
}

export function MyWorkPage(): React.JSX.Element {
  const qc = useQueryClient();
  const [readings, setReadings] = useState<Record<string, string>>({});

  const { data: pieces = [], isLoading } = useQuery({
    queryKey: ['execution', 'worklist'],
    queryFn: () => apiRequest<ScheduledPiece[]>('/api/v1/execution/worklist'),
  });

  const submitMutation = useMutation({
    mutationFn: ({ id, reading }: { id: string; reading: string }) =>
      apiRequest<void>(`/api/v1/execution/${id}/submit`, {
        method: 'POST',
        body: { reading },
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['execution', 'worklist'] }),
  });

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">My Work (Scheduled-Only Checksheet)</h1>
        <p className="text-sm text-text-secondary">
          Operator bulk entry grid (`OperatorExecutionController`). Only `PENDING` scheduled pieces appear here (Phase 52.3).
        </p>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Assigned Worklist</CardTitle>
          <CardDescription>
            {isLoading ? 'Loading worklist...' : 'Enter dimensional readings and submit per piece.'}
          </CardDescription>
        </CardHeader>
        <CardContent>
          <table className="w-full text-sm">
            <thead>
              <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                <th className="px-3 py-2">Piece</th>
                <th className="px-3 py-2">SC</th>
                <th className="px-3 py-2">Operation</th>
                <th className="px-3 py-2">Machine</th>
                <th className="px-3 py-2">Reading (mm)</th>
                <th className="px-3 py-2">Status</th>
                <th className="px-3 py-2 text-right">Action</th>
              </tr>
            </thead>
            <tbody>
              {pieces.map((p) => {
                const val = readings[p.id] ?? '';
                const submitted = p.status === 'SUBMITTED';
                return (
                  <tr key={p.id} className="border-b border-border-subtle">
                    <td className="px-3 py-2 font-mono text-xs font-medium">{p.pieceCode}</td>
                    <td className="px-3 py-2">{p.scNumber}</td>
                    <td className="px-3 py-2">{p.operation}</td>
                    <td className="px-3 py-2">{p.machine}</td>
                    <td className="px-3 py-2">
                      <Input
                        value={val}
                        disabled={submitted}
                        onChange={(e) => setReadings((prev) => ({ ...prev, [p.id]: e.target.value }))}
                        className="h-8 w-28"
                        placeholder="0.00"
                      />
                    </td>
                    <td className="px-3 py-2">
                      <Badge variant={submitted ? 'success' : 'default'}>{p.status}</Badge>
                    </td>
                    <td className="px-3 py-2 text-right">
                      {!submitted && (
                        <Button
                          size="sm"
                          disabled={!val.trim() || submitMutation.isPending}
                          onClick={() => submitMutation.mutate({ id: p.id, reading: val })}
                        >
                          Submit
                        </Button>
                      )}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </CardContent>
      </Card>
    </div>
  );
}
