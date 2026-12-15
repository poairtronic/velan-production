import React from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

interface QcExceptionItem {
  id: string;
  pieceCode: string;
  disposition: string;
  ecrStatus: string;
}

export function ExceptionsNcrPage(): React.JSX.Element {
  const qc = useQueryClient();

  const { data: exceptions = [], isLoading } = useQuery({
    queryKey: ['qcexception', 'list'],
    queryFn: () => apiRequest<QcExceptionItem[]>('/api/v1/qc-exceptions'),
  });

  const releaseMutation = useMutation({
    mutationFn: (id: string) =>
      apiRequest<void>(`/api/v1/replacement-release/${id}/release`, { method: 'POST' }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['qcexception', 'list'] }),
  });

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">NCR &amp; QC Exceptions</h1>
        <p className="text-sm text-text-secondary">
          Exception dispositions (`QcExceptionController`) and PM Replacement Release Gate (`ReplacementReleaseController`).
        </p>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Open Exceptions</CardTitle>
          <CardDescription>
            {isLoading ? 'Loading exceptions...' : 'ECR is send-only; PM manually releases replacement pieces.'}
          </CardDescription>
        </CardHeader>
        <CardContent>
          <table className="w-full text-sm">
            <thead>
              <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                <th className="px-3 py-2">NCR ID</th>
                <th className="px-3 py-2">Piece</th>
                <th className="px-3 py-2">Disposition</th>
                <th className="px-3 py-2">ECR Status</th>
                <th className="px-3 py-2 text-right">PM Action</th>
              </tr>
            </thead>
            <tbody>
              {exceptions.map((ex) => (
                <tr key={ex.id} className="border-b border-border-subtle">
                  <td className="px-3 py-2 font-medium">{ex.id}</td>
                  <td className="px-3 py-2 font-mono text-xs">{ex.pieceCode}</td>
                  <td className="px-3 py-2">
                    <Badge variant="destructive">{ex.disposition}</Badge>
                  </td>
                  <td className="px-3 py-2">
                    <Badge variant="secondary">{ex.ecrStatus}</Badge>
                  </td>
                  <td className="px-3 py-2 text-right">
                    {ex.disposition === 'AWAITING_REPLACEMENT_RELEASE' && (
                      <Button
                        size="sm"
                        disabled={releaseMutation.isPending}
                        onClick={() => releaseMutation.mutate(ex.id)}
                      >
                        Release Replacement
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
