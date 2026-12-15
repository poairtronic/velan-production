import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest, unwrapList, type PageResult } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

interface PurchaseOrder {
  id?: string;
  poNumber: string;
  customerName?: string;
  source?: string;
  sizeCardCount?: number;
  dueDate?: string;
  status: string;
}

export function PurchaseOrdersPage(): React.JSX.Element {
  const { data, isLoading } = useQuery({
    queryKey: ['orders', 'purchase-orders'],
    queryFn: () => apiRequest<PurchaseOrder[] | PageResult<PurchaseOrder>>('/api/v1/purchase-orders'),
  });
  const orders = unwrapList(data);

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Purchase Orders</h1>
          <p className="text-sm text-text-secondary">
            Customer production orders (`PurchaseOrderController`).
          </p>
        </div>
        <Button>New Purchase Order</Button>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Active Orders</CardTitle>
          <CardDescription>{isLoading ? 'Loading purchase orders...' : `${orders.length} orders`}</CardDescription>
        </CardHeader>
        <CardContent>
          <table className="w-full text-sm">
            <thead>
              <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                <th className="px-3 py-2">PO Number</th>
                <th className="px-3 py-2">Customer</th>
                <th className="px-3 py-2">Size Cards</th>
                <th className="px-3 py-2">Due Date</th>
                <th className="px-3 py-2">Status</th>
                <th className="px-3 py-2 text-right">Action</th>
              </tr>
            </thead>
            <tbody>
              {orders.map((po) => (
                <tr key={po.poNumber} className="border-b border-border-subtle">
                  <td className="px-3 py-2 font-medium">{po.poNumber}</td>
                  <td className="px-3 py-2">{po.customerName ?? '—'}</td>
                  <td className="px-3 py-2">{po.sizeCardCount ?? 0}</td>
                  <td className="px-3 py-2 text-text-secondary">{po.dueDate ?? '—'}</td>
                  <td className="px-3 py-2">
                    <Badge variant={po.status === 'ACTIVE' ? 'success' : 'secondary'}>{po.status}</Badge>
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
    </div>
  );
}
