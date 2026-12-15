import React, { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';

interface OperationItem {
  code: string;
  name: string;
  defaultRoute: 'IN_HOUSE' | 'VENDOR';
}

interface ParameterItem {
  code: string;
  name: string;
  unitSymbol?: string;
  dataType: string;
}

export function OperationsParametersPage(): React.JSX.Element {
  const [search, setSearch] = useState('');

  const opsQuery = useQuery({
    queryKey: ['engineering', 'operations'],
    queryFn: () => apiRequest<OperationItem[]>('/api/v1/operations'),
  });

  const paramsQuery = useQuery({
    queryKey: ['engineering', 'parameters'],
    queryFn: () => apiRequest<ParameterItem[]>('/api/v1/parameters'),
  });

  const filteredOps = (opsQuery.data ?? []).filter(
    (op) =>
      op.code.toLowerCase().includes(search.toLowerCase()) ||
      op.name.toLowerCase().includes(search.toLowerCase())
  );

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Operations &amp; Parameters</h1>
          <p className="text-sm text-text-secondary">
            Master operations (`OperationController`) and dimensional parameters (`ParameterController`).
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Input
            placeholder="Search operations..."
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            className="w-56"
          />
          <Button>New Operation</Button>
        </div>
      </div>

      <div className="grid gap-6 lg:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle>Master Operations</CardTitle>
            <CardDescription>
              {opsQuery.isLoading ? 'Loading operations...' : `${filteredOps.length} operations`}
            </CardDescription>
          </CardHeader>
          <CardContent>
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                  <th className="px-3 py-2">Code</th>
                  <th className="px-3 py-2">Name</th>
                  <th className="px-3 py-2">Default Route</th>
                  <th className="px-3 py-2 text-right">Edit</th>
                </tr>
              </thead>
              <tbody>
                {filteredOps.map((op) => (
                  <tr key={op.code} className="border-b border-border-subtle">
                    <td className="px-3 py-2 font-mono text-xs">{op.code}</td>
                    <td className="px-3 py-2 font-medium">{op.name}</td>
                    <td className="px-3 py-2">
                      <Badge variant={op.defaultRoute === 'VENDOR' ? 'secondary' : 'default'}>
                        {op.defaultRoute}
                      </Badge>
                    </td>
                    <td className="px-3 py-2 text-right">
                      <Button variant="outline" size="sm">Edit</Button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle>Master Parameters</CardTitle>
            <CardDescription>
              {paramsQuery.isLoading ? 'Loading parameters...' : `${(paramsQuery.data ?? []).length} parameters`}
            </CardDescription>
          </CardHeader>
          <CardContent>
            <table className="w-full text-sm">
              <thead>
                <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                  <th className="px-3 py-2">Code</th>
                  <th className="px-3 py-2">Name</th>
                  <th className="px-3 py-2">Unit</th>
                  <th className="px-3 py-2">Type</th>
                </tr>
              </thead>
              <tbody>
                {(paramsQuery.data ?? []).map((p) => (
                  <tr key={p.code} className="border-b border-border-subtle">
                    <td className="px-3 py-2 font-mono text-xs">{p.code}</td>
                    <td className="px-3 py-2 font-medium">{p.name}</td>
                    <td className="px-3 py-2 text-text-secondary">{p.unitSymbol ?? '—'}</td>
                    <td className="px-3 py-2">
                      <Badge variant="outline">{p.dataType}</Badge>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
