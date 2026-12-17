import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  getPersonalDashboard,
  getPersonalQcFailedDrill,
  type PersonalDashboardResponse,
  type QcFailedDrillRow,
} from '@/lib/api/dashboard';
import { useAuth } from '@/features/iam/AuthContext';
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

export function PersonalDashboardPage(): React.JSX.Element {
  const { user } = useAuth();
  const [data, setData] = useState<PersonalDashboardResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [drillOpen, setDrillOpen] = useState(false);
  const [drillRows, setDrillRows] = useState<QcFailedDrillRow[]>([]);
  const [drillLoading, setDrillLoading] = useState(false);
  const [drillError, setDrillError] = useState<string | null>(null);

  const lastFetchRef = useRef<number>(0);

  const loadPersonal = useCallback(async () => {
    setError(null);
    try {
      const res = await getPersonalDashboard();
      setData(res);
      lastFetchRef.current = Date.now();
    } catch (err) {
      setError(err instanceof Error ? `Could not refresh: ${err.message}` : 'Could not refresh (NetworkError)');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadPersonal();
    const interval = window.setInterval(() => {
      if (document.visibilityState === 'visible') {
        void loadPersonal();
      }
    }, 60_000);
    const onVisibility = () => {
      if (document.visibilityState === 'visible' && Date.now() - lastFetchRef.current > 60_000) {
        void loadPersonal();
      }
    };
    document.addEventListener('visibilitychange', onVisibility);
    return () => {
      window.clearInterval(interval);
      document.removeEventListener('visibilitychange', onVisibility);
    };
  }, [loadPersonal]);

  const openQcFailedDrill = async () => {
    setDrillOpen(true);
    setDrillLoading(true);
    setDrillError(null);
    try {
      const res = await getPersonalQcFailedDrill(0, 25);
      setDrillRows(res.items || []);
    } catch (err) {
      setDrillRows([]);
      setDrillError(err instanceof Error ? err.message : 'Failed to load QC-failed pieces');
    } finally {
      setDrillLoading(false);
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold">Personal Dashboard</h1>
          <p className="text-xs text-text-secondary">
            Roles: {(user?.roles || []).join(', ') || '-'} • Last updated: {formatIst(data?.generatedAt)}
          </p>
        </div>
        <Button variant="outline" size="sm" onClick={() => void loadPersonal()}>
          Refresh
        </Button>
      </div>

      {error && data && (
        <div className="rounded border border-error/30 bg-error/10 p-2.5 text-xs text-error">{error}</div>
      )}

      {loading && !data ? (
        <div className="p-6 text-sm text-text-secondary">Loading personal dashboard...</div>
      ) : error && !data ? (
        <Card>
          <CardHeader>
            <CardTitle className="text-error">Failed to load personal dashboard</CardTitle>
            <CardDescription>{error}</CardDescription>
          </CardHeader>
          <CardContent>
            <Button size="sm" onClick={() => void loadPersonal()}>
              Retry
            </Button>
          </CardContent>
        </Card>
      ) : data ? (
        <>
          {data.adminOnly && (
            <Card>
              <CardHeader>
                <CardTitle>Admin Account</CardTitle>
                <CardDescription>
                  Admin has no personal production metrics. Use the{' '}
                  <Link to="/" className="text-indigo-600 hover:underline">
                    Application Dashboard
                  </Link>
                  .
                </CardDescription>
              </CardHeader>
            </Card>
          )}

          {data.operator && (
            <div className="space-y-2">
              <h2 className="text-sm font-semibold text-slate-700">Operator</h2>
              <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-5">
                <Card>
                  <CardHeader className="pb-2">
                    <CardDescription>Ops Completed (Today)</CardDescription>
                    <CardTitle className="text-xl">{data.operator.opsCompletedToday}</CardTitle>
                  </CardHeader>
                </Card>
                <Card>
                  <CardHeader className="pb-2">
                    <CardDescription>Ops Completed (Week)</CardDescription>
                    <CardTitle className="text-xl">{data.operator.opsCompletedWeek}</CardTitle>
                  </CardHeader>
                </Card>
                <Card>
                  <CardHeader className="pb-2">
                    <CardDescription>Ops Completed (Month)</CardDescription>
                    <CardTitle className="text-xl">{data.operator.opsCompletedMonth}</CardTitle>
                  </CardHeader>
                </Card>
                <Card>
                  <CardHeader className="pb-2">
                    <CardDescription>Pieces Submitted (Today)</CardDescription>
                    <CardTitle className="text-xl">{data.operator.piecesSubmitted}</CardTitle>
                  </CardHeader>
                </Card>
                <Card className="cursor-pointer" onClick={() => void openQcFailedDrill()}>
                  <CardHeader className="pb-2">
                    <CardDescription>QC-Failed After Op (Today)</CardDescription>
                    <CardTitle className="text-xl text-error">{data.operator.piecesQcFailed}</CardTitle>
                  </CardHeader>
                </Card>
              </div>
            </div>
          )}

          {data.qc && (
            <div className="space-y-2">
              <h2 className="text-sm font-semibold text-slate-700">QC Inspector</h2>
              <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
                <Card>
                  <CardHeader className="pb-2">
                    <CardDescription>Inspections Done (Today)</CardDescription>
                    <CardTitle className="text-xl">{data.qc.inspectionsDone} inspections</CardTitle>
                  </CardHeader>
                </Card>
                <Card>
                  <CardHeader className="pb-2">
                    <CardDescription>Passed</CardDescription>
                    <CardTitle className="text-xl">{data.qc.passed} inspections</CardTitle>
                  </CardHeader>
                </Card>
                <Card>
                  <CardHeader className="pb-2">
                    <CardDescription>Failed</CardDescription>
                    <CardTitle className="text-xl text-error">{data.qc.failed} inspections</CardTitle>
                  </CardHeader>
                </Card>
                <Card>
                  <CardHeader className="pb-2">
                    <CardDescription>Reject Rate</CardDescription>
                    <CardTitle className="text-xl">{data.qc.rejectRate}%</CardTitle>
                  </CardHeader>
                </Card>
              </div>
            </div>
          )}

          {data.pm && (
            <div className="space-y-2">
              <h2 className="text-sm font-semibold text-slate-700">Production Manager</h2>
              <div className="grid gap-4 sm:grid-cols-2">
                <Card>
                  <CardHeader className="pb-2">
                    <CardDescription>SCs Handled</CardDescription>
                    <CardTitle className="text-xl">{data.pm.scsHandled}</CardTitle>
                  </CardHeader>
                </Card>
                <Card>
                  <CardHeader className="pb-2">
                    <CardDescription>Dispositions Decided</CardDescription>
                    <CardTitle className="text-xl">{data.pm.dispositionsDecided}</CardTitle>
                  </CardHeader>
                </Card>
              </div>
            </div>
          )}

          {data.designer && (
            <div className="space-y-2">
              <h2 className="text-sm font-semibold text-slate-700">Designer</h2>
              <div className="grid gap-4 sm:grid-cols-2">
                <Card>
                  <CardHeader className="pb-2">
                    <CardDescription>Templates Created</CardDescription>
                    <CardTitle className="text-xl">{data.designer.templatesCreated}</CardTitle>
                  </CardHeader>
                </Card>
                <Card>
                  <CardHeader className="pb-2">
                    <CardDescription>Drawings Uploaded</CardDescription>
                    <CardTitle className="text-xl">{data.designer.drawingsUploaded}</CardTitle>
                  </CardHeader>
                </Card>
              </div>
            </div>
          )}
        </>
      ) : null}

      {drillOpen && (
        <div className="fixed inset-y-0 right-0 w-full max-w-2xl bg-white border-l shadow-xl p-6 overflow-y-auto z-50 space-y-4">
          <div className="flex items-center justify-between">
            <h2 className="text-lg font-semibold">QC-Failed Pieces After Your Operation</h2>
            <Button size="sm" variant="outline" onClick={() => setDrillOpen(false)}>
              Close
            </Button>
          </div>
          {drillLoading ? (
            <div className="text-xs text-text-secondary">Loading...</div>
          ) : drillError ? (
            <div className="space-y-2">
              <div className="text-xs text-error">{drillError}</div>
              <Button size="sm" variant="outline" onClick={() => void openQcFailedDrill()}>
                Retry
              </Button>
            </div>
          ) : drillRows.length === 0 ? (
            <div className="text-xs text-text-secondary">No QC-failed pieces today.</div>
          ) : (
            <table className="w-full text-xs">
              <thead>
                <tr className="border-b text-left">
                  <th className="px-2 py-1.5">SC</th>
                  <th className="px-2 py-1.5">Piece</th>
                  <th className="px-2 py-1.5">Operation</th>
                  <th className="px-2 py-1.5">Inspected At</th>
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
                    <td className="px-2 py-1.5 font-mono">{r.pieceSerial}</td>
                    <td className="px-2 py-1.5">{r.operationName}</td>
                    <td className="px-2 py-1.5">{formatIst(r.inspectedAt)}</td>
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
