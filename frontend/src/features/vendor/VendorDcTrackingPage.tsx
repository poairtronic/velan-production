import React from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiRequest } from '@/lib/api/client';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

interface VendorDcItem {
  dcNumber: string;
  vendorName?: string;
  batchNo?: string;
  rmStatus?: string;
  rmReceived?: number;
  awaitingTag?: number;
}

export function VendorDcTrackingPage(): React.JSX.Element {
  const { data: dcs = [], isLoading } = useQuery({
    queryKey: ['vendor', 'dcs'],
    queryFn: () => apiRequest<VendorDcItem[]>('/api/v1/vendor-dcs'),
  });

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Vendors &amp; DC Tracking</h1>
          <p className="text-sm text-text-secondary">
            Vendor DC tracking (`VendorDcController`), Phase 52.4 DC matching &amp; quantity blocking, and PM/Admin attention actions.
          </p>
        </div>
        <Button variant="outline">Manual Vendor DC</Button>
      </div>

      <Card>
        <CardHeader>
          <CardTitle>Vendor Delivery Challans</CardTitle>
          <CardDescription>
            {isLoading ? 'Loading vendor DCs...' : 'Surfaces rmStatus, rmReceived, awaitingTag, and batchNo from RM & manual DCs.'}
          </CardDescription>
        </CardHeader>
        <CardContent>
          <table className="w-full text-sm">
            <thead>
              <tr className="border-b border-border bg-surface-dim text-left text-xs font-medium text-text-secondary">
                <th className="px-3 py-2">DC Number</th>
                <th className="px-3 py-2">Vendor</th>
                <th className="px-3 py-2">Batch No</th>
                <th className="px-3 py-2">RM Status</th>
                <th className="px-3 py-2">RM Received</th>
                <th className="px-3 py-2">Awaiting Tag</th>
                <th className="px-3 py-2 text-right">Actions</th>
              </tr>
            </thead>
            <tbody>
              {dcs.map((dc) => (
                <tr key={dc.dcNumber} className="border-b border-border-subtle">
                  <td className="px-3 py-2 font-medium">{dc.dcNumber}</td>
                  <td className="px-3 py-2">{dc.vendorName ?? '—'}</td>
                  <td className="px-3 py-2 font-mono text-xs">{dc.batchNo ?? '—'}</td>
                  <td className="px-3 py-2">
                    <Badge variant="secondary">{dc.rmStatus ?? '—'}</Badge>
                  </td>
                  <td className="px-3 py-2">{dc.rmReceived ?? 0}</td>
                  <td className="px-3 py-2">{dc.awaitingTag ?? 0}</td>
                  <td className="px-3 py-2 text-right">
                    <Button size="sm" variant="outline">Tag Pieces</Button>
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
