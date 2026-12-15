import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest, unwrapList, type PageResult } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

interface SizeCard {
  id?: string;
  scNumber: string;
  poNumber?: string;
  source?: string;
  productName?: string;
  productCount?: number;
  setCount?: number;
  pieceCount?: number;
  materialIssued?: boolean;
  status: string;
}

export function SizeCardsPage(): React.JSX.Element {
  const { data, isLoading } = useQuery({
    queryKey: ['orders', 'size-cards'],
    queryFn: () => apiRequest<SizeCard[] | PageResult<SizeCard>>('/api/v1/size-cards'),
  });
  const sizeCards = unwrapList(data);

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Size Cards, BOM &amp; Material Gate</h1>
          <p className="text-sm text-text-secondary">
            Size Cards (`SizeCardController`), Dynamic Values Excel Import, and RM Material Gate (`MaterialGateController`).
          </p>
        </div>
        <div className="flex gap-2">
          <Button variant="outline">Import Dynamic Values (.xlsx)</Button>
          <Button>New Size Card</Button>
        </div>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Size Cards</CardTitle>
          <CardDescription>
            {isLoading ? 'Loading size cards...' : 'Material gate blocks execution until RM material issue is confirmed.'}
          </CardDescription>
        </CardHeader>
        <CardContent>
          <table className="w-full text-sm">
            <thead>
              <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                <th className="px-3 py-2">SC Number</th>
                <th className="px-3 py-2">PO / Product</th>
                <th className="px-3 py-2">Products / Sets</th>
                <th className="px-3 py-2">Pieces</th>
                <th className="px-3 py-2">Material Gate</th>
                <th className="px-3 py-2">Status</th>
              </tr>
            </thead>
            <tbody>
              {sizeCards.map((sc) => (
                <tr key={sc.id ?? sc.scNumber} className="border-b border-border-subtle">
                  <td className="px-3 py-2 font-medium">{sc.scNumber}</td>
                  <td className="px-3 py-2">{sc.poNumber ?? sc.productName ?? '—'}</td>
                  <td className="px-3 py-2">{sc.productCount ?? sc.setCount ?? 0}</td>
                  <td className="px-3 py-2">{sc.pieceCount ?? 0}</td>
                  <td className="px-3 py-2">
                    <Badge variant={sc.materialIssued ? 'success' : 'destructive'}>
                      {sc.materialIssued ? 'ISSUED' : 'BLOCKED'}
                    </Badge>
                  </td>
                  <td className="px-3 py-2">
                    <Badge variant="secondary">{sc.status}</Badge>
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
