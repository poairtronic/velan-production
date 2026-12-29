import React, { useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowRight,
  CalendarDays,
  CalendarRange,
  CheckCircle2,
  ChevronDown,
  ChevronRight,
  ClipboardCheck,
  Clock,
  Download,
  Hourglass,
  LayoutDashboard,
  RefreshCw,
  Truck,
  Users,
} from 'lucide-react';
import { useAuth } from '@/features/iam/AuthContext';
import { PERMISSIONS } from '@/lib/constants/permissions';
import {
  exportRowsToCsv,
  getTrackingAssignedDetails,
  getTrackingDateWise,
  getTrackingFacets,
  getTrackingOperatorWise,
  getTrackingOverview,
  getTrackingVendor,
  getTrackingVendorQc,
  getTrackingWaitingHall,
  getTrackingWeeklyWise,
  type AssignedDetailRow,
  type TrackingFilterParams,
} from '@/lib/api/productionTracking';

type TabKey =
  | 'overview'
  | 'date-wise'
  | 'operator-wise'
  | 'weekly-wise'
  | 'waiting-hall'
  | 'vendor'
  | 'vendor-qc';

type DatePreset = 'TODAY' | '7D' | '14D' | '30D' | 'THIS_MONTH' | 'CUSTOM';

function toIstDateStr(d: Date): string {
  return new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Kolkata',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(d);
}

function presetDates(preset: Exclude<DatePreset, 'CUSTOM'>): { from: string; to: string } {
  const now = new Date();
  const to = toIstDateStr(now);
  if (preset === 'TODAY') return { from: to, to };
  if (preset === '7D') return { from: toIstDateStr(new Date(now.getTime() - 6 * 86_400_000)), to };
  if (preset === '14D') return { from: toIstDateStr(new Date(now.getTime() - 13 * 86_400_000)), to };
  if (preset === '30D') return { from: toIstDateStr(new Date(now.getTime() - 29 * 86_400_000)), to };
  const parts = to.split('-');
  return { from: `${parts[0]}-${parts[1]}-01`, to };
}

function fmtDate(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  return new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Asia/Kolkata',
    day: '2-digit',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }).format(d);
}

function pctBarColor(pct: number): string {
  if (pct >= 80) return 'bg-emerald-500';
  if (pct >= 50) return 'bg-amber-500';
  return 'bg-rose-500';
}

function StatusPill({ status, bucket }: { status: string; bucket?: 'COMPLETED' | 'LEFT_OVER' }): React.JSX.Element {
  const cls =
    bucket === 'COMPLETED'
      ? 'border-emerald-200 bg-emerald-50 text-emerald-700'
      : bucket === 'LEFT_OVER'
        ? status === 'FAILED'
          ? 'border-rose-200 bg-rose-50 text-rose-700'
          : 'border-amber-200 bg-amber-50 text-amber-800'
        : 'border-slate-200 bg-slate-100 text-slate-700';
  return (
    <span className={`inline-flex rounded-full border px-2 py-0.5 text-[10px] font-bold ${cls}`}>
      {status.replace(/_/g, ' ')}
    </span>
  );
}

function DrillDownPanel({
  loading,
  rows,
}: {
  loading: boolean;
  rows: AssignedDetailRow[] | undefined;
}): React.JSX.Element {
  if (loading) {
    return <div className="p-4 text-xs text-slate-500">Loading piece &amp; operation breakdown...</div>;
  }
  if (!rows || rows.length === 0) {
    return <div className="p-4 text-xs text-slate-500">No items found for this selection.</div>;
  }
  return (
    <div className="overflow-x-auto bg-slate-50/80 p-3">
      <div className="mb-2 text-[11px] font-bold uppercase tracking-wider text-slate-500">
        Drill-down Items ({rows.length}{rows.length === 300 ? '+' : ''})
      </div>
      <div className="overflow-hidden rounded-lg border border-slate-200 bg-white">
        <table className="w-full text-left text-xs">
          <thead>
            <tr className="border-b border-slate-200 bg-slate-50 text-[10px] font-bold uppercase text-slate-500">
              <th className="px-3 py-2">SC</th>
              <th className="px-3 py-2">Product</th>
              <th className="px-3 py-2">Piece Serial</th>
              <th className="px-3 py-2">Operation</th>
              <th className="px-3 py-2">Operator</th>
              <th className="px-3 py-2">Date</th>
              <th className="px-3 py-2">Status</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100">
            {rows.map((r) => (
              <tr key={r.pieceOpId} className="hover:bg-slate-50/60">
                <td className="px-3 py-2 font-mono font-semibold text-indigo-700">
                  <Link to={`/orders/size-cards/details?scId=${r.scId}`} className="hover:underline">
                    {r.scNumber}
                  </Link>
                </td>
                <td className="px-3 py-2 text-slate-700">{r.productName}</td>
                <td className="px-3 py-2 font-mono text-slate-800">{r.serialNumber}</td>
                <td className="px-3 py-2 text-slate-800">{r.operationName}</td>
                <td className="px-3 py-2 text-slate-700">{r.operatorName}</td>
                <td className="px-3 py-2 font-mono text-slate-500">{r.workDate}</td>
                <td className="px-3 py-2">
                  <StatusPill status={r.status} bucket={r.bucket} />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
}

export function ScheduleForecastPage(): React.JSX.Element {
  const { user } = useAuth();
  const queryClient = useQueryClient();
  const canView = Boolean(
    user?.roles?.includes('ADMIN') || user?.permissions?.includes(PERMISSIONS.PLANNING_VIEW),
  );

  const initialDates = useMemo(() => presetDates('14D'), []);
  const [tab, setTab] = useState<TabKey>('overview');
  const [preset, setPreset] = useState<DatePreset>('14D');
  const [fromDate, setFromDate] = useState(initialDates.from);
  const [toDate, setToDate] = useState(initialDates.to);
  const [scId, setScId] = useState('');
  const [productId, setProductId] = useState('');
  const [operationId, setOperationId] = useState('');
  const [operatorId, setOperatorId] = useState('');
  const [vendorId, setVendorId] = useState('');

  // Inline drill-down expansion state
  const [expandedKey, setExpandedKey] = useState<string | null>(null);
  const [drillParams, setDrillParams] = useState<{
    workDate?: string | undefined;
    weekStart?: string | undefined;
    drillOperatorId?: string | undefined;
  } | null>(null);

  const filter: TrackingFilterParams = useMemo(
    () => ({
      fromDate: fromDate || undefined,
      toDate: toDate || undefined,
      scId: scId || undefined,
      productId: productId || undefined,
      operationId: operationId || undefined,
      operatorId: operatorId || undefined,
      vendorId: vendorId || undefined,
    }),
    [fromDate, toDate, scId, productId, operationId, operatorId, vendorId],
  );

  const applyPreset = (p: Exclude<DatePreset, 'CUSTOM'>): void => {
    const r = presetDates(p);
    setPreset(p);
    setFromDate(r.from);
    setToDate(r.to);
    setExpandedKey(null);
    setDrillParams(null);
  };

  const clearFilters = (): void => {
    const r = presetDates('14D');
    setPreset('14D');
    setFromDate(r.from);
    setToDate(r.to);
    setScId('');
    setProductId('');
    setOperationId('');
    setOperatorId('');
    setVendorId('');
    setExpandedKey(null);
    setDrillParams(null);
  };

  const facetsQuery = useQuery({
    queryKey: ['tracking', 'facets'],
    queryFn: getTrackingFacets,
    staleTime: 60_000,
    enabled: canView,
  });

  const overviewQuery = useQuery({
    queryKey: ['tracking', 'overview', filter],
    queryFn: () => getTrackingOverview(filter),
    placeholderData: keepPreviousData,
    enabled: canView,
  });

  const dateWiseQuery = useQuery({
    queryKey: ['tracking', 'date-wise', filter],
    queryFn: () => getTrackingDateWise(filter),
    placeholderData: keepPreviousData,
    enabled: canView && tab === 'date-wise',
  });

  const operatorWiseQuery = useQuery({
    queryKey: ['tracking', 'operator-wise', filter],
    queryFn: () => getTrackingOperatorWise(filter),
    placeholderData: keepPreviousData,
    enabled: canView && tab === 'operator-wise',
  });

  const weeklyWiseQuery = useQuery({
    queryKey: ['tracking', 'weekly-wise', filter],
    queryFn: () => getTrackingWeeklyWise(filter),
    placeholderData: keepPreviousData,
    enabled: canView && tab === 'weekly-wise',
  });

  const waitingHallQuery = useQuery({
    queryKey: ['tracking', 'waiting-hall', filter],
    queryFn: () => getTrackingWaitingHall(filter),
    placeholderData: keepPreviousData,
    enabled: canView && tab === 'waiting-hall',
  });

  const vendorQuery = useQuery({
    queryKey: ['tracking', 'vendor', filter],
    queryFn: () => getTrackingVendor(filter),
    placeholderData: keepPreviousData,
    enabled: canView && tab === 'vendor',
  });

  const vendorQcQuery = useQuery({
    queryKey: ['tracking', 'vendor-qc', filter],
    queryFn: () => getTrackingVendorQc(filter),
    placeholderData: keepPreviousData,
    enabled: canView && tab === 'vendor-qc',
  });

  const drillQuery = useQuery({
    queryKey: ['tracking', 'drill', filter, drillParams],
    queryFn: () => getTrackingAssignedDetails({ ...filter, ...(drillParams ?? {}) }),
    enabled: canView && Boolean(expandedKey && drillParams),
  });

  if (!canView) {
    return (
      <div className="p-6">
        <div className="rounded-xl border border-slate-200 bg-white p-6">
          <h1 className="text-lg font-semibold text-slate-900">403 — Access Denied</h1>
          <p className="mt-1 text-sm text-slate-500">
            You need PLANNING_VIEW permission to access Schedule &amp; Production Tracker.
          </p>
        </div>
      </div>
    );
  }

  const toggleExpand = (
    key: string,
    params: {
      workDate?: string | undefined;
      weekStart?: string | undefined;
      drillOperatorId?: string | undefined;
    },
  ): void => {
    if (expandedKey === key) {
      setExpandedKey(null);
      setDrillParams(null);
    } else {
      setExpandedKey(key);
      setDrillParams(params);
    }
  };

  const handleRefresh = async (): Promise<void> => {
    await queryClient.invalidateQueries({ queryKey: ['tracking'] });
  };

  const handleExportCsv = (): void => {
    const stamp = new Date().toISOString().slice(0, 10);
    if (tab === 'overview' && overviewQuery.data) {
      exportRowsToCsv(
        `tracking-overview-${stamp}.csv`,
        ['Operation', 'Assigned Pieces', 'Assigned Ops', 'Completed Ops', 'Left Over Ops', 'Waiting Hall Pieces', 'Waiting Hall Ops', 'Sent to Vendor Qty', 'Vendor QC Pending'],
        overviewQuery.data.operationBreakdown.map((r) => [
          r.operationName, r.assignedPieces, r.assignedOps, r.completedOps, r.leftOverOps,
          r.waitingHallPieces, r.waitingHallOps, r.sentToVendorQty, r.vendorQcPending,
        ]),
      );
    } else if (tab === 'date-wise' && dateWiseQuery.data) {
      exportRowsToCsv(
        `tracking-date-wise-${stamp}.csv`,
        ['Date', 'Operators', 'Assigned Pieces', 'Assigned Ops', 'Completed Pieces', 'Completed Ops', 'Left Over Pieces', 'Left Over Ops', 'Completion %'],
        dateWiseQuery.data.map((r) => [
          r.workDate, r.operatorCount, r.assignedPieces, r.assignedOps, r.completedPieces,
          r.completedOps, r.leftOverPieces, r.leftOverOps, r.completionPct,
        ]),
      );
    } else if (tab === 'operator-wise' && operatorWiseQuery.data) {
      exportRowsToCsv(
        `tracking-operator-wise-${stamp}.csv`,
        ['Operator', 'Department', 'Assigned Pieces', 'Assigned Ops', 'Completed Pieces', 'Completed Ops', 'Left Over Pieces', 'Left Over Ops', 'Completion %'],
        operatorWiseQuery.data.map((r) => [
          r.operatorName, r.departmentName, r.assignedPieces, r.assignedOps, r.completedPieces,
          r.completedOps, r.leftOverPieces, r.leftOverOps, r.completionPct,
        ]),
      );
    } else if (tab === 'weekly-wise' && weeklyWiseQuery.data) {
      exportRowsToCsv(
        `tracking-weekly-wise-${stamp}.csv`,
        ['Week', 'Start', 'End', 'Operators', 'Assigned Pieces', 'Assigned Ops', 'Completed Pieces', 'Completed Ops', 'Left Over Pieces', 'Left Over Ops', 'Completion %'],
        weeklyWiseQuery.data.map((r) => [
          r.label, r.weekStart, r.weekEnd, r.operatorCount, r.assignedPieces, r.assignedOps,
          r.completedPieces, r.completedOps, r.leftOverPieces, r.leftOverOps, r.completionPct,
        ]),
      );
    } else if (tab === 'waiting-hall' && waitingHallQuery.data) {
      exportRowsToCsv(
        `tracking-waiting-hall-${stamp}.csv`,
        ['SC', 'Product', 'Piece Serial', 'Operation', 'Waiting Since', 'Days Waiting'],
        waitingHallQuery.data.map((r) => [
          r.scNumber, r.productName, r.serialNumber, r.operationName, r.waitingSince ?? '', r.daysWaiting,
        ]),
      );
    } else if (tab === 'vendor' && vendorQuery.data) {
      exportRowsToCsv(
        `tracking-vendor-${stamp}.csv`,
        ['SC', 'Product', 'Vendor', 'Operation', 'Status', 'Total Qty', 'Dispatched Unreturned', 'Waiting for DC', 'Returned'],
        vendorQuery.data.map((r) => [
          r.scNumber, r.productName, r.vendorName, r.operationName, r.status, r.totalQty,
          r.dispatchedUnreturnedQty, r.waitingForDcQty, r.returnedQty,
        ]),
      );
    } else if (tab === 'vendor-qc' && vendorQcQuery.data) {
      exportRowsToCsv(
        `tracking-vendor-qc-${stamp}.csv`,
        ['Type', 'SC', 'Product', 'Vendor', 'Operation', 'Serial / Qty', 'Status'],
        [
          ...vendorQcQuery.data.pieceOperations.map((r) => [
            'Piece Op', r.scNumber, r.productName, r.vendorName, r.operationName, r.serialNumber, r.status,
          ]),
          ...vendorQcQuery.data.rmPendingMarks.map((r) => [
            'RM Pending', r.scNumber, r.productName, r.vendorName, r.operationName, r.rmQcPendingQty, r.status,
          ]),
        ],
      );
    }
  };

  const ov = overviewQuery.data;
  const opCompletionPct =
    ov && ov.operatorTotals.assignedOps > 0
      ? Math.round((ov.operatorTotals.completedOps * 1000) / ov.operatorTotals.assignedOps) / 10
      : 0;
  const totalVendorQcPending =
    (ov?.vendorQcPieceOps.ops ?? 0) + (ov?.vendorTotals.rmQcPendingQty ?? 0);

  const hasExtraFilters = Boolean(scId || productId || operationId || operatorId || vendorId);
  const facets = facetsQuery.data;

  const tabs: { key: TabKey; label: string; Icon: React.ComponentType<{ className?: string }>; badge?: number | undefined }[] = [
    { key: 'overview', label: 'Overview', Icon: LayoutDashboard },
    { key: 'date-wise', label: 'Date-wise', Icon: CalendarDays },
    { key: 'operator-wise', label: 'Operator-wise', Icon: Users },
    { key: 'weekly-wise', label: 'Weekly-wise', Icon: CalendarRange },
    { key: 'waiting-hall', label: 'Waiting Hall', Icon: Hourglass, badge: ov?.waitingHall.ops },
    { key: 'vendor', label: 'Vendor', Icon: Truck, badge: ov?.vendorTotals.dispatchedUnreturnedQty },
    { key: 'vendor-qc', label: 'Vendor QC', Icon: ClipboardCheck, badge: totalVendorQcPending },
  ];

  return (
    <div className="min-h-full bg-slate-50/60 p-6 space-y-5">
      {/* Header */}
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold tracking-tight text-slate-900">
            Schedule &amp; Production Tracker
          </h1>
          <p className="mt-1 text-sm text-slate-500">
            Track assigned, completed, and left-over operator work alongside unassigned Waiting Hall,
            Vendor dispatches, and Vendor QC queues (Pieces &amp; Operations).
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={handleExportCsv}
            className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 text-xs font-semibold text-slate-700 shadow-sm hover:bg-slate-50"
          >
            <Download className="h-3.5 w-3.5" />
            Export CSV
          </button>
          <button
            type="button"
            onClick={() => void handleRefresh()}
            className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 text-xs font-semibold text-slate-700 shadow-sm hover:bg-slate-50"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${overviewQuery.isFetching ? 'animate-spin' : ''}`} />
            Refresh
          </button>
          <Link
            to="/execution/waiting-queue"
            className="inline-flex h-9 items-center gap-1.5 rounded-lg bg-indigo-600 px-3.5 text-xs font-semibold text-white shadow-sm hover:bg-indigo-700"
          >
            Waiting Queue
            <ArrowRight className="h-3.5 w-3.5" />
          </Link>
        </div>
      </div>

      {/* Global Filter Bar */}
      <div className="space-y-3 rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex flex-wrap items-center gap-1.5">
            {([
              ['TODAY', 'Today'],
              ['7D', '7 Days'],
              ['14D', '14 Days'],
              ['30D', '30 Days'],
              ['THIS_MONTH', 'This Month'],
            ] as const).map(([key, label]) => (
              <button
                key={key}
                type="button"
                onClick={() => applyPreset(key)}
                className={`h-8 rounded-lg border px-3 text-xs font-semibold transition-colors ${
                  preset === key
                    ? 'border-indigo-600 bg-indigo-600 text-white'
                    : 'border-slate-200 bg-white text-slate-600 hover:bg-slate-50'
                }`}
              >
                {label}
              </button>
            ))}
          </div>

          <div className="flex flex-wrap items-center gap-2 text-xs">
            <input
              type="date"
              value={fromDate}
              onChange={(e) => {
                setFromDate(e.target.value);
                setPreset('CUSTOM');
              }}
              aria-label="From date"
              className="h-8 rounded-lg border border-slate-300 bg-white px-2.5 text-xs text-slate-700"
            />
            <span className="text-slate-400">to</span>
            <input
              type="date"
              value={toDate}
              onChange={(e) => {
                setToDate(e.target.value);
                setPreset('CUSTOM');
              }}
              aria-label="To date"
              className="h-8 rounded-lg border border-slate-300 bg-white px-2.5 text-xs text-slate-700"
            />
          </div>
        </div>

        <div className="grid grid-cols-2 gap-2.5 md:grid-cols-3 lg:grid-cols-6">
          <select
            value={scId}
            onChange={(e) => setScId(e.target.value)}
            aria-label="Filter by SC"
            className="h-9 rounded-lg border border-slate-300 bg-white px-2.5 text-xs text-slate-700"
          >
            <option value="">All SCs</option>
            {(facets?.scs ?? []).map((o) => (
              <option key={o.id} value={o.id}>{o.label}</option>
            ))}
          </select>
          <select
            value={productId}
            onChange={(e) => setProductId(e.target.value)}
            aria-label="Filter by Product"
            className="h-9 rounded-lg border border-slate-300 bg-white px-2.5 text-xs text-slate-700"
          >
            <option value="">All Products</option>
            {(facets?.products ?? []).map((o) => (
              <option key={o.id} value={o.id}>{o.label}</option>
            ))}
          </select>
          <select
            value={operationId}
            onChange={(e) => setOperationId(e.target.value)}
            aria-label="Filter by Operation"
            className="h-9 rounded-lg border border-slate-300 bg-white px-2.5 text-xs text-slate-700"
          >
            <option value="">All Operations</option>
            {(facets?.operations ?? []).map((o) => (
              <option key={o.id} value={o.id}>{o.label}</option>
            ))}
          </select>
          <select
            value={operatorId}
            onChange={(e) => setOperatorId(e.target.value)}
            aria-label="Filter by Operator"
            className="h-9 rounded-lg border border-slate-300 bg-white px-2.5 text-xs text-slate-700"
          >
            <option value="">All Operators</option>
            {(facets?.operators ?? []).map((o) => (
              <option key={o.id} value={o.id}>{o.label}</option>
            ))}
          </select>
          <select
            value={vendorId}
            onChange={(e) => setVendorId(e.target.value)}
            aria-label="Filter by Vendor"
            className="h-9 rounded-lg border border-slate-300 bg-white px-2.5 text-xs text-slate-700"
          >
            <option value="">All Vendors</option>
            {(facets?.vendors ?? []).map((o) => (
              <option key={o.id} value={o.id}>{o.label}</option>
            ))}
          </select>
          <button
            type="button"
            onClick={clearFilters}
            disabled={!hasExtraFilters && preset === '14D'}
            className="h-9 rounded-lg border border-slate-300 bg-white px-3 text-xs font-semibold text-slate-600 hover:bg-slate-50 disabled:opacity-45"
          >
            Reset Filters
          </button>
        </div>
      </div>

      {/* Tabs */}
      <div className="flex flex-wrap gap-1.5 border-b border-slate-200 pb-2.5">
        {tabs.map(({ key, label, Icon, badge }) => {
          const active = tab === key;
          return (
            <button
              key={key}
              type="button"
              onClick={() => {
                setTab(key);
                setExpandedKey(null);
                setDrillParams(null);
              }}
              className={`inline-flex h-9 items-center gap-1.5 rounded-lg border px-3 text-xs font-semibold transition-colors ${
                active
                  ? 'border-slate-900 bg-slate-900 text-white shadow-sm'
                  : 'border-slate-200 bg-white text-slate-600 hover:bg-slate-50 hover:text-slate-900'
              }`}
            >
              <Icon className="h-3.5 w-3.5" />
              <span>{label}</span>
              {badge !== undefined && badge > 0 && (
                <span
                  className={`ml-0.5 rounded-full px-1.5 py-0 text-[10px] font-bold ${
                    active ? 'bg-white/20 text-white' : 'bg-slate-100 text-slate-700'
                  }`}
                >
                  {badge}
                </span>
              )}
            </button>
          );
        })}
      </div>

      {overviewQuery.isError && (
        <div className="rounded-lg border border-red-200 bg-red-50 px-4 py-3 text-xs text-red-700">
          {overviewQuery.error instanceof Error
            ? overviewQuery.error.message
            : 'Failed to load production tracking data.'}
        </div>
      )}

      {/* TAB 1: OVERVIEW */}
      {tab === 'overview' && (
        <div className="space-y-5">
          {/* 4 Stage Summary Cards */}
          <div className="grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-4">
            {/* Operator Work */}
            <div className="rounded-2xl border border-slate-200 bg-white p-4 shadow-sm space-y-3">
              <div className="flex items-center justify-between">
                <span className="text-xs font-bold uppercase tracking-wider text-slate-500">
                  Operator Work
                </span>
                <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-indigo-50 text-indigo-600">
                  <CheckCircle2 className="h-4 w-4" />
                </div>
              </div>
              <div>
                <div className="text-2xl font-bold text-slate-900 tabular-nums">
                  {ov?.operatorTotals.assignedPieces ?? 0}{' '}
                  <span className="text-xs font-medium text-slate-500">
                    pcs ({ov?.operatorTotals.assignedOps ?? 0} ops)
                  </span>
                </div>
                <div className="mt-2 h-2 w-full overflow-hidden rounded-full bg-slate-100">
                  <div
                    className={`h-full rounded-full transition-all ${pctBarColor(opCompletionPct)}`}
                    style={{ width: `${Math.min(100, opCompletionPct)}%` }}
                  />
                </div>
                <div className="mt-2 flex items-center justify-between text-xs">
                  <span className="font-semibold text-emerald-700">
                    Done: {ov?.operatorTotals.completedPieces ?? 0} pcs ({ov?.operatorTotals.completedOps ?? 0})
                  </span>
                  <span className="font-semibold text-amber-700">
                    Left: {ov?.operatorTotals.leftOverPieces ?? 0} pcs ({ov?.operatorTotals.leftOverOps ?? 0})
                  </span>
                </div>
              </div>
            </div>

            {/* Waiting Hall */}
            <button
              type="button"
              onClick={() => setTab('waiting-hall')}
              className="rounded-2xl border border-slate-200 bg-white p-4 text-left shadow-sm transition-colors hover:border-amber-300 space-y-3"
            >
              <div className="flex items-center justify-between">
                <span className="text-xs font-bold uppercase tracking-wider text-slate-500">
                  Waiting Hall (Unassigned)
                </span>
                <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-amber-50 text-amber-600">
                  <Hourglass className="h-4 w-4" />
                </div>
              </div>
              <div>
                <div className="text-2xl font-bold text-amber-700 tabular-nums">
                  {ov?.waitingHall.pieces ?? 0}{' '}
                  <span className="text-xs font-medium text-slate-500">
                    pcs ({ov?.waitingHall.ops ?? 0} ops)
                  </span>
                </div>
                <p className="mt-1 text-xs text-slate-500">
                  Sitting in waiting room with no operator or vendor assigned.
                </p>
              </div>
            </button>

            {/* Sent to Vendor */}
            <button
              type="button"
              onClick={() => setTab('vendor')}
              className="rounded-2xl border border-slate-200 bg-white p-4 text-left shadow-sm transition-colors hover:border-blue-300 space-y-3"
            >
              <div className="flex items-center justify-between">
                <span className="text-xs font-bold uppercase tracking-wider text-slate-500">
                  Sent to Vendor
                </span>
                <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-blue-50 text-blue-600">
                  <Truck className="h-4 w-4" />
                </div>
              </div>
              <div>
                <div className="text-2xl font-bold text-blue-700 tabular-nums">
                  {ov?.vendorTotals.dispatchedUnreturnedQty ?? 0}{' '}
                  <span className="text-xs font-medium text-slate-500">pcs at vendor</span>
                </div>
                <div className="mt-1 flex items-center gap-2 text-xs">
                  <span className="rounded bg-slate-100 px-2 py-0.5 font-medium text-slate-600">
                    Waiting for DC: <strong>{ov?.vendorTotals.waitingForDcQty ?? 0}</strong>
                  </span>
                </div>
              </div>
            </button>

            {/* Pending in Vendor QC */}
            <button
              type="button"
              onClick={() => setTab('vendor-qc')}
              className="rounded-2xl border border-slate-200 bg-white p-4 text-left shadow-sm transition-colors hover:border-purple-300 space-y-3"
            >
              <div className="flex items-center justify-between">
                <span className="text-xs font-bold uppercase tracking-wider text-slate-500">
                  Pending in Vendor QC
                </span>
                <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-purple-50 text-purple-600">
                  <ClipboardCheck className="h-4 w-4" />
                </div>
              </div>
              <div>
                <div className="text-2xl font-bold text-purple-700 tabular-nums">
                  {totalVendorQcPending}{' '}
                  <span className="text-xs font-medium text-slate-500">pending</span>
                </div>
                <div className="mt-1 flex flex-wrap items-center gap-2 text-xs text-slate-500">
                  <span>Piece Ops: <strong>{ov?.vendorQcPieceOps.ops ?? 0}</strong></span>
                  <span>·</span>
                  <span>RM Qty: <strong>{ov?.vendorTotals.rmQcPendingQty ?? 0}</strong></span>
                </div>
              </div>
            </button>
          </div>

          {/* Operation-wise Breakdown Table */}
          <div className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm">
            <div className="border-b border-slate-200 bg-slate-50/80 px-5 py-3">
              <h2 className="text-sm font-bold text-slate-900">Operation-wise Breakdown</h2>
              <p className="text-xs text-slate-500">
                Current counts across every stage by operation (APG, Turning, Grinding, etc.).
              </p>
            </div>
            <div className="overflow-x-auto">
              <table className="w-full min-w-[780px] border-collapse text-left text-xs">
                <thead>
                  <tr className="border-b border-slate-200 bg-slate-50/50 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                    <th className="px-5 py-3">Operation</th>
                    <th className="px-4 py-3 text-right">Assigned (pcs / ops)</th>
                    <th className="px-4 py-3 text-right">Completed (ops)</th>
                    <th className="px-4 py-3 text-right">Left Over (ops)</th>
                    <th className="px-4 py-3 text-right">Waiting Hall (pcs / ops)</th>
                    <th className="px-4 py-3 text-right">At Vendor (qty)</th>
                    <th className="px-5 py-3 text-right">Vendor QC Pending</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {overviewQuery.isLoading ? (
                    <tr><td colSpan={7} className="px-5 py-8 text-center text-slate-500">Loading...</td></tr>
                  ) : !ov || ov.operationBreakdown.length === 0 ? (
                    <tr><td colSpan={7} className="px-5 py-8 text-center text-slate-500">No active operations found for these filters.</td></tr>
                  ) : (
                    ov.operationBreakdown.map((r) => (
                      <tr key={r.operationId} className="hover:bg-slate-50/60">
                        <td className="px-5 py-3 font-semibold text-slate-900">{r.operationName}</td>
                        <td className="px-4 py-3 text-right tabular-nums text-slate-800">
                          <strong>{r.assignedPieces}</strong> / {r.assignedOps}
                        </td>
                        <td className="px-4 py-3 text-right tabular-nums font-semibold text-emerald-700">
                          {r.completedOps}
                        </td>
                        <td className="px-4 py-3 text-right tabular-nums font-semibold text-amber-700">
                          {r.leftOverOps}
                        </td>
                        <td className="px-4 py-3 text-right tabular-nums text-slate-700">
                          <strong>{r.waitingHallPieces}</strong> / {r.waitingHallOps}
                        </td>
                        <td className="px-4 py-3 text-right tabular-nums font-semibold text-blue-700">
                          {r.sentToVendorQty}
                        </td>
                        <td className="px-5 py-3 text-right tabular-nums font-semibold text-purple-700">
                          {r.vendorQcPending}
                        </td>
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      )}

      {/* TAB 2: DATE-WISE */}
      {tab === 'date-wise' && (
        <div className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm">
          <div className="overflow-x-auto">
            <table className="w-full min-w-[820px] border-collapse text-left text-xs">
              <thead>
                <tr className="border-b border-slate-200 bg-slate-50/80 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                  <th className="px-4 py-3">Date</th>
                  <th className="px-4 py-3 text-right">Operators</th>
                  <th className="px-4 py-3 text-right">Assigned (pcs / ops)</th>
                  <th className="px-4 py-3 text-right">Completed (pcs / ops)</th>
                  <th className="px-4 py-3 text-right">Left Over (pcs / ops)</th>
                  <th className="px-4 py-3 w-48">Completion</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {dateWiseQuery.isLoading ? (
                  <tr><td colSpan={6} className="px-4 py-8 text-center text-slate-500">Loading date-wise report...</td></tr>
                ) : (dateWiseQuery.data ?? []).length === 0 ? (
                  <tr><td colSpan={6} className="px-4 py-8 text-center text-slate-500">No assigned work in this date range.</td></tr>
                ) : (
                  (dateWiseQuery.data ?? []).map((r) => {
                    const key = `date:${r.workDate}`;
                    const open = expandedKey === key;
                    return (
                      <React.Fragment key={key}>
                        <tr
                          onClick={() => toggleExpand(key, { workDate: r.workDate })}
                          className={`cursor-pointer transition-colors hover:bg-slate-50 ${open ? 'bg-indigo-50/40' : ''}`}
                        >
                          <td className="px-4 py-3 font-mono font-semibold text-slate-900">
                            <span className="inline-flex items-center gap-1.5">
                              {open ? <ChevronDown className="h-3.5 w-3.5 text-slate-500" /> : <ChevronRight className="h-3.5 w-3.5 text-slate-400" />}
                              {r.workDate}
                            </span>
                          </td>
                          <td className="px-4 py-3 text-right tabular-nums text-slate-700">{r.operatorCount}</td>
                          <td className="px-4 py-3 text-right tabular-nums"><strong>{r.assignedPieces}</strong> / {r.assignedOps}</td>
                          <td className="px-4 py-3 text-right tabular-nums font-semibold text-emerald-700">{r.completedPieces} / {r.completedOps}</td>
                          <td className="px-4 py-3 text-right tabular-nums font-semibold text-amber-700">{r.leftOverPieces} / {r.leftOverOps}</td>
                          <td className="px-4 py-3">
                            <div className="flex items-center gap-2">
                              <div className="h-2 flex-1 overflow-hidden rounded-full bg-slate-100">
                                <div className={`h-full rounded-full ${pctBarColor(r.completionPct)}`} style={{ width: `${Math.min(100, r.completionPct)}%` }} />
                              </div>
                              <span className="w-10 text-right font-semibold tabular-nums text-slate-700">{r.completionPct}%</span>
                            </div>
                          </td>
                        </tr>
                        {open && (
                          <tr>
                            <td colSpan={6} className="p-0 border-t border-slate-200">
                              <DrillDownPanel loading={drillQuery.isLoading} rows={drillQuery.data} />
                            </td>
                          </tr>
                        )}
                      </React.Fragment>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* TAB 3: OPERATOR-WISE */}
      {tab === 'operator-wise' && (
        <div className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm">
          <div className="overflow-x-auto">
            <table className="w-full min-w-[820px] border-collapse text-left text-xs">
              <thead>
                <tr className="border-b border-slate-200 bg-slate-50/80 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                  <th className="px-4 py-3">Operator</th>
                  <th className="px-4 py-3">Department</th>
                  <th className="px-4 py-3 text-right">Assigned (pcs / ops)</th>
                  <th className="px-4 py-3 text-right">Completed (pcs / ops)</th>
                  <th className="px-4 py-3 text-right">Left Over (pcs / ops)</th>
                  <th className="px-4 py-3 w-48">Completion</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {operatorWiseQuery.isLoading ? (
                  <tr><td colSpan={6} className="px-4 py-8 text-center text-slate-500">Loading operator-wise report...</td></tr>
                ) : (operatorWiseQuery.data ?? []).length === 0 ? (
                  <tr><td colSpan={6} className="px-4 py-8 text-center text-slate-500">No operator assignments in this date range.</td></tr>
                ) : (
                  (operatorWiseQuery.data ?? []).map((r) => {
                    const key = `op:${r.operatorId}`;
                    const open = expandedKey === key;
                    return (
                      <React.Fragment key={key}>
                        <tr
                          onClick={() => toggleExpand(key, { drillOperatorId: r.operatorId })}
                          className={`cursor-pointer transition-colors hover:bg-slate-50 ${open ? 'bg-indigo-50/40' : ''}`}
                        >
                          <td className="px-4 py-3 font-semibold text-slate-900">
                            <span className="inline-flex items-center gap-1.5">
                              {open ? <ChevronDown className="h-3.5 w-3.5 text-slate-500" /> : <ChevronRight className="h-3.5 w-3.5 text-slate-400" />}
                              {r.operatorName}
                            </span>
                          </td>
                          <td className="px-4 py-3 text-slate-600">{r.departmentName}</td>
                          <td className="px-4 py-3 text-right tabular-nums"><strong>{r.assignedPieces}</strong> / {r.assignedOps}</td>
                          <td className="px-4 py-3 text-right tabular-nums font-semibold text-emerald-700">{r.completedPieces} / {r.completedOps}</td>
                          <td className="px-4 py-3 text-right tabular-nums font-semibold text-amber-700">{r.leftOverPieces} / {r.leftOverOps}</td>
                          <td className="px-4 py-3">
                            <div className="flex items-center gap-2">
                              <div className="h-2 flex-1 overflow-hidden rounded-full bg-slate-100">
                                <div className={`h-full rounded-full ${pctBarColor(r.completionPct)}`} style={{ width: `${Math.min(100, r.completionPct)}%` }} />
                              </div>
                              <span className="w-10 text-right font-semibold tabular-nums text-slate-700">{r.completionPct}%</span>
                            </div>
                          </td>
                        </tr>
                        {open && (
                          <tr>
                            <td colSpan={6} className="p-0 border-t border-slate-200">
                              <DrillDownPanel loading={drillQuery.isLoading} rows={drillQuery.data} />
                            </td>
                          </tr>
                        )}
                      </React.Fragment>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* TAB 4: WEEKLY-WISE */}
      {tab === 'weekly-wise' && (
        <div className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm">
          <div className="overflow-x-auto">
            <table className="w-full min-w-[820px] border-collapse text-left text-xs">
              <thead>
                <tr className="border-b border-slate-200 bg-slate-50/80 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                  <th className="px-4 py-3">Week (Mon–Sun IST)</th>
                  <th className="px-4 py-3 text-right">Operators</th>
                  <th className="px-4 py-3 text-right">Assigned (pcs / ops)</th>
                  <th className="px-4 py-3 text-right">Completed (pcs / ops)</th>
                  <th className="px-4 py-3 text-right">Left Over (pcs / ops)</th>
                  <th className="px-4 py-3 w-48">Completion</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {weeklyWiseQuery.isLoading ? (
                  <tr><td colSpan={6} className="px-4 py-8 text-center text-slate-500">Loading weekly-wise report...</td></tr>
                ) : (weeklyWiseQuery.data ?? []).length === 0 ? (
                  <tr><td colSpan={6} className="px-4 py-8 text-center text-slate-500">No assigned work in this date range.</td></tr>
                ) : (
                  (weeklyWiseQuery.data ?? []).map((r) => {
                    const key = `week:${r.weekStart}`;
                    const open = expandedKey === key;
                    return (
                      <React.Fragment key={key}>
                        <tr
                          onClick={() => toggleExpand(key, { weekStart: r.weekStart })}
                          className={`cursor-pointer transition-colors hover:bg-slate-50 ${open ? 'bg-indigo-50/40' : ''}`}
                        >
                          <td className="px-4 py-3 font-semibold text-slate-900">
                            <span className="inline-flex items-center gap-1.5">
                              {open ? <ChevronDown className="h-3.5 w-3.5 text-slate-500" /> : <ChevronRight className="h-3.5 w-3.5 text-slate-400" />}
                              {r.label}
                            </span>
                          </td>
                          <td className="px-4 py-3 text-right tabular-nums text-slate-700">{r.operatorCount}</td>
                          <td className="px-4 py-3 text-right tabular-nums"><strong>{r.assignedPieces}</strong> / {r.assignedOps}</td>
                          <td className="px-4 py-3 text-right tabular-nums font-semibold text-emerald-700">{r.completedPieces} / {r.completedOps}</td>
                          <td className="px-4 py-3 text-right tabular-nums font-semibold text-amber-700">{r.leftOverPieces} / {r.leftOverOps}</td>
                          <td className="px-4 py-3">
                            <div className="flex items-center gap-2">
                              <div className="h-2 flex-1 overflow-hidden rounded-full bg-slate-100">
                                <div className={`h-full rounded-full ${pctBarColor(r.completionPct)}`} style={{ width: `${Math.min(100, r.completionPct)}%` }} />
                              </div>
                              <span className="w-10 text-right font-semibold tabular-nums text-slate-700">{r.completionPct}%</span>
                            </div>
                          </td>
                        </tr>
                        {open && (
                          <tr>
                            <td colSpan={6} className="p-0 border-t border-slate-200">
                              <DrillDownPanel loading={drillQuery.isLoading} rows={drillQuery.data} />
                            </td>
                          </tr>
                        )}
                      </React.Fragment>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* TAB 5: WAITING HALL */}
      {tab === 'waiting-hall' && (
        <div className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm">
          <div className="flex items-center justify-between border-b border-slate-200 bg-slate-50/80 px-5 py-3">
            <div>
              <h2 className="text-sm font-bold text-slate-900">Unassigned Waiting Hall Items</h2>
              <p className="text-xs text-slate-500">Oldest waiting items first — not assigned to any operator or vendor yet.</p>
            </div>
            <Link to="/execution/waiting-queue" className="text-xs font-semibold text-indigo-600 hover:underline">
              Schedule in Waiting Queue →
            </Link>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full min-w-[760px] border-collapse text-left text-xs">
              <thead>
                <tr className="border-b border-slate-200 bg-slate-50/50 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                  <th className="px-4 py-3">SC</th>
                  <th className="px-4 py-3">Product</th>
                  <th className="px-4 py-3">Piece Serial</th>
                  <th className="px-4 py-3">Operation</th>
                  <th className="px-4 py-3">Waiting Since (IST)</th>
                  <th className="px-4 py-3 text-right">Age</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {waitingHallQuery.isLoading ? (
                  <tr><td colSpan={6} className="px-4 py-8 text-center text-slate-500">Loading waiting hall...</td></tr>
                ) : (waitingHallQuery.data ?? []).length === 0 ? (
                  <tr><td colSpan={6} className="px-4 py-8 text-center text-slate-500">Waiting hall is empty!</td></tr>
                ) : (
                  (waitingHallQuery.data ?? []).map((r) => (
                    <tr key={r.pieceOpId} className="hover:bg-slate-50/60">
                      <td className="px-4 py-3 font-mono font-semibold text-indigo-700">
                        <Link to={`/orders/size-cards/details?scId=${r.scId}`} className="hover:underline">{r.scNumber}</Link>
                      </td>
                      <td className="px-4 py-3 text-slate-700">{r.productName}</td>
                      <td className="px-4 py-3 font-mono text-slate-800">{r.serialNumber}</td>
                      <td className="px-4 py-3 font-medium text-slate-800">{r.operationName}</td>
                      <td className="px-4 py-3 text-slate-500">{fmtDate(r.waitingSince)}</td>
                      <td className="px-4 py-3 text-right">
                        <span className={`inline-flex items-center gap-1 rounded-full border px-2 py-0.5 text-[11px] font-bold ${r.daysWaiting >= 3 ? 'border-rose-200 bg-rose-50 text-rose-700' : 'border-amber-200 bg-amber-50 text-amber-800'}`}>
                          <Clock className="h-3 w-3" />
                          {r.daysWaiting}d
                        </span>
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* TAB 6: VENDOR */}
      {tab === 'vendor' && (
        <div className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm">
          <div className="border-b border-slate-200 bg-slate-50/80 px-5 py-3">
            <h2 className="text-sm font-bold text-slate-900">Sent to Vendor &amp; Waiting for DC</h2>
            <p className="text-xs text-slate-500">Dispatched unreturned quantities are counted separately from items still waiting for DC.</p>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full min-w-[840px] border-collapse text-left text-xs">
              <thead>
                <tr className="border-b border-slate-200 bg-slate-50/50 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                  <th className="px-4 py-3">Vendor</th>
                  <th className="px-4 py-3">SC</th>
                  <th className="px-4 py-3">Product</th>
                  <th className="px-4 py-3">Operation</th>
                  <th className="px-4 py-3">Status</th>
                  <th className="px-4 py-3 text-right">At Vendor</th>
                  <th className="px-4 py-3 text-right">Waiting DC</th>
                  <th className="px-4 py-3 text-right">Returned</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {vendorQuery.isLoading ? (
                  <tr><td colSpan={8} className="px-4 py-8 text-center text-slate-500">Loading vendor tracking...</td></tr>
                ) : (vendorQuery.data ?? []).length === 0 ? (
                  <tr><td colSpan={8} className="px-4 py-8 text-center text-slate-500">No active vendor items found.</td></tr>
                ) : (
                  (vendorQuery.data ?? []).map((r) => (
                    <tr key={r.vendorMarkId} className="hover:bg-slate-50/60">
                      <td className="px-4 py-3 font-semibold text-slate-900">{r.vendorName}</td>
                      <td className="px-4 py-3 font-mono font-semibold text-indigo-700">
                        <Link to={`/orders/size-cards/details?scId=${r.scId}`} className="hover:underline">{r.scNumber}</Link>
                      </td>
                      <td className="px-4 py-3 text-slate-700">{r.productName}</td>
                      <td className="px-4 py-3 text-slate-800">{r.operationName}</td>
                      <td className="px-4 py-3"><StatusPill status={r.status} /></td>
                      <td className="px-4 py-3 text-right font-bold tabular-nums text-blue-700">{r.dispatchedUnreturnedQty}</td>
                      <td className="px-4 py-3 text-right font-semibold tabular-nums text-amber-700">{r.waitingForDcQty}</td>
                      <td className="px-4 py-3 text-right tabular-nums text-slate-600">{r.returnedQty}</td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </div>
      )}

      {/* TAB 7: VENDOR QC */}
      {tab === 'vendor-qc' && (
        <div className="space-y-4">
          <div className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm">
            <div className="border-b border-slate-200 bg-slate-50/80 px-5 py-3">
              <h2 className="text-sm font-bold text-slate-900">
                Vendor Piece Operations Pending QC ({vendorQcQuery.data?.pieceOperations.length ?? 0})
              </h2>
            </div>
            <div className="overflow-x-auto">
              <table className="w-full min-w-[760px] border-collapse text-left text-xs">
                <thead>
                  <tr className="border-b border-slate-200 bg-slate-50/50 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                    <th className="px-4 py-3">SC</th>
                    <th className="px-4 py-3">Product</th>
                    <th className="px-4 py-3">Piece Serial</th>
                    <th className="px-4 py-3">Vendor</th>
                    <th className="px-4 py-3">Operation</th>
                    <th className="px-4 py-3">Status</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {vendorQcQuery.isLoading ? (
                    <tr><td colSpan={6} className="px-4 py-6 text-center text-slate-500">Loading...</td></tr>
                  ) : (vendorQcQuery.data?.pieceOperations ?? []).length === 0 ? (
                    <tr><td colSpan={6} className="px-4 py-6 text-center text-slate-500">No vendor piece operations pending QC.</td></tr>
                  ) : (
                    (vendorQcQuery.data?.pieceOperations ?? []).map((r) => (
                      <tr key={r.pieceOpId} className="hover:bg-slate-50/60">
                        <td className="px-4 py-3 font-mono font-semibold text-indigo-700">{r.scNumber}</td>
                        <td className="px-4 py-3 text-slate-700">{r.productName}</td>
                        <td className="px-4 py-3 font-mono text-slate-800">{r.serialNumber}</td>
                        <td className="px-4 py-3 font-medium text-slate-800">{r.vendorName}</td>
                        <td className="px-4 py-3 text-slate-700">{r.operationName}</td>
                        <td className="px-4 py-3"><StatusPill status={r.status} /></td>
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>
          </div>

          <div className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm">
            <div className="border-b border-slate-200 bg-slate-50/80 px-5 py-3">
              <h2 className="text-sm font-bold text-slate-900">
                RM Vendor QC Pending Quantities ({vendorQcQuery.data?.rmPendingMarks.length ?? 0})
              </h2>
            </div>
            <div className="overflow-x-auto">
              <table className="w-full min-w-[760px] border-collapse text-left text-xs">
                <thead>
                  <tr className="border-b border-slate-200 bg-slate-50/50 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                    <th className="px-4 py-3">Vendor</th>
                    <th className="px-4 py-3">SC</th>
                    <th className="px-4 py-3">Product</th>
                    <th className="px-4 py-3">Operation</th>
                    <th className="px-4 py-3 text-right">RM QC Pending Qty</th>
                    <th className="px-4 py-3 text-right">Returned Qty</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {(vendorQcQuery.data?.rmPendingMarks ?? []).length === 0 ? (
                    <tr><td colSpan={6} className="px-4 py-6 text-center text-slate-500">No pending RM vendor QC quantities.</td></tr>
                  ) : (
                    (vendorQcQuery.data?.rmPendingMarks ?? []).map((r) => (
                      <tr key={r.vendorMarkId} className="hover:bg-slate-50/60">
                        <td className="px-4 py-3 font-semibold text-slate-900">{r.vendorName}</td>
                        <td className="px-4 py-3 font-mono font-semibold text-indigo-700">{r.scNumber}</td>
                        <td className="px-4 py-3 text-slate-700">{r.productName}</td>
                        <td className="px-4 py-3 text-slate-700">{r.operationName}</td>
                        <td className="px-4 py-3 text-right font-bold tabular-nums text-purple-700">{r.rmQcPendingQty}</td>
                        <td className="px-4 py-3 text-right tabular-nums text-slate-600">{r.returnedQty}</td>
                      </tr>
                    ))
                  )}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
