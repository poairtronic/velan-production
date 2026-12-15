import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest, unwrapList, type PageResult } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

interface ChecklistItem {
  id?: string;
  code: string;
  name?: string;
  title?: string;
  parameterCount?: number;
  active?: boolean;
  status?: string;
}

interface UnitItem {
  id?: string;
  code?: string;
  symbol?: string;
  name: string;
}

export function ChecklistsUnitsPage(): React.JSX.Element {
  const checklistsQuery = useQuery({
    queryKey: ['engineering', 'checklists'],
    queryFn: () => apiRequest<ChecklistItem[] | PageResult<ChecklistItem>>('/api/v1/checklists'),
  });

  const unitsQuery = useQuery({
    queryKey: ['engineering', 'units'],
    queryFn: () => apiRequest<UnitItem[] | PageResult<UnitItem>>('/api/v1/units'),
  });

  const checklists = unwrapList(checklistsQuery.data);
  const units = unwrapList(unitsQuery.data);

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
                {checklists.map((c) => {
                  const status = c.status ?? (c.active ? 'ACTIVE' : 'INACTIVE');
                  return (
                    <tr key={c.id ?? c.code} className="border-b border-border-subtle">
                      <td className="px-3 py-2 font-mono text-xs">{c.code}</td>
                      <td className="px-3 py-2 font-medium">{c.title ?? c.name ?? c.code}</td>
                      <td className="px-3 py-2">{c.parameterCount ?? 0}</td>
                      <td className="px-3 py-2">
                        <Badge variant={status === 'ACTIVE' ? 'success' : 'secondary'}>{status}</Badge>
                      </td>
                    </tr>
                  );
                })}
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
            {units.map((u) => {
              const code = u.symbol ?? u.code ?? u.name;
              return (
                <div key={u.id ?? code} className="flex items-center justify-between border-b border-border-subtle pb-2">
                  <span className="font-mono font-medium">{code}</span>
                  <span className="text-text-secondary">{u.name}</span>
                </div>
              );
            })}
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
