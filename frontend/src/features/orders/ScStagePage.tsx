import React, { Fragment, useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { ApiError, NetworkError } from '@/lib/api/client';
import {
  orderApi,
  type ScProductStageHistoryDto,
  type ScStageRowDto,
  type ScStageSummaryDto,
} from '@/lib/api/types/order';

const EMPTY_SUMMARY: ScStageSummaryDto = {
  totalLineItems: 0,
  totalPieces: 0,
  completedPieces: 0,
  waitingHallPieces: 0,
  atQcPieces: 0,
  inProgressPieces: 0,
  scheduledPieces: 0,
  qcFailedPieces: 0,
  atVendorPieces: 0,
  draftOrMaterialPieces: 0,
};

interface StatusStyle {
  label: string;
  badgeClass: string;
  stagePillClass: string;
  rowClass: string;
  dotClass: string;
}

function getStatusStyle(status: string): StatusStyle {
  switch (status) {
    case 'DELIVERED':
      return {
        label: 'Delivered',
        badgeClass: 'bg-emerald-200 text-emerald-950 border border-emerald-400',
        stagePillClass: 'bg-emerald-100 text-emerald-950 border border-emerald-400 font-semibold',
        rowClass: 'bg-emerald-50/60 hover:bg-emerald-50',
        dotClass: 'bg-emerald-700',
      };
    case 'PACKED':
      return {
        label: 'Packed',
        badgeClass: 'bg-emerald-100 text-emerald-900 border border-emerald-300',
        stagePillClass: 'bg-emerald-50 text-emerald-900 border border-emerald-300 font-semibold',
        rowClass: 'bg-emerald-50/45 hover:bg-emerald-50/80',
        dotClass: 'bg-emerald-600',
      };
    case 'COMPLETED':
      return {
        label: 'Completed',
        badgeClass: 'bg-emerald-100 text-emerald-800 border border-emerald-300',
        stagePillClass: 'bg-emerald-50 text-emerald-900 border border-emerald-300 font-semibold',
        rowClass: 'bg-emerald-50/45 hover:bg-emerald-50/80',
        dotClass: 'bg-emerald-500',
      };
    case 'WAITING':
    case 'WAITING_HALL':
      return {
        label: 'Waiting',
        badgeClass: 'bg-amber-100 text-amber-900 border border-amber-300',
        stagePillClass: 'bg-amber-50 text-amber-900 border border-amber-300 font-semibold',
        rowClass: 'bg-amber-50/45 hover:bg-amber-50/80',
        dotClass: 'bg-amber-500',
      };
    case 'ASSIGNED':
      return {
        label: 'Assigned',
        badgeClass: 'bg-slate-200 text-slate-800 border border-slate-300',
        stagePillClass: 'bg-slate-100 text-slate-800 border border-slate-300 font-medium',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-slate-500',
      };
    case 'SCHEDULED':
      return {
        label: 'Scheduled',
        badgeClass: 'bg-sky-100 text-sky-800 border border-sky-200',
        stagePillClass: 'bg-sky-50 text-sky-900 border border-sky-200 font-medium',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-sky-500',
      };
    case 'TODAY':
      return {
        label: 'Today',
        badgeClass: 'bg-cyan-100 text-cyan-900 border border-cyan-300',
        stagePillClass: 'bg-cyan-50 text-cyan-900 border border-cyan-300 font-semibold',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-cyan-600',
      };
    case 'IN_PROGRESS':
      return {
        label: 'In Progress',
        badgeClass: 'bg-blue-100 text-blue-800 border border-blue-200',
        stagePillClass: 'bg-blue-50 text-blue-900 border border-blue-200 font-medium',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-blue-500',
      };
    case 'QC_PENDING':
      return {
        label: 'QC Pending',
        badgeClass: 'bg-purple-100 text-purple-800 border border-purple-200',
        stagePillClass: 'bg-purple-50 text-purple-900 border border-purple-200 font-medium',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-purple-500',
      };
    case 'QC_IN_PROGRESS':
      return {
        label: 'QC In Progress',
        badgeClass: 'bg-indigo-100 text-indigo-800 border border-indigo-200',
        stagePillClass: 'bg-indigo-50 text-indigo-900 border border-indigo-200 font-medium',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-indigo-500',
      };
    case 'QC_DONE':
      return {
        label: 'QC Done',
        badgeClass: 'bg-teal-100 text-teal-800 border border-teal-200',
        stagePillClass: 'bg-teal-50 text-teal-900 border border-teal-200 font-medium',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-teal-500',
      };
    case 'QC_FAILED':
      return {
        label: 'QC Failed',
        badgeClass: 'bg-rose-100 text-rose-800 border border-rose-300',
        stagePillClass: 'bg-rose-50 text-rose-900 border border-rose-300 font-semibold',
        rowClass: 'bg-rose-50/35 hover:bg-rose-50/70',
        dotClass: 'bg-rose-500',
      };
    case 'REJECTED_WAITING_RM':
      return {
        label: 'Rejected – Waiting RM',
        badgeClass: 'bg-red-100 text-red-900 border border-red-300',
        stagePillClass: 'bg-red-50 text-red-900 border border-red-300 font-semibold',
        rowClass: 'bg-red-50/30 hover:bg-red-50/60',
        dotClass: 'bg-red-500',
      };
    case 'REJECTED':
      return {
        label: 'Rejected',
        badgeClass: 'bg-rose-200 text-rose-950 border border-rose-400',
        stagePillClass: 'bg-rose-100 text-rose-950 border border-rose-400 font-semibold',
        rowClass: 'bg-rose-50/45 hover:bg-rose-50/80',
        dotClass: 'bg-rose-700',
      };
    case 'VENDOR_PENDING':
      return {
        label: 'Vendor Pending',
        badgeClass: 'bg-amber-100 text-amber-800 border border-amber-200',
        stagePillClass: 'bg-amber-50 text-amber-900 border border-amber-200 font-medium',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-amber-400',
      };
    case 'AT_VENDOR':
      return {
        label: 'At Vendor',
        badgeClass: 'bg-orange-100 text-orange-800 border border-orange-200',
        stagePillClass: 'bg-orange-50 text-orange-900 border border-orange-200 font-medium',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-orange-500',
      };
    case 'VENDOR_QC_PENDING':
      return {
        label: 'Vendor QC Pending',
        badgeClass: 'bg-fuchsia-100 text-fuchsia-800 border border-fuchsia-200',
        stagePillClass: 'bg-fuchsia-50 text-fuchsia-900 border border-fuchsia-200 font-medium',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-fuchsia-500',
      };
    case 'VENDOR_QC_IN_PROGRESS':
      return {
        label: 'Vendor QC In Progress',
        badgeClass: 'bg-violet-100 text-violet-800 border border-violet-200',
        stagePillClass: 'bg-violet-50 text-violet-900 border border-violet-200 font-medium',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-violet-500',
      };
    case 'WAITING_RM':
    case 'WAITING_MATERIAL':
      return {
        label: 'Waiting RM',
        badgeClass: 'bg-yellow-100 text-yellow-900 border border-yellow-300',
        stagePillClass: 'bg-yellow-50 text-yellow-900 border border-yellow-200',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-yellow-500',
      };
    case 'CANCELLED':
      return {
        label: 'Cancelled',
        badgeClass: 'bg-slate-200 text-slate-600 border border-slate-300',
        stagePillClass: 'bg-slate-100 text-slate-600 border border-slate-300',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-slate-400',
      };
    case 'DESIGN_PENDING':
    default:
      return {
        label: 'Design Pending',
        badgeClass: 'bg-slate-100 text-slate-700 border border-slate-200',
        stagePillClass: 'bg-slate-50 text-slate-700 border border-slate-200',
        rowClass: 'hover:bg-surface-container-low/70',
        dotClass: 'bg-slate-400',
      };
  }
}

const IST_FORMATTER = new Intl.DateTimeFormat('en-IN', {
  timeZone: 'Asia/Kolkata',
  day: '2-digit',
  month: 'short',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  hour12: true,
});

function formatDateTime(iso: string | null): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  return IST_FORMATTER.format(d);
}

function formatRelativeTime(iso: string | null): string {
  if (!iso) return '';
  const diffMs = Date.now() - new Date(iso).getTime();
  if (Number.isNaN(diffMs) || diffMs < 0) return 'just now';
  const minutes = Math.floor(diffMs / 60_000);
  if (minutes < 1) return 'just now';
  if (minutes < 60) return `${minutes}m ago`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours}h ago`;
  const days = Math.floor(hours / 24);
  return `${days}d ago`;
}

function isQcStageLabel(label: string): boolean {
  const upper = label.trim().toUpperCase();
  return upper.endsWith(' QC') || upper.includes(' QC ');
}

export function ScStagePage(): React.JSX.Element {
  const [items, setItems] = useState<ScStageRowDto[]>([]);
  const [summary, setSummary] = useState<ScStageSummaryDto>(EMPTY_SUMMARY);
  const [totalElements, setTotalElements] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [page, setPage] = useState(0);
  const pageSize = 50;

  const [searchInput, setSearchInput] = useState('');
  const [query, setQuery] = useState('');
  const [stageInput, setStageInput] = useState('');
  const [stageFilter, setStageFilter] = useState('');
  const [stageStatusFilter, setStageStatusFilter] = useState('ALL');
  const [scStatusFilter, setScStatusFilter] = useState('ALL');

  const [expandedKeys, setExpandedKeys] = useState<string[]>([]);
  const [historyByProduct, setHistoryByProduct] = useState<Record<string, ScProductStageHistoryDto>>({});
  const [historyLoadingByProduct, setHistoryLoadingByProduct] = useState<Record<string, boolean>>({});
  const [historyErrorByProduct, setHistoryErrorByProduct] = useState<Record<string, string>>({});

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadStages = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await orderApi.listScStages({
        q: query,
        stage: stageFilter,
        stageStatus: stageStatusFilter,
        scStatus: scStatusFilter,
        page,
        size: pageSize,
      });
      setItems(res.items ?? []);
      setSummary(res.summary ?? EMPTY_SUMMARY);
      setTotalElements(res.totalElements ?? 0);
      setTotalPages(res.totalPages ?? 0);
    } catch (err) {
      if (err instanceof NetworkError) setError('Cannot reach the server.');
      else setError(err instanceof ApiError ? err.message : 'Failed to load SC Stage data.');
    } finally {
      setLoading(false);
    }
  }, [page, pageSize, query, stageFilter, stageStatusFilter, scStatusFilter]);

  useEffect(() => {
    void loadStages();
  }, [loadStages]);

  const handleSearchSubmit = (e: React.FormEvent): void => {
    e.preventDefault();
    setPage(0);
    setQuery(searchInput);
    setStageFilter(stageInput);
  };

  const handleSelectStatusPill = (status: string): void => {
    setPage(0);
    setStageStatusFilter((prev) => (prev === status ? 'ALL' : status));
  };

  const handleClearFilters = (): void => {
    setSearchInput('');
    setQuery('');
    setStageInput('');
    setStageFilter('');
    setStageStatusFilter('ALL');
    setScStatusFilter('ALL');
    setPage(0);
    setExpandedKeys([]);
  };

  const toggleExpand = async (row: ScStageRowDto): Promise<void> => {
    const isExpanded = expandedKeys.includes(row.rowKey);
    if (isExpanded) {
      setExpandedKeys((prev) => prev.filter((k) => k !== row.rowKey));
      return;
    }
    setExpandedKeys((prev) => [...prev, row.rowKey]);

    if (historyByProduct[row.scProductId] || historyLoadingByProduct[row.scProductId]) {
      return;
    }
    setHistoryLoadingByProduct((prev) => ({ ...prev, [row.scProductId]: true }));
    setHistoryErrorByProduct((prev) => {
      const next = { ...prev };
      delete next[row.scProductId];
      return next;
    });
    try {
      const history = await orderApi.getScProductStageHistory(row.scProductId);
      setHistoryByProduct((prev) => ({ ...prev, [row.scProductId]: history }));
    } catch (err) {
      setHistoryErrorByProduct((prev) => ({
        ...prev,
        [row.scProductId]: err instanceof Error ? err.message : 'Failed to load stage pipeline',
      }));
    } finally {
      setHistoryLoadingByProduct((prev) => ({ ...prev, [row.scProductId]: false }));
    }
  };

  const summaryCards: Array<{
    key: string;
    label: string;
    value: number;
    sublabel?: string;
    activeClass: string;
    dotClass: string;
  }> = [
    {
      key: 'ALL',
      label: 'All Line Items',
      value: summary.totalPieces,
      sublabel: `${summary.totalLineItems} row(s)`,
      activeClass: 'border-slate-900 bg-slate-900 text-white',
      dotClass: 'bg-slate-400',
    },
    {
      key: 'COMPLETED',
      label: 'Completed',
      value: summary.completedPieces,
      activeClass: 'border-emerald-500 bg-emerald-50 text-emerald-900 ring-1 ring-emerald-400',
      dotClass: 'bg-emerald-500',
    },
    {
      key: 'WAITING_HALL',
      label: 'Waiting Hall',
      value: summary.waitingHallPieces,
      activeClass: 'border-amber-500 bg-amber-50 text-amber-900 ring-1 ring-amber-400',
      dotClass: 'bg-amber-500',
    },
    {
      key: 'AT_QC',
      label: 'At QC',
      value: summary.atQcPieces,
      activeClass: 'border-purple-500 bg-purple-50 text-purple-900 ring-1 ring-purple-400',
      dotClass: 'bg-purple-500',
    },
    {
      key: 'IN_PROGRESS',
      label: 'In Progress',
      value: summary.inProgressPieces,
      activeClass: 'border-blue-500 bg-blue-50 text-blue-900 ring-1 ring-blue-400',
      dotClass: 'bg-blue-500',
    },
    {
      key: 'SCHEDULED',
      label: 'Scheduled',
      value: summary.scheduledPieces,
      activeClass: 'border-sky-500 bg-sky-50 text-sky-900 ring-1 ring-sky-400',
      dotClass: 'bg-sky-500',
    },
    {
      key: 'QC_FAILED',
      label: 'QC Failed / Hold',
      value: summary.qcFailedPieces,
      activeClass: 'border-rose-500 bg-rose-50 text-rose-900 ring-1 ring-rose-400',
      dotClass: 'bg-rose-500',
    },
    {
      key: 'AT_VENDOR',
      label: 'At Vendor',
      value: summary.atVendorPieces,
      activeClass: 'border-orange-500 bg-orange-50 text-orange-900 ring-1 ring-orange-400',
      dotClass: 'bg-orange-500',
    },
    {
      key: 'DRAFT_INTAKE',
      label: 'Draft / Material',
      value: summary.draftOrMaterialPieces,
      activeClass: 'border-slate-500 bg-slate-100 text-slate-900 ring-1 ring-slate-400',
      dotClass: 'bg-slate-400',
    },
  ];

  const hasFilters = Boolean(
    query || stageFilter || stageStatusFilter !== 'ALL' || scStatusFilter !== 'ALL',
  );

  return (
    <div className="w-full p-6 space-y-5">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <p className="text-[11px] font-bold uppercase tracking-wider text-primary">
            Stage &amp; QC Tracking • Individual Product Line Items
          </p>
          <h1 className="text-2xl font-bold text-on-surface">SC Stage</h1>
          <p className="text-xs text-on-surface-variant mt-0.5">
            Previous stage, current stage (including QC steps), quantity, and last moved time per SC product line.
          </p>
        </div>
        <button
          type="button"
          onClick={() => void loadStages()}
          className="px-4 py-2 rounded-lg bg-primary-container text-on-primary text-xs font-semibold hover:opacity-90 flex items-center gap-1.5"
        >
          <span className="material-symbols-outlined text-[16px]">refresh</span>
          <span>Refresh</span>
        </button>
      </div>

      {/* Color Legend + KPI Summary Filter Pills */}
      <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-5 xl:grid-cols-9 gap-2.5">
        {summaryCards.map((card) => {
          const isActive =
            stageStatusFilter === card.key || (card.key === 'ALL' && stageStatusFilter === 'ALL');
          return (
            <button
              key={card.key}
              type="button"
              onClick={() => handleSelectStatusPill(card.key)}
              className={`text-left p-3 rounded-xl border transition-all ${
                isActive
                  ? card.activeClass
                  : 'border-outline-variant/40 bg-surface-container-lowest text-on-surface hover:bg-surface-container-low'
              }`}
            >
              <div className="flex items-center gap-1.5 text-[10px] font-semibold uppercase tracking-wide opacity-80">
                <span className={`w-2 h-2 rounded-full shrink-0 ${card.dotClass}`} />
                <span className="truncate">{card.label}</span>
              </div>
              <div className="mt-1 text-lg font-bold leading-tight">{card.value}</div>
              {card.sublabel && (
                <div className="text-[10px] opacity-75 mt-0.5">{card.sublabel}</div>
              )}
            </button>
          );
        })}
      </div>

      {/* Search & Filter Bar */}
      <form
        onSubmit={handleSearchSubmit}
        className="flex flex-wrap items-center gap-2 p-3 rounded-xl border border-outline-variant/40 bg-surface-container-lowest"
      >
        <input
          type="text"
          value={searchInput}
          onChange={(e) => setSearchInput(e.target.value)}
          placeholder="Search SC number or product name..."
          className="flex-1 min-w-[200px] h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs"
        />
        <input
          type="text"
          value={stageInput}
          onChange={(e) => setStageInput(e.target.value)}
          placeholder="Filter stage (e.g. Turning, Turning QC, Boring)..."
          className="w-56 h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs"
        />
        <select
          aria-label="Filter by stage status"
          value={stageStatusFilter}
          onChange={(e) => {
            setPage(0);
            setStageStatusFilter(e.target.value);
          }}
          className="h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs font-medium"
        >
          <option value="ALL">All Stage Statuses</option>
          <option value="WAITING_RM">Waiting RM</option>
          <option value="DESIGN_PENDING">Design Pending</option>
          <option value="WAITING">Waiting</option>
          <option value="ASSIGNED">Assigned</option>
          <option value="SCHEDULED">Scheduled</option>
          <option value="TODAY">Today</option>
          <option value="IN_PROGRESS">In Progress</option>
          <option value="AT_QC">QC (All)</option>
          <option value="QC_PENDING">QC Pending</option>
          <option value="QC_IN_PROGRESS">QC In Progress</option>
          <option value="QC_FAILED">QC Failed</option>
          <option value="REJECTED_WAITING_RM">Rejected – Waiting RM</option>
          <option value="REJECTED">Rejected</option>
          <option value="VENDOR_PENDING">Vendor Pending</option>
          <option value="AT_VENDOR">At Vendor</option>
          <option value="VENDOR_QC_PENDING">Vendor QC Pending</option>
          <option value="VENDOR_QC_IN_PROGRESS">Vendor QC In Progress</option>
          <option value="COMPLETED">Completed</option>
          <option value="PACKED">Packed</option>
          <option value="DELIVERED">Delivered</option>
          <option value="CANCELLED">Cancelled</option>
        </select>
        <select
          aria-label="Filter by SC status"
          value={scStatusFilter}
          onChange={(e) => {
            setPage(0);
            setScStatusFilter(e.target.value);
          }}
          className="h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs font-medium"
        >
          <option value="ALL">Active &amp; Draft SCs</option>
          <option value="ACTIVE">ACTIVE</option>
          <option value="DRAFT_INTAKE">DRAFT_INTAKE</option>
          <option value="ARCHIVED">ARCHIVED</option>
          <option value="CANCELLED">CANCELLED</option>
        </select>
        <button
          type="submit"
          className="h-9 px-4 rounded-lg bg-primary-container text-on-primary text-xs font-semibold"
        >
          Search
        </button>
        {hasFilters && (
          <button
            type="button"
            onClick={handleClearFilters}
            className="h-9 px-3 rounded-lg bg-surface-container-high text-xs font-semibold text-on-surface"
          >
            Clear
          </button>
        )}
      </form>

      {/* Color Legend */}
      <div className="flex flex-wrap items-center gap-4 px-1 text-[11px] text-on-surface-variant">
        <span className="flex items-center gap-1.5">
          <span className="w-2.5 h-2.5 rounded-full bg-emerald-500" />
          <strong>Green:</strong> Completed
        </span>
        <span className="flex items-center gap-1.5">
          <span className="w-2.5 h-2.5 rounded-full bg-amber-500" />
          <strong>Yellow:</strong> In Waiting Hall (ready to schedule)
        </span>
        <span className="flex items-center gap-1.5">
          <span className="w-2.5 h-2.5 rounded-full bg-purple-500" />
          <strong>Purple:</strong> At QC
        </span>
        <span className="flex items-center gap-1.5">
          <span className="w-2.5 h-2.5 rounded-full bg-blue-500" />
          <strong>Blue:</strong> In Progress
        </span>
        <span className="flex items-center gap-1.5">
          <span className="w-2.5 h-2.5 rounded-full bg-rose-500" />
          <strong>Red:</strong> QC Failed / Hold
        </span>
      </div>

      {error && (
        <div className="p-3 rounded-lg bg-error-container text-on-error-container text-xs font-medium">
          {error}
        </div>
      )}

      {/* Main Table */}
      {!error && (
      <div className="rounded-xl border border-outline-variant/40 bg-surface-container-lowest overflow-x-auto">
        {loading ? (
          <div className="p-8 text-center text-sm text-on-surface-variant">Loading SC stages...</div>
        ) : items.length === 0 ? (
          <div className="p-8 text-center text-sm text-on-surface-variant">
            No SC product line items match your current filters.
          </div>
        ) : (
          <table className="min-w-full divide-y divide-outline-variant/30 text-xs">
            <thead className="bg-surface-container-low text-on-surface-variant uppercase tracking-wide text-[10px]">
              <tr>
                <th className="px-3 py-3 text-left w-8" />
                <th className="px-3 py-3 text-left">SC Number</th>
                <th className="px-3 py-3 text-left">Product</th>
                <th className="px-3 py-3 text-right">Qty</th>
                <th className="px-3 py-3 text-left">Previous Stage</th>
                <th className="px-1 py-3 text-center w-6" />
                <th className="px-3 py-3 text-left">Current Stage</th>
                <th className="px-3 py-3 text-left">Status</th>
                <th className="px-3 py-3 text-center">Steps</th>
                <th className="px-3 py-3 text-left">Moved / Edited Time</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-outline-variant/25">
              {items.map((row) => {
                const style = getStatusStyle(row.stageStatus);
                const isExpanded = expandedKeys.includes(row.rowKey);
                const history = historyByProduct[row.scProductId];
                const historyLoading = historyLoadingByProduct[row.scProductId];
                const historyError = historyErrorByProduct[row.scProductId];

                return (
                  <Fragment key={row.rowKey}>
                    <tr className={`transition-colors ${style.rowClass}`}>
                      <td className="px-3 py-2.5">
                        <button
                          type="button"
                          onClick={() => void toggleExpand(row)}
                          aria-label={isExpanded ? 'Collapse details' : 'Expand details'}
                          className="w-6 h-6 rounded hover:bg-black/5 flex items-center justify-center text-on-surface-variant font-mono"
                        >
                          {isExpanded ? '▾' : '▸'}
                        </button>
                      </td>
                      <td className="px-3 py-2.5 font-mono font-bold whitespace-nowrap">
                        <Link
                          to={`/orders/size-cards/details?scId=${row.scId}`}
                          className="text-primary hover:underline"
                        >
                          {row.scNumber}
                        </Link>
                      </td>
                      <td className="px-3 py-2.5">
                        <div className="font-semibold text-on-surface">{row.productName}</div>
                        <div className="flex flex-wrap items-center gap-1.5 mt-0.5">
                          {row.hasReplacements && (
                            <span className="inline-block px-1.5 py-0.2 rounded bg-amber-100 text-amber-800 text-[10px] font-medium">
                              Includes Replacement
                            </span>
                          )}
                          <Link
                            to={`/orders/traceability/${row.scId}/products/${row.scProductId}`}
                            className="text-[10px] font-semibold text-primary hover:underline"
                          >
                            View Trace →
                          </Link>
                        </div>
                      </td>
                      <td className="px-3 py-2.5 text-right whitespace-nowrap">
                        <div className="font-bold text-sm text-on-surface">{row.stageQty}</div>
                        {row.stageQty !== row.productTotalQty && (
                          <div className="text-[10px] text-on-surface-variant">
                            of {row.productTotalQty} total
                          </div>
                        )}
                      </td>
                      <td className="px-3 py-2.5 whitespace-nowrap">
                        <span className="inline-flex items-center gap-1.5 text-on-surface-variant font-medium">
                          <span>{row.previousStage}</span>
                          {isQcStageLabel(row.previousStage) && (
                            <span className="px-1.5 py-0.5 rounded bg-purple-100 text-purple-800 text-[9px] font-bold">
                              QC
                            </span>
                          )}
                        </span>
                      </td>
                      <td className="px-1 py-2.5 text-center text-on-surface-variant font-bold">
                        →
                      </td>
                      <td className="px-3 py-2.5 whitespace-nowrap">
                        <span
                          className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-lg ${style.stagePillClass}`}
                        >
                          <span className={`w-1.5 h-1.5 rounded-full shrink-0 ${style.dotClass}`} />
                          <span>{row.currentStage}</span>
                        </span>
                      </td>
                      <td className="px-3 py-2.5 whitespace-nowrap">
                        <span
                          className={`inline-flex items-center px-2 py-0.5 rounded-full text-[10px] font-bold uppercase tracking-wide ${style.badgeClass}`}
                        >
                          {style.label}
                        </span>
                      </td>
                      <td className="px-3 py-2.5 text-center font-mono whitespace-nowrap">
                        {row.stepsTotal > 0 ? `${row.stepsCompleted} / ${row.stepsTotal}` : '—'}
                      </td>
                      <td className="px-3 py-2.5 whitespace-nowrap">
                        <div className="font-medium text-on-surface">
                          {formatDateTime(row.movedAt)}
                        </div>
                        {row.movedAt && (
                          <div className="text-[10px] text-on-surface-variant">
                            {formatRelativeTime(row.movedAt)}
                          </div>
                        )}
                      </td>
                    </tr>

                    {isExpanded && (
                      <tr className="bg-surface-container-low/60">
                        <td colSpan={10} className="px-6 py-4 space-y-4">
                          {/* Step-by-step stage & QC pipeline */}
                          <div>
                            <div className="text-[11px] font-bold uppercase tracking-wider text-on-surface-variant mb-2">
                              Stage &amp; QC Pipeline — {row.scNumber} / {row.productName} ({row.productTotalQty} qty)
                            </div>
                            {historyLoading && (
                              <div className="text-xs text-on-surface-variant">Loading pipeline...</div>
                            )}
                            {historyError && (
                              <div className="text-xs text-rose-700">{historyError}</div>
                            )}
                            {history && history.steps.length === 0 && (
                              <div className="text-xs text-on-surface-variant">
                                No process template operations assigned yet.
                              </div>
                            )}
                            {history && history.steps.length > 0 && (
                              <div className="flex flex-wrap items-center gap-2">
                                {history.steps.map((step, idx) => {
                                  const isQc = step.stageType === 'QC';
                                  const activeHere =
                                    step.stageName.toLowerCase() === row.currentStage.toLowerCase();
                                  const allDone =
                                    history.productTotalQty > 0 &&
                                    step.completedQty >= history.productTotalQty &&
                                    step.waitingHallQty === 0 &&
                                    step.atQcQty === 0 &&
                                    step.inProgressQty === 0;
                                  const hasWaitingHall = step.waitingHallQty > 0;
                                  const hasFailed = step.failedQty > 0;

                                  const cardTone = hasFailed
                                    ? 'border-rose-300 bg-rose-50'
                                    : allDone
                                      ? 'border-emerald-300 bg-emerald-50'
                                      : hasWaitingHall
                                        ? 'border-amber-300 bg-amber-50'
                                        : activeHere
                                          ? 'border-indigo-400 bg-indigo-50 ring-1 ring-indigo-300'
                                          : isQc
                                            ? 'border-purple-200 bg-purple-50/50'
                                            : 'border-outline-variant/50 bg-white';

                                  return (
                                    <Fragment key={`${step.stepOrder}-${step.stageType}-${step.stageName}`}>
                                      <div className={`p-2.5 rounded-lg border min-w-[140px] ${cardTone}`}>
                                        <div className="flex items-center justify-between gap-2">
                                          <span className="font-semibold text-[11px] text-on-surface">
                                            {step.stageName}
                                          </span>
                                          {isQc && (
                                            <span className="px-1 py-0.5 rounded bg-purple-100 text-purple-800 text-[9px] font-bold">
                                              QC
                                            </span>
                                          )}
                                        </div>
                                        <div className="mt-1.5 flex flex-wrap gap-1 text-[10px]">
                                          {step.waitingHallQty > 0 && (
                                            <span className="px-1.5 py-0.5 rounded bg-amber-200/80 text-amber-950 font-semibold">
                                              WH: {step.waitingHallQty}
                                            </span>
                                          )}
                                          {step.scheduledQty > 0 && (
                                            <span className="px-1.5 py-0.5 rounded bg-sky-100 text-sky-900 font-semibold">
                                              Sched: {step.scheduledQty}
                                            </span>
                                          )}
                                          {step.inProgressQty > 0 && (
                                            <span className="px-1.5 py-0.5 rounded bg-blue-100 text-blue-900 font-semibold">
                                              Prog: {step.inProgressQty}
                                            </span>
                                          )}
                                          {step.atQcQty > 0 && (
                                            <span className="px-1.5 py-0.5 rounded bg-purple-100 text-purple-900 font-semibold">
                                              QC: {step.atQcQty}
                                            </span>
                                          )}
                                          {step.completedQty > 0 && (
                                            <span className="px-1.5 py-0.5 rounded bg-emerald-100 text-emerald-900 font-semibold">
                                              Done: {step.completedQty}
                                            </span>
                                          )}
                                          {step.failedQty > 0 && (
                                            <span className="px-1.5 py-0.5 rounded bg-rose-200 text-rose-900 font-semibold">
                                              Fail: {step.failedQty}
                                            </span>
                                          )}
                                        </div>
                                        {step.lastMovedAt && (
                                          <div className="mt-1 text-[9px] text-on-surface-variant">
                                            {formatDateTime(step.lastMovedAt)}
                                          </div>
                                        )}
                                      </div>
                                      {idx < history.steps.length - 1 && (
                                        <span className="text-on-surface-variant font-bold">→</span>
                                      )}
                                    </Fragment>
                                  );
                                })}
                              </div>
                            )}
                          </div>

                          {/* Piece serials in this row */}
                          {row.pieces.length > 0 && (
                            <div>
                              <div className="text-[11px] font-bold uppercase tracking-wider text-on-surface-variant mb-1.5">
                                Pieces in This Stage ({row.pieces.length})
                              </div>
                              <div className="flex flex-wrap gap-2">
                                {row.pieces.map((p) => (
                                  <div
                                    key={p.pieceId}
                                    className="px-2.5 py-1.5 rounded-lg bg-white border border-outline-variant/40 text-[11px] flex items-center gap-2"
                                  >
                                    <span className="font-mono font-semibold text-on-surface">
                                      {p.serialNumber}
                                    </span>
                                    <span className="text-[10px] text-on-surface-variant">
                                      {p.pieceStatus}
                                    </span>
                                    {p.isReplacement && (
                                      <span className="px-1 py-0.5 rounded bg-amber-100 text-amber-800 text-[9px] font-bold">
                                        REPL
                                      </span>
                                    )}
                                    {p.movedAt && (
                                      <span className="text-[10px] text-on-surface-variant border-l border-outline-variant/40 pl-2">
                                        {formatDateTime(p.movedAt)}
                                      </span>
                                    )}
                                  </div>
                                ))}
                              </div>
                            </div>
                          )}
                        </td>
                      </tr>
                    )}
                  </Fragment>
                );
              })}
            </tbody>
          </table>
        )}
      </div>
      )}

      {/* Pagination */}
      {!loading && totalElements > 0 && (
        <div className="flex items-center justify-between pt-1 text-xs text-on-surface-variant">
          <span>
            Page {page + 1} of {Math.max(1, totalPages)} ({totalElements} line item row(s))
          </span>
          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={page <= 0}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
              className="px-3 py-1.5 rounded-lg bg-surface-container-high font-semibold disabled:opacity-40"
            >
              Prev
            </button>
            <button
              type="button"
              disabled={page + 1 >= totalPages}
              onClick={() => setPage((p) => p + 1)}
              className="px-3 py-1.5 rounded-lg bg-surface-container-high font-semibold disabled:opacity-40"
            >
              Next
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
