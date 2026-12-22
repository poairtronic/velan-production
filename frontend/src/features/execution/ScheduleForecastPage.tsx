import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { executionApi } from '@/lib/api/types/execution';
import {
  getDelaySummary,
  getDelayedOperations,
  getDelayedScs,
  type DelaySummary,
  type PieceOpDelayRow,
  type ScDelayRow,
} from '@/lib/api/planning';
import { useAuth } from '@/features/iam/AuthContext';
import { PERMISSIONS } from '@/lib/constants/permissions';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';

type TabKey = 'schedule' | 'delayed' | 'forecast' | 'capacity';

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

export function ScheduleForecastPage() {
  const { user } = useAuth();
  const canView = Boolean(
    user?.roles?.includes('ADMIN') || user?.permissions?.includes(PERMISSIONS.PLANNING_VIEW),
  );

  const [tab, setTab] = useState<TabKey>('schedule');
  const [date, setDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [dailyCap, setDailyCap] = useState(50);
  const [lastUpdated, setLastUpdated] = useState<string | null>(null);

  const [schedule, setSchedule] = useState<Array<{ date: string; productCount: number; scheduledPieces: number; completedPieces: number; pendingPieces: number }>>([]);
  const [forecast, setForecast] = useState<Array<{ scId: string; scNumber: string; productName?: string; remainingOps: number; estimatedDays: number; forecastCompletionDate: string; basis?: string; delayed?: boolean }>>([]);
  const [forecastScFilter, setForecastScFilter] = useState('');
  const [forecastProductFilter, setForecastProductFilter] = useState('');
  const [capacity, setCapacity] = useState<Array<{ operatorName: string; scheduledPieces: number; dailyCapacityPieces: number; overCapacity: boolean }>>([]);

  const [delaySummary, setDelaySummary] = useState<DelaySummary | null>(null);
  const [delayedScs, setDelayedScs] = useState<ScDelayRow[]>([]);
  const [delayStatus, setDelayStatus] = useState<'OPEN' | 'COMPLETED_LATE'>('OPEN');
  const [delayScFilter, setDelayScFilter] = useState('');
  const [delayProductFilter, setDelayProductFilter] = useState('');
  const [delayOpFilter, setDelayOpFilter] = useState('');
  const [delayOperatorFilter, setDelayOperatorFilter] = useState('');
  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');
  const [expandedScId, setExpandedScId] = useState<string | null>(null);
  const [expandedOps, setExpandedOps] = useState<PieceOpDelayRow[]>([]);
  const [opsPage, setOpsPage] = useState(0);
  const [opsTotal, setOpsTotal] = useState(0);

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadAll = async () => {
    if (!canView) return;
    setLoading(true);
    setError(null);
    try {
      const [s, f, c, sum, scs] = await Promise.all([
        executionApi.getPlanningSchedule(fromDate || undefined, toDate || undefined),
        executionApi.getPlanningForecast(dailyCap),
        executionApi.getPlanningCapacity(date, dailyCap),
        getDelaySummary(),
        getDelayedScs({
          status: delayStatus,
          ...(fromDate ? { fromDate } : {}),
          ...(toDate ? { toDate } : {}),
        }),
      ]);
      setSchedule(s || []);
      setForecast(f || []);
      setCapacity(c || []);
      setDelaySummary(sum);
      setDelayedScs(scs || []);
      setLastUpdated(new Date().toISOString());
    } catch (err) {
      setError(err instanceof Error ? err.message : 'NetworkError: Failed to load planning data');
    } finally {
      setLoading(false);
    }
  };

  const loadExpandedOps = async (scId: string, pageNum: number) => {
    try {
      const res = await getDelayedOperations({ scId, status: delayStatus, page: pageNum, size: 25 });
      setExpandedOps(res.items || []);
      setOpsPage(res.page);
      setOpsTotal(res.totalElements);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load delayed operations');
    }
  };

  useEffect(() => {
    void loadAll();
  }, [date, dailyCap, delayStatus, fromDate, toDate, canView]);

  if (!canView) {
    return (
      <div className="p-6">
        <div className="rounded border border-border bg-white p-6">
          <h1 className="text-lg font-semibold">403 — Access Denied</h1>
          <p className="text-sm text-text-secondary">You need PLANNING_VIEW to access Schedule &amp; Forecast.</p>
        </div>
      </div>
    );
  }

  return (
    <div className="p-6 space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Schedule &amp; Forecast</h1>
          <p className="text-sm text-slate-500">
            Last updated: {formatIst(lastUpdated)}
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Button variant="outline" onClick={() => void loadAll()}>
            Refresh
          </Button>
          <Link to="/execution/waiting-queue" className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
            Go to Waiting Hall
          </Link>
        </div>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}

      <div className="flex gap-2 border-b border-slate-200 pb-2">
        {(['schedule', 'delayed', 'forecast', 'capacity'] as TabKey[]).map((t) => (
          <Button
            key={t}
            variant={tab === t ? 'default' : 'outline'}
            size="sm"
            onClick={() => setTab(t)}
          >
            {t.charAt(0).toUpperCase() + t.slice(1)}
          </Button>
        ))}
      </div>

      {loading ? (
        <div className="p-6 text-sm text-slate-500">Loading schedule, delays &amp; forecast...</div>
      ) : tab === 'delayed' ? (
        <div className="space-y-4">
          <div className="flex flex-wrap gap-3">
            <div className="rounded border bg-white px-4 py-2 text-sm">
              Delayed SCs: <strong>{delaySummary?.delayedScCount ?? 0}</strong>
            </div>
            <div className="rounded border bg-white px-4 py-2 text-sm">
              Delayed operations: <strong>{delaySummary?.delayedPieceOperationCount ?? 0}</strong>
            </div>
            <Link to="/engineering/operations" className="rounded border bg-white px-4 py-2 text-sm text-indigo-600 hover:underline">
              Operations without target days: <strong>{delaySummary?.operationsWithoutTargetDays ?? 0}</strong>
            </Link>
          </div>

          <div className="flex flex-wrap items-center gap-3 bg-white p-3 rounded border">
            <select
              value={delayStatus}
              onChange={(e) => setDelayStatus(e.target.value as 'OPEN' | 'COMPLETED_LATE')}
              className="border rounded px-2 py-1.5 text-sm"
            >
              <option value="OPEN">Open delayed</option>
              <option value="COMPLETED_LATE">Completed late</option>
            </select>
            <input type="date" value={fromDate} onChange={(e) => setFromDate(e.target.value)} className="border rounded px-2 py-1.5 text-sm" />
            <input type="date" value={toDate} onChange={(e) => setToDate(e.target.value)} className="border rounded px-2 py-1.5 text-sm" />
            <select value={delayScFilter} onChange={(e) => setDelayScFilter(e.target.value)} className="border rounded px-2 py-1.5 text-sm">
              <option value="">All SCs</option>
              {Array.from(new Set(delayedScs.map((s) => s.scNumber))).map((sc) => (
                <option key={sc} value={sc}>{sc}</option>
              ))}
            </select>
            <select value={delayProductFilter} onChange={(e) => setDelayProductFilter(e.target.value)} className="border rounded px-2 py-1.5 text-sm">
              <option value="">All Products</option>
              {Array.from(new Set(expandedOps.map((o) => o.productName).filter(Boolean))).map((p) => (
                <option key={p} value={p}>{p}</option>
              ))}
            </select>
            <select value={delayOpFilter} onChange={(e) => setDelayOpFilter(e.target.value)} className="border rounded px-2 py-1.5 text-sm">
              <option value="">All Operations</option>
              {Array.from(new Set(delayedScs.map((s) => s.worstOperationName).filter(Boolean))).map((op) => (
                <option key={op} value={op}>{op}</option>
              ))}
            </select>
            <select value={delayOperatorFilter} onChange={(e) => setDelayOperatorFilter(e.target.value)} className="border rounded px-2 py-1.5 text-sm">
              <option value="">All Operators</option>
              {Array.from(new Set(expandedOps.map((o) => o.operatorName).filter(Boolean))).map((op) => (
                <option key={op} value={op}>{op}</option>
              ))}
            </select>
          </div>

          {delayedScs.length === 0 ? (
            <div className="p-6 bg-white rounded border text-sm text-slate-500">No delayed operations.</div>
          ) : (
            <div className="bg-white rounded border overflow-x-auto">
              <table className="w-full text-xs">
                <thead>
                  <tr className="border-b bg-slate-50 text-left">
                    <th className="px-3 py-2">SC No</th>
                    <th className="px-3 py-2">Customer</th>
                    <th className="px-3 py-2">PO No</th>
                    <th className="px-3 py-2">Delayed ops</th>
                    <th className="px-3 py-2">Worst operation</th>
                    <th className="px-3 py-2">Max days over</th>
                    <th className="px-3 py-2">Oldest waiting since</th>
                    <th className="px-3 py-2 text-right">Action</th>
                  </tr>
                </thead>
                <tbody>
                  {delayedScs
                    .filter((sc) => (!delayScFilter || sc.scNumber === delayScFilter) && (!delayOpFilter || sc.worstOperationName === delayOpFilter))
                    .map((sc) => (
                    <tr
                      key={sc.scId}
                      className="border-b hover:bg-slate-50 cursor-pointer"
                      onClick={() => {
                        if (expandedScId === sc.scId) {
                          setExpandedScId(null);
                        } else {
                          setExpandedScId(sc.scId);
                          void loadExpandedOps(sc.scId, 0);
                        }
                      }}
                    >
                      <td className="px-3 py-2 font-mono font-semibold">{sc.scNumber}</td>
                      <td className="px-3 py-2">{sc.customerName || '-'}</td>
                      <td className="px-3 py-2 font-mono">{sc.poNumber || '-'}</td>
                      <td className="px-3 py-2">{sc.delayedOperationsCount}</td>
                      <td className="px-3 py-2">{sc.worstOperationName}</td>
                      <td className="px-3 py-2">
                        <Badge variant="destructive">{sc.maxDaysOver}d</Badge>
                      </td>
                      <td className="px-3 py-2">{formatIst(sc.oldestWaitingSince)}</td>
                      <td className="px-3 py-2 text-right" onClick={(e) => e.stopPropagation()}>
                        <Link to={`/orders/size-cards/details?scId=${sc.scId}`} className="text-indigo-600 hover:underline">
                          Open SC
                        </Link>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>

              {expandedScId && (
                <div className="p-4 border-t bg-slate-50 space-y-2">
                  <div className="text-xs font-semibold">Piece Operations ({opsTotal})</div>
                  <table className="w-full text-xs bg-white rounded border">
                    <thead>
                      <tr className="border-b text-left">
                        <th className="px-2 py-1.5">Product</th>
                        <th className="px-2 py-1.5">Piece no</th>
                        <th className="px-2 py-1.5">Operation</th>
                        <th className="px-2 py-1.5">Route</th>
                        <th className="px-2 py-1.5">Waiting since</th>
                        <th className="px-2 py-1.5">Assigned to</th>
                        <th className="px-2 py-1.5">Assigned at</th>
                        <th className="px-2 py-1.5">Completed at</th>
                        <th className="px-2 py-1.5">Target days</th>
                        <th className="px-2 py-1.5">Days over</th>
                      </tr>
                    </thead>
                    <tbody>
                      {expandedOps.map((op) => (
                        <tr key={op.pieceId + op.operationId} className="border-b">
                          <td className="px-2 py-1.5">{op.productName}</td>
                          <td className="px-2 py-1.5 font-mono">{op.serialNumber}</td>
                          <td className="px-2 py-1.5">{op.operationName}</td>
                          <td className="px-2 py-1.5">{op.routeType === 'VENDOR' ? 'Vendor' : 'In-house'}</td>
                          <td className="px-2 py-1.5">{formatIst(op.waitingRoomEnteredAt)}</td>
                          <td className="px-2 py-1.5">{op.operatorName || '-'}</td>
                          <td className="px-2 py-1.5">{formatIst(op.scheduledAt)}</td>
                          <td className="px-2 py-1.5">{formatIst(op.completedAt)}</td>
                          <td className="px-2 py-1.5">{op.targetDays ?? '-'}</td>
                          <td className="px-2 py-1.5">
                            <Badge variant={delayStatus === 'OPEN' ? 'destructive' : 'secondary'}>
                              {op.daysOver}d
                            </Badge>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                  {opsTotal > 25 && (
                    <div className="flex gap-2 text-xs">
                      <Button size="sm" variant="outline" disabled={opsPage <= 0} onClick={() => void loadExpandedOps(expandedScId, opsPage - 1)}>
                        Prev
                      </Button>
                      <Button size="sm" variant="outline" disabled={(opsPage + 1) * 25 >= opsTotal} onClick={() => void loadExpandedOps(expandedScId, opsPage + 1)}>
                        Next
                      </Button>
                    </div>
                  )}
                </div>
              )}
            </div>
          )}
        </div>
      ) : tab === 'forecast' ? (
        <div className="bg-white rounded border p-4 space-y-3">
          <div className="flex flex-wrap gap-2">
            <select
              value={forecastScFilter}
              onChange={(e) => setForecastScFilter(e.target.value)}
              className="border rounded px-2 py-1 text-xs"
            >
              <option value="">All SCs</option>
              {Array.from(new Set(forecast.map((f) => f.scNumber))).map((sc) => (
                <option key={sc} value={sc}>{sc}</option>
              ))}
            </select>
            <select
              value={forecastProductFilter}
              onChange={(e) => setForecastProductFilter(e.target.value)}
              className="border rounded px-2 py-1 text-xs"
            >
              <option value="">All Products</option>
              {Array.from(new Set(forecast.map((f) => f.productName || '-'))).map((prod) => (
                <option key={prod} value={prod}>{prod}</option>
              ))}
            </select>
          </div>
          {forecast.length === 0 ? (
            <div className="text-sm text-slate-500">No active SCs in forecast.</div>
          ) : (
            <table className="w-full text-xs">
              <thead>
                <tr className="border-b text-left">
                  <th className="px-3 py-2">SC</th>
                  <th className="px-3 py-2">Product</th>
                  <th className="px-3 py-2">Remaining operations</th>
                  <th className="px-3 py-2">Estimated days</th>
                  <th className="px-3 py-2">Forecast completion date</th>
                  <th className="px-3 py-2">Basis</th>
                  <th className="px-3 py-2">Delayed</th>
                </tr>
              </thead>
              <tbody>
                {forecast
                  .filter((f) => (!forecastScFilter || f.scNumber === forecastScFilter) && (!forecastProductFilter || (f.productName || '-') === forecastProductFilter))
                  .map((f, idx) => (
                  <tr key={`${f.scId}-${idx}`} className="border-b">
                    <td className="px-3 py-2 font-mono font-semibold">{f.scNumber}</td>
                    <td className="px-3 py-2">{f.productName || '-'}</td>
                    <td className="px-3 py-2">{f.remainingOps}</td>
                    <td className="px-3 py-2">{f.estimatedDays}</td>
                    <td className="px-3 py-2">{f.forecastCompletionDate}</td>
                    <td className="px-3 py-2 font-mono">{f.basis || 'TARGET_DAYS'}</td>
                    <td className="px-3 py-2">
                      {f.delayed ? <span className="rounded bg-red-100 px-2 py-0.5 text-red-700 font-medium">Delayed</span> : <span className="text-slate-400">On Track</span>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      ) : tab === 'capacity' ? (
        <div className="bg-white rounded border p-4 space-y-2">
          <div className="flex items-center gap-3 pb-2">
            <input type="date" value={date} onChange={(e) => setDate(e.target.value)} className="border rounded px-2 py-1 text-sm" />
            <label className="text-xs">Daily Capacity:</label>
            <input type="number" min={1} value={dailyCap} onChange={(e) => setDailyCap(Math.max(1, Number(e.target.value)))} className="border rounded px-2 py-1 text-sm w-20" />
          </div>
          {capacity.length === 0 ? (
            <div className="text-sm text-slate-500">No scheduled capacity load for {date}.</div>
          ) : (
            capacity.map((c, idx) => (
              <div key={idx} className="p-2 border rounded text-xs flex justify-between">
                <span>{c.operatorName}</span>
                <span className={c.overCapacity ? 'text-red-600 font-semibold' : ''}>
                  {c.scheduledPieces} / {c.dailyCapacityPieces} pcs
                </span>
              </div>
            ))
          )}
        </div>
      ) : (
        <div className="bg-white rounded border p-4 space-y-2">
          <div className="flex items-center gap-3 pb-2">
            <input type="date" value={date} onChange={(e) => setDate(e.target.value)} className="border rounded px-2 py-1 text-sm" />
          </div>
          {schedule.length === 0 ? (
            <div className="text-sm text-slate-500">No scheduled jobs for {date}.</div>
          ) : (
            schedule.map((s) => (
              <div key={s.date} className="p-2 border rounded text-xs grid grid-cols-5 gap-2">
                <span className="font-mono font-semibold">{s.date}</span>
                <span>Products: <strong>{s.productCount}</strong></span>
                <span>Scheduled: <strong>{s.scheduledPieces}</strong></span>
                <span>Completed: <strong>{s.completedPieces}</strong></span>
                <span>Pending: <strong>{s.pendingPieces}</strong></span>
              </div>
            ))
          )}
        </div>
      )}
    </div>
  );
}
