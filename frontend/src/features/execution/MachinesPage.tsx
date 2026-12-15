import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';

interface MachineItem {
  code: string;
  name: string;
  sectionName?: string;
  status: string;
  utilizationPercent?: number;
}

export function MachinesPage(): React.JSX.Element {
  const { data: machines = [], isLoading } = useQuery({
    queryKey: ['execution', 'machines'],
    queryFn: () => apiRequest<MachineItem[]>('/api/v1/machines'),
  });

  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold">Machines</h1>
        <p className="text-sm text-text-secondary">Shop-floor machine status &amp; utilization (`MachineController`).</p>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Machine Fleet</CardTitle>
          <CardDescription>{isLoading ? 'Loading machines...' : `${machines.length} machines`}</CardDescription>
        </CardHeader>
        <CardContent>
          <table className="w-full text-sm">
            <thead>
              <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                <th className="px-3 py-2">Code</th>
                <th className="px-3 py-2">Name</th>
                <th className="px-3 py-2">Section</th>
                <th className="px-3 py-2">Status</th>
                <th className="px-3 py-2 text-right">Utilization</th>
              </tr>
            </thead>
            <tbody>
              {machines.map((m) => (
                <tr key={m.code} className="border-b border-border-subtle">
                  <td className="px-3 py-2 font-mono text-xs">{m.code}</td>
                  <td className="px-3 py-2 font-medium">{m.name}</td>
                  <td className="px-3 py-2 text-text-secondary">{m.sectionName ?? '—'}</td>
                  <td className="px-3 py-2">
                    <Badge variant={m.status === 'RUNNING' ? 'success' : 'secondary'}>{m.status}</Badge>
                  </td>
                  <td className="px-3 py-2 text-right font-medium">
                    {m.utilizationPercent !== undefined ? `${m.utilizationPercent}%` : '—'}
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
