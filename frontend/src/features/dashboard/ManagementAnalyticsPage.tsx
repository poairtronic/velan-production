import React, { useCallback, useEffect, useState } from 'react';
import { apiRequest } from '@/lib/api/client';
import { useAuth } from '@/features/iam/AuthContext';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';

interface LookupOption {
  id: string;
  label: string;
}

interface LookupsResponse {
  pos: LookupOption[];
  scs: LookupOption[];
  products: LookupOption[];
  operations: LookupOption[];
  machines: LookupOption[];
  operators: LookupOption[];
  vendors: LookupOption[];
  stages: LookupOption[];
}

interface AnalyticsSummary {
  generatedAt: string;
  scsPacked: number;
  avgCycleDays: number;
  delayedScs: number;
  productsFinalStage: number;
  delays: Array<{ scId: string; scNumber: string; operationName: string; daysOver: number }>;
  waitingHall: Array<{ stageLabel: string; count: number }>;
  opsCompleted: number;
  qcPassRate: number;
  qcRejections: number;
  vendorOpen: number;
  vendorOverdue: number;
}

interface DrillRow {
  scId: string;
  scNumber: string;
  detail: string;
  status: string;
}

export function ManagementAnalyticsPage(): React.JSX.Element {
  const { user } = useAuth();
  const hasAccess = Boolean(
    user?.roles?.includes('ADMIN') || user?.permissions?.includes('ANALYTICS_VIEW'),
  );

  const [lookups, setLookups] = useState<LookupsResponse | null>(null);
  const [preset, setPreset] = useState('last7');
  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');
  const [po, setPo] = useState('');
  const [scId, setScId] = useState('');
  const [productId, setProductId] = useState('');
  const [operationId, setOperationId] = useState('');
  const [machineId, setMachineId] = useState('');
  const [operatorId, setOperatorId] = useState('');
  const [vendorId, setVendorId] = useState('');
  const [stageId, setStageId] = useState('');

  const [data, setData] = useState<AnalyticsSummary | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [drillTarget, setDrillTarget] = useState<string | null>(null);
  const [drillRows, setDrillRows] = useState<DrillRow[]>([]);
  const [drillLoading, setDrillLoading] = useState(false);

  const loadLookups = useCallback(async () => {
    if (!hasAccess) return;
    try {
      const res = await apiRequest<LookupsResponse>('/api/v1/analytics/lookups');
      setLookups(res);
    } catch {
      // keep empty lookups
    }
  }, [hasAccess]);

  const loadSummary = useCallback(async () => {
    if (!hasAccess) {
      setLoading(false);
      return;
    }
    setError(null);
    try {
      const qs = new URLSearchParams();
      if (fromDate) qs.set('fromDate', fromDate);
      if (toDate) qs.set('toDate', toDate);
      if (scId) qs.set('scId', scId);
      const res = await apiRequest<AnalyticsSummary>(`/api/v1/analytics/summary?${qs.toString()}`);
      setData(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load analytics');
    } finally {
      setLoading(false);
    }
  }, [hasAccess, fromDate, toDate, scId]);

  useEffect(() => {
    void loadLookups();
  }, [loadLookups]);

  useEffect(() => {
    void loadSummary();
  }, [loadSummary]);

  const resetFilters = () => {
    setPreset('last7');
    setFromDate('');
    setToDate('');
    setPo('');
    setScId('');
    setProductId('');
    setOperationId('');
    setMachineId('');
    setOperatorId('');
    setVendorId('');
    setStageId('');
  };

  const openDrill = async (target: string) => {
    setDrillTarget(target);
    setDrillLoading(true);
    try {
      const rows = await apiRequest<DrillRow[]>(`/api/v1/analytics/drill/${target}`);
      setDrillRows(rows || []);
    } catch {
      setDrillRows([]);
    } finally {
      setDrillLoading(false);
    }
  };

  const exportDrill = async (target: string) => {
    const rawBase = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080';
    const baseUrl = rawBase.replace(/\/api\/v1\/?$/, '');
    const token = localStorage.getItem('velan_access_token') || sessionStorage.getItem('velan_access_token') || '';
    const res = await fetch(`${baseUrl}/api/v1/analytics/drill/${target}/export`, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
      credentials: 'include',
    });
    if (!res.ok) return;
    const blob = await res.blob();
    const url = window.URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `analytics-${target}.xlsx`;
    document.body.appendChild(a);
    a.click();
    a.remove();
    window.URL.revokeObjectURL(url);
  };

  if (!hasAccess) {
    return (
      <div className="p-6">
        <Card>
          <CardHeader>
            <CardTitle>Access Restricted</CardTitle>
            <CardDescription>You need ANALYTICS_VIEW permission to view Management Analytics.</CardDescription>
          </CardHeader>
        </Card>
      </div>
    );
  }

  return (
    <div className="p-6 space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Management Analytics</h1>
          <p className="text-xs text-text-secondary">
            Last updated: {data?.generatedAt ? new Date(data.generatedAt).toLocaleString() : '-'}
          </p>
        </div>
        <Button variant="outline" size="sm" onClick={() => void loadSummary()}>
          Refresh
        </Button>
      </div>

      <div className="sticky top-0 z-10 bg-white border rounded p-3 flex flex-wrap items-center gap-2 text-xs">
        <select value={preset} onChange={(e) => setPreset(e.target.value)} className="border rounded px-2 py-1">
          <option value="today">Today</option>
          <option value="yesterday">Yesterday</option>
          <option value="last7">Last 7 days</option>
          <option value="week">This week</option>
          <option value="month">This month</option>
          <option value="last30">Last 30 days</option>
          <option value="custom">Custom</option>
        </select>
        {preset === 'custom' && (
          <>
            <input type="date" value={fromDate} onChange={(e) => setFromDate(e.target.value)} className="border rounded px-2 py-1" />
            <input type="date" value={toDate} onChange={(e) => setToDate(e.target.value)} className="border rounded px-2 py-1" />
          </>
        )}
        <select value={po} onChange={(e) => setPo(e.target.value)} className="border rounded px-2 py-1">
          <option value="">All POs</option>
          {(lookups?.pos || []).map((o) => <option key={o.id} value={o.id}>{o.label}</option>)}
        </select>
        <select value={scId} onChange={(e) => setScId(e.target.value)} className="border rounded px-2 py-1">
          <option value="">All SCs</option>
          {(lookups?.scs || []).map((o) => <option key={o.id} value={o.id}>{o.label}</option>)}
        </select>
        <select value={productId} onChange={(e) => setProductId(e.target.value)} className="border rounded px-2 py-1">
          <option value="">All Products</option>
          {(lookups?.products || []).map((o) => <option key={o.id} value={o.id}>{o.label}</option>)}
        </select>
        <select value={operationId} onChange={(e) => setOperationId(e.target.value)} className="border rounded px-2 py-1">
          <option value="">All Operations</option>
          {(lookups?.operations || []).map((o) => <option key={o.id} value={o.id}>{o.label}</option>)}
        </select>
        <select value={machineId} onChange={(e) => setMachineId(e.target.value)} className="border rounded px-2 py-1">
          <option value="">All Machines</option>
          {(lookups?.machines || []).map((o) => <option key={o.id} value={o.id}>{o.label}</option>)}
        </select>
        <select value={operatorId} onChange={(e) => setOperatorId(e.target.value)} className="border rounded px-2 py-1">
          <option value="">All Operators</option>
          {(lookups?.operators || []).map((o) => <option key={o.id} value={o.id}>{o.label}</option>)}
        </select>
        <select value={vendorId} onChange={(e) => setVendorId(e.target.value)} className="border rounded px-2 py-1">
          <option value="">All Vendors</option>
          {(lookups?.vendors || []).map((o) => <option key={o.id} value={o.id}>{o.label}</option>)}
        </select>
        <select value={stageId} onChange={(e) => setStageId(e.target.value)} className="border rounded px-2 py-1">
          <option value="">All Stages</option>
          {(lookups?.stages || []).map((o) => <option key={o.id} value={o.id}>{o.label}</option>)}
        </select>
        <Button size="sm" variant="outline" onClick={resetFilters}>Reset</Button>
      </div>

      {error && (
        <div className="rounded border border-error/30 bg-error/10 p-3 text-xs text-error flex items-center justify-between">
          <span>{error}</span>
          <Button size="sm" variant="outline" onClick={() => void loadSummary()}>Retry</Button>
        </div>
      )}

      {loading && !data ? (
        <div className="p-6 text-sm text-text-secondary">Loading analytics...</div>
      ) : data ? (
        <>
          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            <Card className="cursor-pointer" onClick={() => void openDrill('scs-packed')}>
              <CardHeader className="pb-2">
                <CardDescription>SCs Packed</CardDescription>
                <CardTitle className="text-2xl">{data.scsPacked}</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('cycle-time')}>
              <CardHeader className="pb-2">
                <CardDescription>Avg Cycle Time</CardDescription>
                <CardTitle className="text-2xl">{data.avgCycleDays} days</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('delayed-scs')}>
              <CardHeader className="pb-2">
                <CardDescription>Delayed SCs</CardDescription>
                <CardTitle className="text-2xl text-error">{data.delayedScs}</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('final-stage')}>
              <CardHeader className="pb-2">
                <CardDescription>Products in Final Stage</CardDescription>
                <CardTitle className="text-2xl">{data.productsFinalStage}</CardTitle>
              </CardHeader>
            </Card>
          </div>

          <div className="grid gap-4 lg:grid-cols-2">
            <Card>
              <CardHeader>
                <CardTitle className="text-base">Delays</CardTitle>
              </CardHeader>
              <CardContent>
                {data.delays.length === 0 ? (
                  <div className="text-xs text-text-secondary">No delayed operations.</div>
                ) : (
                  <table className="w-full text-xs">
                    <thead>
                      <tr className="border-b text-left">
                        <th className="py-1.5">SC</th>
                        <th className="py-1.5">Operation</th>
                        <th className="py-1.5">Days Over</th>
                      </tr>
                    </thead>
                    <tbody>
                      {data.delays.map((d) => (
                        <tr key={d.scId} className="border-b">
                          <td className="py-1.5 font-mono">{d.scNumber}</td>
                          <td className="py-1.5">{d.operationName}</td>
                          <td className="py-1.5 text-error font-semibold">{d.daysOver}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                )}
              </CardContent>
            </Card>

            <Card>
              <CardHeader>
                <CardTitle className="text-base">Waiting Hall by Stage</CardTitle>
              </CardHeader>
              <CardContent className="space-y-2">
                {data.waitingHall.length === 0 ? (
                  <div className="text-xs text-text-secondary">No pieces in waiting hall.</div>
                ) : (
                  data.waitingHall.map((s) => (
                    <div key={s.stageLabel} className="flex items-center justify-between text-xs">
                      <span>{s.stageLabel}</span>
                      <span className="font-semibold">{s.count} pcs</span>
                    </div>
                  ))
                )}
              </CardContent>
            </Card>
          </div>

          <div className="grid gap-4 sm:grid-cols-3">
            <Card className="cursor-pointer" onClick={() => void openDrill('throughput')}>
              <CardHeader className="pb-2">
                <CardDescription>Operations Completed (SUGGESTED)</CardDescription>
                <CardTitle className="text-xl">{data.opsCompleted}</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('quality')}>
              <CardHeader className="pb-2">
                <CardDescription>QC Pass Rate / Rejections (SUGGESTED)</CardDescription>
                <CardTitle className="text-xl">{data.qcPassRate}% / {data.qcRejections} failed</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('vendor')}>
              <CardHeader className="pb-2">
                <CardDescription>Vendor DCs Open / Overdue (SUGGESTED)</CardDescription>
                <CardTitle className="text-xl">{data.vendorOpen} / {data.vendorOverdue}</CardTitle>
              </CardHeader>
            </Card>
          </div>
        </>
      ) : null}

      {drillTarget && (
        <div className="fixed inset-y-0 right-0 w-full max-w-2xl bg-white border-l shadow-xl p-6 overflow-y-auto z-50 space-y-4">
          <div className="flex items-center justify-between">
            <h2 className="text-lg font-semibold">Drill-down: {drillTarget}</h2>
            <div className="flex items-center gap-2">
              <Button size="sm" onClick={() => void exportDrill(drillTarget)}>Export Excel</Button>
              <Button size="sm" variant="outline" onClick={() => setDrillTarget(null)}>Close</Button>
            </div>
          </div>
          {drillLoading ? (
            <div className="text-xs text-text-secondary">Loading...</div>
          ) : drillRows.length === 0 ? (
            <div className="text-xs text-text-secondary">No items.</div>
          ) : (
            <table className="w-full text-xs">
              <thead>
                <tr className="border-b text-left">
                  <th className="py-1.5">SC</th>
                  <th className="py-1.5">Detail</th>
                  <th className="py-1.5">Status</th>
                </tr>
              </thead>
              <tbody>
                {drillRows.map((r, idx) => (
                  <tr key={idx} className="border-b">
                    <td className="py-1.5 font-mono">{r.scNumber}</td>
                    <td className="py-1.5">{r.detail}</td>
                    <td className="py-1.5">{r.status}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}
    </div>
  );
}
