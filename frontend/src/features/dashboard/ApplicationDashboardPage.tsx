import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  getAppDashboard,
  getAppDrill,
  getAppScProgress,
  type AppDashboardResponse,
  type DrillRow,
  type ScProgressRow,
} from '@/lib/api/dashboard';
import { useAuth } from '@/features/iam/AuthContext';
import { PERMISSIONS } from '@/lib/constants/permissions';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';

function formatIst(iso: string | null | undefined): string {
  if (!iso) return '-';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '-';
  const parts = new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Asia/Kolkata',
    day: '2-digit',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }).formatToParts(d);
  const get = (t: string) => parts.find((p) => p.type === t)?.value ?? '';
  return `${get('day')} ${get('month')} ${get('year')}, ${get('hour')}:${get('minute')}`;
}

export function ApplicationDashboardPage(): React.JSX.Element {
  const { user } = useAuth();
  const hasAppView = Boolean(
    user?.roles?.includes('ADMIN') || user?.permissions?.includes(PERMISSIONS.DASHBOARD_APP_VIEW),
  );

  const [data, setData] = useState<AppDashboardResponse | null>(null);
  const [summaryLoading, setSummaryLoading] = useState(true);
  const [summaryError, setSummaryError] = useState<string | null>(null);

  const [scProgress, setScProgress] = useState<ScProgressRow[]>([]);
  const [scPage, setScPage] = useState(0);
  const [scTotal, setScTotal] = useState(0);
  const [scLoading, setScLoading] = useState(true);
  const [scError, setScError] = useState<string | null>(null);

  const [drillKey, setDrillKey] = useState<string | null>(null);
  const [drillRows, setDrillRows] = useState<DrillRow[]>([]);
  const [drillLoading, setDrillLoading] = useState(false);
  const [drillError, setDrillError] = useState<string | null>(null);

  const lastFetchRef = useRef<number>(0);

  const loadSummary = useCallback(async (refresh = false) => {
    if (!hasAppView) return;
    setSummaryError(null);
    try {
      const dash = await getAppDashboard(refresh);
      setData(dash);
      lastFetchRef.current = Date.now();
    } catch (err) {
      setSummaryError(
        err instanceof Error ? `Could not refresh: ${err.message}` : 'Could not refresh (NetworkError)',
      );
    } finally {
      setSummaryLoading(false);
    }
  }, [hasAppView]);

  const loadScProgress = useCallback(async () => {
    if (!hasAppView) return;
    setScError(null);
    try {
      const prog = await getAppScProgress(scPage, 10);
      setScProgress(prog.items || []);
      setScTotal(prog.totalElements || 0);
    } catch (err) {
      setScError(
        err instanceof Error ? `Could not load SC progress: ${err.message}` : 'Could not load SC progress',
      );
    } finally {
      setScLoading(false);
    }
  }, [hasAppView, scPage]);

  const loadDashboard = useCallback(async (refresh = false) => {
    await Promise.all([loadSummary(refresh), loadScProgress()]);
  }, [loadSummary, loadScProgress]);

  useEffect(() => {
    if (!hasAppView) {
      setSummaryLoading(false);
      setScLoading(false);
      return;
    }
    void loadDashboard(false);

    const interval = window.setInterval(() => {
      if (document.visibilityState === 'visible') {
        void loadDashboard(false);
      }
    }, 60_000);

    const onVisibility = () => {
      if (document.visibilityState === 'visible' && Date.now() - lastFetchRef.current > 60_000) {
        void loadDashboard(false);
      }
    };
    document.addEventListener('visibilitychange', onVisibility);

    return () => {
      window.clearInterval(interval);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [hasAppView, loadDashboard]);

  const openDrill = async (key: string) => {
    setDrillKey(key);
    setDrillLoading(true);
    setDrillError(null);
    try {
      const res = await getAppDrill(key, 0, 25);
      setDrillRows(res.items || []);
    } catch (err) {
      setDrillRows([]);
      setDrillError(err instanceof Error ? err.message : 'Failed to load drill-down');
    } finally {
      setDrillLoading(false);
    }
  };

  if (!hasAppView) {
    return (
      <div className="p-6">
        <Card>
          <CardHeader>
            <CardTitle>Personal Dashboard</CardTitle>
            <CardDescription>Your personal dashboard is coming soon.</CardDescription>
          </CardHeader>
        </Card>
      </div>
    );
  }

  return (
    <div className="p-6 space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Production Dashboard</h1>
          <p className="text-xs text-text-secondary">
            Last updated: {formatIst(data?.generatedAt)}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Button variant="outline" size="sm" onClick={() => void loadDashboard(true)}>
            Refresh
          </Button>
          <Link to="/execution/waiting-queue" className="px-3 py-1.5 rounded border bg-white text-xs font-medium">
            Waiting Queue ({data ? data.waitingQueueCount : '-'})
          </Link>
          <Link to="/orders/rm-intake" className="px-3 py-1.5 rounded bg-secondary text-on-secondary text-xs font-medium">
            RM Intake &amp; Attention ({data ? data.rmIntakeAttentionCount : '-'})
          </Link>
        </div>
      </div>

      {summaryError && data && (
        <div className="rounded border border-error/30 bg-error/10 p-2.5 text-xs text-error">
          {summaryError}
        </div>
      )}

      {summaryLoading && !data ? (
        <div className="p-6 text-sm text-text-secondary">Loading dashboard...</div>
      ) : summaryError && !data ? (
        <Card>
          <CardHeader>
            <CardTitle className="text-error">Failed to load dashboard</CardTitle>
            <CardDescription>{summaryError}</CardDescription>
          </CardHeader>
          <CardContent>
            <Button size="sm" onClick={() => void loadSummary(true)}>
              Retry
            </Button>
          </CardContent>
        </Card>
      ) : data ? (
        <>
          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            <Card className="cursor-pointer" onClick={() => void openDrill('overdue-jobs')}>
              <CardHeader className="pb-2">
                <CardDescription>Overdue Jobs</CardDescription>
                <CardTitle className="text-2xl text-error">{data.actToday.overdueJobs}</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('waiting-material')}>
              <CardHeader className="pb-2">
                <CardDescription>Waiting for Material</CardDescription>
                <CardTitle className="text-2xl">{data.actToday.waitingForMaterial}</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('quarantined-pieces')}>
              <CardHeader className="pb-2">
                <CardDescription>Quarantined Pieces</CardDescription>
                <CardTitle className="text-2xl">{data.actToday.quarantinedPieces}</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('overdue-vendor-dcs')}>
              <CardHeader className="pb-2">
                <CardDescription>Overdue Vendor DCs</CardDescription>
                <CardTitle className="text-2xl">{data.actToday.overdueVendorDcs}</CardTitle>
              </CardHeader>
            </Card>
          </div>

          <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            <Card className="cursor-pointer" onClick={() => void openDrill('active-scs')}>
              <CardHeader className="pb-2">
                <CardDescription>Active SCs</CardDescription>
                <CardTitle className="text-xl">{data.cards.activeScs} SCs</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('waiting-material')}>
              <CardHeader className="pb-2">
                <CardDescription>Waiting for Material</CardDescription>
                <CardTitle className="text-xl">{data.cards.waitingMaterialPieces} pcs</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('waiting-hall')}>
              <CardHeader className="pb-2">
                <CardDescription>Waiting Hall</CardDescription>
                <CardTitle className="text-xl">{data.cards.waitingHallCount} pcs</CardTitle>
              </CardHeader>
              <CardContent className="text-xs text-text-secondary">
                {data.cards.topStages.map((s) => `${s.stageLabel}: ${s.count}`).join(' • ') || '-'}
              </CardContent>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('sched-to-submit')}>
              <CardHeader className="pb-2">
                <CardDescription>Sched → Submit (7d)</CardDescription>
                <CardTitle className="text-xl">{data.cards.avgSchedToSubmitHours} hrs</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('qc-pass-rate')}>
              <CardHeader className="pb-2">
                <CardDescription>QC Pass Rate (7d)</CardDescription>
                <CardTitle className="text-xl">{data.cards.qcPassRate}%</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('vendor-ops')}>
              <CardHeader className="pb-2">
                <CardDescription>Vendor DCs Open</CardDescription>
                <CardTitle className="text-xl">{data.cards.vendorAtVendor} DCs</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('final-stage-packed')}>
              <CardHeader className="pb-2">
                <CardDescription>Packed Today</CardDescription>
                <CardTitle className="text-xl">{data.cards.packedToday} SCs</CardTitle>
              </CardHeader>
            </Card>
            <Card className="cursor-pointer" onClick={() => void openDrill('delivered')}>
              <CardHeader className="pb-2">
                <CardDescription>Delivered</CardDescription>
                <CardTitle className="text-xl">{data.cards.deliveredToday} today / {data.cards.deliveredTotal} total</CardTitle>
              </CardHeader>
            </Card>
          </div>

          <Card>
            <CardHeader>
              <CardTitle>SC Live Progress</CardTitle>
              <CardDescription>{scTotal} active SCs</CardDescription>
            </CardHeader>
            <CardContent className="overflow-x-auto">
              {scLoading && scProgress.length === 0 ? (
                <div className="text-xs text-text-secondary">Loading SC progress...</div>
              ) : scError && scProgress.length === 0 ? (
                <div className="space-y-2">
                  <div className="text-xs text-error">{scError}</div>
                  <Button size="sm" variant="outline" onClick={() => void loadScProgress()}>
                    Retry SC Progress
                  </Button>
                </div>
              ) : scProgress.length === 0 ? (
                <div className="text-xs text-text-secondary">No active SCs.</div>
              ) : (
                <table className="w-full text-xs">
                  <thead>
                    <tr className="border-b bg-surface-dim text-left">
                      <th className="px-3 py-2">SC No</th>
                      <th className="px-3 py-2">Customer</th>
                      <th className="px-3 py-2">PO</th>
                      <th className="px-3 py-2">Progress</th>
                      <th className="px-3 py-2">Status</th>
                    </tr>
                  </thead>
                  <tbody>
                    {scProgress.map((row) => (
                      <tr key={row.scId} className="border-b">
                        <td className="px-3 py-2 font-mono font-semibold">
                          <Link to={`/orders/size-cards/details?scId=${row.scId}`} className="text-indigo-600 hover:underline">
                            {row.scNumber}
                          </Link>
                        </td>
                        <td className="px-3 py-2">{row.customerName || '-'}</td>
                        <td className="px-3 py-2 font-mono">{row.poNumber || '-'}</td>
                        <td className="px-3 py-2">
                          {row.completedPieces} / {row.totalPieces} ({row.progressPercent}%)
                        </td>
                        <td className="px-3 py-2">
                          {row.delayed && <Badge variant="destructive">Delayed</Badge>}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              )}
              {scTotal > 10 && (
                <div className="mt-3 flex gap-2">
                  <Button size="sm" variant="outline" disabled={scPage <= 0} onClick={() => setScPage((p) => p - 1)}>
                    Prev
                  </Button>
                  <Button size="sm" variant="outline" disabled={(scPage + 1) * 10 >= scTotal} onClick={() => setScPage((p) => p + 1)}>
                    Next
                  </Button>
                </div>
              )}
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <CardTitle>Pipeline</CardTitle>
            </CardHeader>
            <CardContent className="flex flex-wrap gap-6 text-sm">
              <div>In Production: <strong>{data.pipeline.inProductionScs}</strong> SCs</div>
              <div>Packed Today: <strong>{data.pipeline.packedScs}</strong> SCs</div>
              <div>Delivered Total: <strong>{data.pipeline.deliveredScs}</strong> SCs</div>
            </CardContent>
          </Card>
        </>
      ) : null}

      {drillKey && (
        <div className="fixed inset-y-0 right-0 w-full max-w-2xl bg-white border-l shadow-xl p-6 overflow-y-auto z-50 space-y-4">
          <div className="flex items-center justify-between">
            <h2 className="text-lg font-semibold">Drill-down: {drillKey}</h2>
            <Button size="sm" variant="outline" onClick={() => setDrillKey(null)}>
              Close
            </Button>
          </div>
          {drillLoading ? (
            <div className="text-xs text-text-secondary">Loading...</div>
          ) : drillError ? (
            <div className="space-y-2">
              <div className="text-xs text-error">{drillError}</div>
              <Button size="sm" variant="outline" onClick={() => void openDrill(drillKey)}>
                Retry
              </Button>
            </div>
          ) : drillRows.length === 0 ? (
            <div className="text-xs text-text-secondary">No items.</div>
          ) : (
            <table className="w-full text-xs">
              <thead>
                <tr className="border-b text-left">
                  <th className="px-2 py-1.5">SC</th>
                  <th className="px-2 py-1.5">Product</th>
                  <th className="px-2 py-1.5">Piece</th>
                  <th className="px-2 py-1.5">Operation</th>
                  <th className="px-2 py-1.5">Since</th>
                  <th className="px-2 py-1.5">Detail</th>
                </tr>
              </thead>
              <tbody>
                {drillRows.map((r, idx) => (
                  <tr key={idx} className="border-b">
                    <td className="px-2 py-1.5 font-mono">
                      <Link to={`/orders/size-cards/details?scId=${r.scId}`} className="text-indigo-600 hover:underline">
                        {r.scNumber}
                      </Link>
                    </td>
                    <td className="px-2 py-1.5">{r.productName}</td>
                    <td className="px-2 py-1.5 font-mono">{r.pieceSerial}</td>
                    <td className="px-2 py-1.5">{r.operationLabel}</td>
                    <td className="px-2 py-1.5">{formatIst(r.sinceAt)}</td>
                    <td className="px-2 py-1.5">{r.detail}</td>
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
