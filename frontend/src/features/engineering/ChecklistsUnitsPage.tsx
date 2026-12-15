import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

interface ChecklistItem {
  code: string;
  title: string;
  parameterCount?: number;
  status: string;
}

interface UnitItem {
  symbol: string;
  name: string;
}

export function ChecklistsUnitsPage(): React.JSX.Element {
  const checklistsQuery = useQuery({
    queryKey: ['engineering', 'checklists'],
    queryFn: () => apiRequest<ChecklistItem[]>('/api/v1/checklists'),
  });

  const unitsQuery = useQuery({
    queryKey: ['engineering', 'units'],
    queryFn: () => apiRequest<UnitItem[]>('/api/v1/units'),
  });

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Checklists &amp; Units</h1>
          <p className="text-sm text-text-secondary">
            Master inspection checklists (`ChecklistController`) and engineering units (`UnitController`).
          </p>
        </div>
        <Button>New Checklist</Button>
      </div>

      <div className="grid gap-6 lg:grid-cols-3">
        <Card className="lg:col-span-2">
          <CardHeader>
            <CardTitle>Master Checklists</CardTitle>
            <CardDescription>
              {checklistsQuery.isLoading ? 'Loading checklists...' : 'Parameter sets attached to operations.'}
            </CardDescription>
          </CardHeader>
          <CardContent>
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                  <th className="px-3 py-2">Code</th>
                  <th className="px-3 py-2">Title</th>
                  <th className="px-3 py-2">Parameters</th>
                  <th className="px-3 py-2">Status</th>
                </tr>
              </thead>
              <tbody>
                {(checklistsQuery.data ?? []).map((c) => (
                  <tr key={c.code} className="border-b border-border-subtle">
                    <td className="px-3 py-2 font-mono text-xs">{c.code}</td>
                    <td className="px-3 py-2 font-medium">{c.title}</td>
                    <td className="px-3 py-2">{c.parameterCount ?? 0}</td>
                    <td className="px-3 py-2">
                      <Badge variant={c.status === 'ACTIVE' ? 'success' : 'secondary'}>{c.status}</Badge>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Engineering Units</CardTitle>
            <CardDescription>{unitsQuery.isLoading ? 'Loading...' : 'Standard measurement units.'}</CardDescription>
          </CardHeader>
          <CardContent className="space-y-2 text-sm">
            {(unitsQuery.data ?? []).map((u) => (
              <div key={u.symbol} className="flex items-center justify-between border-b border-border-subtle pb-2">
                <span className="font-mono font-medium">{u.symbol}</span>
                <span className="text-text-secondary">{u.name}</span>
              </div>
            ))}
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
