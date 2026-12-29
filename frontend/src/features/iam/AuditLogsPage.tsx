import React, { useMemo, useState } from 'react';
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Activity,
  AlertCircle,
  Building2,
  CalendarClock,
  CheckCircle2,
  Clock,
  Download,
  Eye,
  FileClock,
  Pause,
  Play,
  RefreshCw,
  Search,
  Trash2,
  Users,
  X,
} from 'lucide-react';
import { useAuth } from '@/features/iam/AuthContext';
import {
  downloadAuditCsv,
  getAuditFacets,
  getAuditStats,
  listAuditLogs,
  purgeExpiredAuditLogs,
  type AuditRecord,
} from '@/lib/api/audit';
import { PERMISSIONS } from '@/lib/constants/permissions';

type DatePreset = 'ALL' | 'TODAY' | '7D' | '30D' | 'OLDER_30D';

interface ParsedAuditDetails {
  oldValue?: Record<string, unknown> | undefined;
  newValue?: Record<string, unknown> | undefined;
  reason?: string | undefined;
  ipAddress?: string | undefined;
  raw?: Record<string, unknown> | undefined;
}

const ACTION_STYLES: Record<string, string> = {
  CREATE: 'border-emerald-200 bg-emerald-50 text-emerald-700',
  UPDATE: 'border-blue-200 bg-blue-50 text-blue-700',
  DELETE: 'border-rose-200 bg-rose-50 text-rose-700',
  STATUS_CHANGE: 'border-amber-200 bg-amber-50 text-amber-800',
  APPROVAL: 'border-teal-200 bg-teal-50 text-teal-700',
  PERMISSION_OVERRIDE: 'border-purple-200 bg-purple-50 text-purple-700',
  REASSIGNMENT: 'border-indigo-200 bg-indigo-50 text-indigo-700',
  PASSWORD_CHANGE: 'border-orange-200 bg-orange-50 text-orange-800',
  CANCELLATION: 'border-rose-200 bg-rose-50 text-rose-700',
  BYPASS: 'border-amber-200 bg-amber-50 text-amber-800',
  REOPEN: 'border-sky-200 bg-sky-50 text-sky-700',
  LOCKOUT: 'border-red-200 bg-red-50 text-red-700',
  ACCESS_DENIED: 'border-red-200 bg-red-50 text-red-700',
  TOKEN_REUSE_DETECTED: 'border-red-300 bg-red-100 text-red-800',
  LOGIN_SUCCESS: 'border-slate-200 bg-slate-100 text-slate-700',
  LOGIN_FAILURE: 'border-rose-200 bg-rose-50 text-rose-700',
  LOGOUT: 'border-slate-200 bg-slate-50 text-slate-600',
};

function parseDetails(json: string | null): ParsedAuditDetails {
  if (!json) return {};
  try {
    const parsed = JSON.parse(json) as Record<string, unknown>;
    return {
      oldValue:
        parsed.oldValue && typeof parsed.oldValue === 'object'
          ? (parsed.oldValue as Record<string, unknown>)
          : undefined,
      newValue:
        parsed.newValue && typeof parsed.newValue === 'object'
          ? (parsed.newValue as Record<string, unknown>)
          : undefined,
      reason: typeof parsed.reason === 'string' ? parsed.reason : undefined,
      ipAddress: typeof parsed.ipAddress === 'string' ? parsed.ipAddress : undefined,
      raw: parsed,
    };
  } catch {
    return {};
  }
}

function formatValue(val: unknown): string {
  if (val === null || val === undefined) return '—';
  if (typeof val === 'string') return val;
  if (typeof val === 'number' || typeof val === 'boolean') return String(val);
  try {
    return JSON.stringify(val);
  } catch {
    return String(val);
  }
}

function buildSummary(details: ParsedAuditDetails): string {
  if (details.reason) return details.reason;
  const nv = details.newValue;
  if (nv) {
    if (typeof nv.operation === 'string') return nv.operation;
    if (typeof nv.path === 'string') return `${String(nv.httpMethod ?? '')} ${nv.path}`.trim();
    const keys = Object.keys(nv).filter((k) => k !== 'ipAddress');
    if (keys.length > 0) {
      return keys
        .slice(0, 3)
        .map((k) => `${k}: ${formatValue(nv[k])}`)
        .join(' · ');
    }
  }
  return '—';
}

function formatRelative(iso: string): string {
  const dt = new Date(iso);
  const diffMs = Date.now() - dt.getTime();
  const secs = Math.floor(diffMs / 1000);
  if (secs < 10) return 'Just now';
  if (secs < 60) return `${secs}s ago`;
  const mins = Math.floor(secs / 60);
  if (mins < 60) return `${mins}m ago`;
  const hrs = Math.floor(mins / 60);
  if (hrs < 24) return `${hrs}h ago`;
  const days = Math.floor(hrs / 24);
  if (days < 30) return `${days}d ago`;
  return dt.toLocaleDateString();
}

function computeDateRange(preset: DatePreset): { from?: string; to?: string } {
  const now = new Date();
  if (preset === 'TODAY') {
    const start = new Date(now);
    start.setHours(0, 0, 0, 0);
    return { from: start.toISOString(), to: now.toISOString() };
  }
  if (preset === '7D') {
    return { from: new Date(now.getTime() - 7 * 86_400_000).toISOString(), to: now.toISOString() };
  }
  if (preset === '30D') {
    return { from: new Date(now.getTime() - 30 * 86_400_000).toISOString(), to: now.toISOString() };
  }
  if (preset === 'OLDER_30D') {
    return { to: new Date(now.getTime() - 30 * 86_400_000).toISOString() };
  }
  return {};
}

function prettifyEntity(entityType: string): string {
  return entityType
    .replace(/_/g, ' ')
    .toLowerCase()
    .replace(/\b\w/g, (c) => c.toUpperCase());
}

export function AuditLogsPage(): React.JSX.Element {
  const { user } = useAuth();
  const queryClient = useQueryClient();

  const canView = Boolean(
    user?.roles?.includes('ADMIN') || user?.permissions?.includes(PERMISSIONS.AUDIT_LOGS_VIEW),
  );
  const canPurge = Boolean(user?.roles?.includes('ADMIN') && canView);

  // Live polling & filters
  const [liveMode, setLiveMode] = useState(true);
  const [searchInput, setSearchInput] = useState('');
  const [search, setSearch] = useState('');
  const [departmentId, setDepartmentId] = useState('');
  const [action, setAction] = useState('');
  const [entityType, setEntityType] = useState('');
  const [datePreset, setDatePreset] = useState<DatePreset>('ALL');
  const [page, setPage] = useState(0);
  const [size, setSize] = useState(25);

  // UI state
  const [selectedLog, setSelectedLog] = useState<AuditRecord | null>(null);
  const [showPurgeModal, setShowPurgeModal] = useState(false);
  const [purgeReason, setPurgeReason] = useState('');
  const [purging, setPurging] = useState(false);
  const [exporting, setExporting] = useState(false);
  const [toast, setToast] = useState<{ kind: 'success' | 'error'; message: string } | null>(null);

  React.useEffect(() => {
    const t = window.setTimeout(() => {
      setSearch(searchInput.trim());
      setPage(0);
    }, 250);
    return () => window.clearTimeout(t);
  }, [searchInput]);

  React.useEffect(() => {
    if (!toast) return;
    const t = window.setTimeout(() => setToast(null), 5000);
    return () => window.clearTimeout(t);
  }, [toast]);

  const dateRange = useMemo(() => computeDateRange(datePreset), [datePreset]);

  const logsQuery = useQuery({
    queryKey: ['audit-logs', { page, size, search, departmentId, action, entityType, datePreset }],
    queryFn: () =>
      listAuditLogs({
        page,
        size,
        sort: 'created_at,desc',
        q: search || undefined,
        departmentId: departmentId || undefined,
        action: action || undefined,
        entityType: entityType || undefined,
        from: dateRange.from,
        to: dateRange.to,
      }),
    placeholderData: keepPreviousData,
    refetchInterval: liveMode ? 5000 : false,
    enabled: canView,
  });

  const statsQuery = useQuery({
    queryKey: ['audit-logs', 'stats'],
    queryFn: getAuditStats,
    refetchInterval: liveMode ? 10_000 : false,
    enabled: canView,
  });

  const facetsQuery = useQuery({
    queryKey: ['audit-logs', 'facets'],
    queryFn: getAuditFacets,
    staleTime: 30_000,
    enabled: canView,
  });

  if (!canView) {
    return (
      <div className="p-6">
        <div className="rounded-xl border border-slate-200 bg-white p-6">
          <h2 className="text-lg font-semibold text-slate-900">403 — Access Denied</h2>
          <p className="mt-1 text-sm text-slate-500">
            You need AUDIT_LOGS_VIEW permission to inspect system audit logs.
          </p>
        </div>
      </div>
    );
  }

  const logs = logsQuery.data?.items ?? [];
  const totalElements = logsQuery.data?.totalElements ?? 0;
  const totalPages = logsQuery.data?.totalPages ?? 0;
  const stats = statsQuery.data;
  const facets = facetsQuery.data;
  const hasFilters = Boolean(search || departmentId || action || entityType || datePreset !== 'ALL');

  const clearFilters = (): void => {
    setSearchInput('');
    setSearch('');
    setDepartmentId('');
    setAction('');
    setEntityType('');
    setDatePreset('ALL');
    setPage(0);
  };

  const handleRefresh = async (): Promise<void> => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ['audit-logs'] }),
    ]);
  };

  const handleExport = async (): Promise<void> => {
    setExporting(true);
    try {
      await downloadAuditCsv({
        q: search || undefined,
        departmentId: departmentId || undefined,
        action: action || undefined,
        entityType: entityType || undefined,
        from: dateRange.from,
        to: dateRange.to,
      });
      setToast({ kind: 'success', message: 'Exported audit logs CSV.' });
    } catch (err) {
      setToast({ kind: 'error', message: err instanceof Error ? err.message : 'Export failed.' });
    } finally {
      setExporting(false);
    }
  };

  const handlePurge = async (): Promise<void> => {
    setPurging(true);
    try {
      const res = await purgeExpiredAuditLogs(30, purgeReason.trim() || undefined);
      setShowPurgeModal(false);
      setPurgeReason('');
      setToast({
        kind: 'success',
        message: `Purged ${res.deletedCount} audit record${res.deletedCount === 1 ? '' : 's'} older than 30 days.`,
      });
      await handleRefresh();
    } catch (err) {
      setToast({ kind: 'error', message: err instanceof Error ? err.message : 'Purge failed.' });
    } finally {
      setPurging(false);
    }
  };

  const startIdx = totalElements === 0 ? 0 : page * size + 1;
  const endIdx = Math.min(totalElements, (page + 1) * size);
  const selectedDetails = selectedLog ? parseDetails(selectedLog.detailsJson) : null;

  const diffKeys = useMemo(() => {
    if (!selectedDetails) return [];
    const keys = new Set<string>([
      ...Object.keys(selectedDetails.oldValue ?? {}),
      ...Object.keys(selectedDetails.newValue ?? {}),
    ]);
    return Array.from(keys);
  }, [selectedDetails]);

  return (
    <div className="min-h-full bg-slate-50/60 p-6 space-y-5">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2.5">
            <h1 className="text-2xl font-bold tracking-tight text-slate-900">Audit Logs</h1>
            <button
              type="button"
              onClick={() => setLiveMode((v) => !v)}
              title={liveMode ? 'Pause live auto-refresh (5s)' : 'Resume live auto-refresh (5s)'}
              className={`inline-flex h-6 items-center gap-1.5 rounded-full border px-2.5 text-[11px] font-bold uppercase tracking-wide transition-colors ${
                liveMode
                  ? 'border-emerald-200 bg-emerald-50 text-emerald-700'
                  : 'border-slate-300 bg-slate-100 text-slate-600'
              }`}
            >
              <span
                className={`h-2 w-2 rounded-full ${
                  liveMode ? 'animate-pulse bg-emerald-500' : 'bg-slate-400'
                }`}
              />
              {liveMode ? 'Live' : 'Paused'}
              {liveMode ? <Pause className="h-3 w-3" /> : <Play className="h-3 w-3" />}
            </button>
          </div>
          <p className="mt-1 text-sm text-slate-500">
            Track who changed what and when across every write operation. Logs are retained for at
            least 30 days.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            disabled={exporting}
            onClick={() => void handleExport()}
            className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 text-xs font-semibold text-slate-700 shadow-sm hover:bg-slate-50 disabled:opacity-50"
          >
            <Download className="h-3.5 w-3.5" />
            {exporting ? 'Exporting...' : 'Export CSV'}
          </button>

          <button
            type="button"
            onClick={() => void handleRefresh()}
            className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 text-xs font-semibold text-slate-700 shadow-sm hover:bg-slate-50"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${logsQuery.isFetching ? 'animate-spin' : ''}`} />
            Refresh
          </button>

          {canPurge && (
            <button
              type="button"
              disabled={!stats || stats.olderThan30Days === 0}
              onClick={() => setShowPurgeModal(true)}
              title={
                stats && stats.olderThan30Days > 0
                  ? `Delete ${stats.olderThan30Days} audit log(s) older than 30 days`
                  : 'No audit logs older than 30 days'
              }
              className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-rose-200 bg-rose-50 px-3 text-xs font-semibold text-rose-700 shadow-sm hover:bg-rose-100 disabled:cursor-not-allowed disabled:opacity-45"
            >
              <Trash2 className="h-3.5 w-3.5" />
              Purge &gt; 30d{stats ? ` (${stats.olderThan30Days})` : ''}
            </button>
          )}
        </div>
      </div>

      {/* Toast */}
      {toast && (
        <div
          role="status"
          className={`flex items-center justify-between gap-3 rounded-lg border px-4 py-2.5 text-xs font-medium ${
            toast.kind === 'success'
              ? 'border-emerald-200 bg-emerald-50 text-emerald-800'
              : 'border-red-200 bg-red-50 text-red-700'
          }`}
        >
          <div className="flex items-center gap-2">
            {toast.kind === 'success' ? (
              <CheckCircle2 className="h-4 w-4" />
            ) : (
              <AlertCircle className="h-4 w-4" />
            )}
            <span>{toast.message}</span>
          </div>
          <button type="button" onClick={() => setToast(null)} aria-label="Dismiss">
            <X className="h-4 w-4 opacity-70 hover:opacity-100" />
          </button>
        </div>
      )}

      {/* KPI Strip */}
      <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
        {[
          { label: 'Total Records', value: stats?.total ?? '—', Icon: FileClock, tone: 'text-slate-900' },
          { label: 'Last 24 Hours', value: stats?.last24Hours ?? '—', Icon: Activity, tone: 'text-indigo-700' },
          { label: 'Active Users (24h)', value: stats?.activeActors24h ?? '—', Icon: Users, tone: 'text-emerald-700' },
          { label: 'Older Than 30 Days', value: stats?.olderThan30Days ?? '—', Icon: CalendarClock, tone: stats && stats.olderThan30Days > 0 ? 'text-amber-700' : 'text-slate-600' },
        ].map(({ label, value, Icon, tone }) => (
          <div
            key={label}
            className="flex items-center justify-between rounded-xl border border-slate-200 bg-white px-4 py-3 shadow-sm"
          >
            <div>
              <div className="text-[11px] font-bold uppercase tracking-wider text-slate-500">
                {label}
              </div>
              <div className={`mt-1 text-2xl font-bold tabular-nums ${tone}`}>{value}</div>
            </div>
            <div className="flex h-9 w-9 items-center justify-center rounded-lg bg-slate-100 text-slate-500">
              <Icon className="h-4 w-4" />
            </div>
          </div>
        ))}
      </div>

      {/* Filters */}
      <div className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
        <div className="grid grid-cols-1 gap-3 md:grid-cols-2 xl:grid-cols-6">
          <div className="relative xl:col-span-2">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400" />
            <input
              type="text"
              value={searchInput}
              onChange={(e) => setSearchInput(e.target.value)}
              placeholder="Search user name, operation, entity, ID, details..."
              className="h-9 w-full rounded-lg border border-slate-300 bg-white pl-9 pr-3 text-xs text-slate-900 placeholder:text-slate-400 focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-100"
            />
          </div>

          <select
            value={departmentId}
            onChange={(e) => {
              setDepartmentId(e.target.value);
              setPage(0);
            }}
            aria-label="Filter by department"
            className="h-9 rounded-lg border border-slate-300 bg-white px-3 text-xs text-slate-700 focus:border-indigo-500 focus:outline-none"
          >
            <option value="">All Departments</option>
            {(facets?.departments ?? []).map((d) => (
              <option key={d.id} value={d.id}>
                {d.name}
              </option>
            ))}
          </select>

          <select
            value={action}
            onChange={(e) => {
              setAction(e.target.value);
              setPage(0);
            }}
            aria-label="Filter by operation"
            className="h-9 rounded-lg border border-slate-300 bg-white px-3 text-xs text-slate-700 focus:border-indigo-500 focus:outline-none"
          >
            <option value="">All Operations</option>
            {(facets?.actions ?? []).map((act) => (
              <option key={act} value={act}>
                {act}
              </option>
            ))}
          </select>

          <select
            value={entityType}
            onChange={(e) => {
              setEntityType(e.target.value);
              setPage(0);
            }}
            aria-label="Filter by module / entity"
            className="h-9 rounded-lg border border-slate-300 bg-white px-3 text-xs text-slate-700 focus:border-indigo-500 focus:outline-none"
          >
            <option value="">All Entities / Modules</option>
            {(facets?.entityTypes ?? []).map((et) => (
              <option key={et} value={et}>
                {prettifyEntity(et)}
              </option>
            ))}
          </select>

          <div className="flex items-center gap-2">
            <select
              value={datePreset}
              onChange={(e) => {
                setDatePreset(e.target.value as DatePreset);
                setPage(0);
              }}
              aria-label="Filter by time range"
              className="h-9 flex-1 rounded-lg border border-slate-300 bg-white px-2.5 text-xs text-slate-700 focus:border-indigo-500 focus:outline-none"
            >
              <option value="ALL">All Time</option>
              <option value="TODAY">Today</option>
              <option value="7D">Last 7 Days</option>
              <option value="30D">Last 30 Days</option>
              <option value="OLDER_30D">Older than 30d</option>
            </select>
            {hasFilters && (
              <button
                type="button"
                onClick={clearFilters}
                className="h-9 shrink-0 rounded-lg border border-slate-300 bg-white px-2.5 text-xs font-medium text-slate-600 hover:bg-slate-50"
              >
                Clear
              </button>
            )}
          </div>
        </div>
      </div>

      {/* Table */}
      <div className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-sm">
        <div className="overflow-x-auto">
          <table className="w-full min-w-[980px] border-collapse text-left text-sm">
            <thead>
              <tr className="border-b border-slate-200 bg-slate-50/80 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                <th className="px-4 py-3">When</th>
                <th className="px-4 py-3">Who &amp; Department</th>
                <th className="px-4 py-3">Operation</th>
                <th className="px-4 py-3">Entity</th>
                <th className="px-4 py-3">What Changed / Summary</th>
                <th className="px-4 py-3 text-right">Details</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {logsQuery.isError ? (
                <tr>
                  <td colSpan={6} className="px-4 py-8 text-xs text-red-600">
                    {logsQuery.error instanceof Error
                      ? logsQuery.error.message
                      : 'Failed to load audit logs.'}
                  </td>
                </tr>
              ) : logsQuery.isLoading ? (
                <tr>
                  <td colSpan={6} className="px-4 py-10 text-center text-xs text-slate-500">
                    Loading audit logs...
                  </td>
                </tr>
              ) : logs.length === 0 ? (
                <tr>
                  <td colSpan={6} className="px-4 py-10 text-center text-xs text-slate-500">
                    No audit records match your filters.
                  </td>
                </tr>
              ) : (
                logs.map((log) => {
                  const details = parseDetails(log.detailsJson);
                  const summary = buildSummary(details);
                  const actionStyle =
                    ACTION_STYLES[log.action] ?? 'border-slate-200 bg-slate-100 text-slate-700';
                  return (
                    <tr key={log.id} className="hover:bg-slate-50/70 transition-colors">
                      <td className="px-4 py-3 text-xs whitespace-nowrap">
                        <div className="flex items-center gap-1.5 font-medium text-slate-800">
                          <Clock className="h-3.5 w-3.5 text-slate-400" />
                          <span>{formatRelative(log.createdAt)}</span>
                        </div>
                        <div className="mt-0.5 text-[11px] text-slate-400">
                          {new Date(log.createdAt).toLocaleString()}
                        </div>
                      </td>

                      <td className="px-4 py-3 text-xs">
                        <div className="flex flex-wrap items-center gap-1.5">
                          <span className="font-semibold text-slate-900">
                            {log.actorName || (log.actorRole === 'SYSTEM' ? 'System' : 'Unknown User')}
                          </span>
                          {log.actorRole && (
                            <span className="rounded border border-slate-200 bg-slate-100 px-1.5 py-0.5 text-[10px] font-semibold text-slate-600">
                              {log.actorRole}
                            </span>
                          )}
                        </div>
                        <div className="mt-0.5 flex flex-wrap items-center gap-1.5 text-[11px] text-slate-500">
                          {log.actorLogin && <span className="font-mono">@{log.actorLogin}</span>}
                          {log.departmentName && (
                            <span className="inline-flex items-center gap-1 rounded bg-slate-100 px-1.5 py-0.5 text-[10px] font-medium text-slate-600">
                              <Building2 className="h-2.5 w-2.5" />
                              {log.departmentName}
                            </span>
                          )}
                        </div>
                      </td>

                      <td className="px-4 py-3">
                        <span
                          className={`inline-flex items-center rounded-full border px-2.5 py-0.5 text-[11px] font-bold ${actionStyle}`}
                        >
                          {log.action}
                        </span>
                      </td>

                      <td className="px-4 py-3 text-xs">
                        <div className="font-semibold text-slate-800">
                          {prettifyEntity(log.entityType)}
                        </div>
                        <div
                          className="mt-0.5 max-w-[160px] truncate font-mono text-[11px] text-slate-400"
                          title={log.entityId}
                        >
                          {log.entityId}
                        </div>
                      </td>

                      <td className="px-4 py-3 text-xs">
                        <div className="max-w-[300px] truncate text-slate-700" title={summary}>
                          {summary}
                        </div>
                      </td>

                      <td className="px-4 py-3 text-right">
                        <button
                          type="button"
                          onClick={() => setSelectedLog(log)}
                          className="inline-flex h-7 items-center gap-1 rounded-lg border border-slate-200 bg-white px-2.5 text-xs font-medium text-slate-700 hover:bg-slate-100"
                        >
                          <Eye className="h-3.5 w-3.5" />
                          View
                        </button>
                      </td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>

        {/* Pagination */}
        <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-200 bg-slate-50/50 px-4 py-3 text-xs text-slate-500">
          <div className="flex items-center gap-3">
            <span>
              Showing <span className="font-semibold text-slate-800">{startIdx}</span>–
              <span className="font-semibold text-slate-800">{endIdx}</span> of{' '}
              <span className="font-semibold text-slate-800">{totalElements}</span>
            </span>
            {logsQuery.dataUpdatedAt > 0 && (
              <span className="text-[11px] text-slate-400">
                Updated {new Date(logsQuery.dataUpdatedAt).toLocaleTimeString()}
              </span>
            )}
          </div>
          <div className="flex items-center gap-2">
            <select
              value={size}
              onChange={(e) => {
                setSize(Number(e.target.value));
                setPage(0);
              }}
              aria-label="Rows per page"
              className="h-7 rounded border border-slate-300 bg-white px-2 text-xs text-slate-700"
            >
              <option value={25}>25 / page</option>
              <option value={50}>50 / page</option>
              <option value={100}>100 / page</option>
            </select>
            <button
              type="button"
              disabled={page <= 0}
              onClick={() => setPage((p) => Math.max(0, p - 1))}
              className="h-7 rounded border border-slate-300 bg-white px-2.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-45"
            >
              Previous
            </button>
            <span className="px-1">
              Page {totalPages === 0 ? 0 : page + 1} of {totalPages}
            </span>
            <button
              type="button"
              disabled={page + 1 >= totalPages}
              onClick={() => setPage((p) => p + 1)}
              className="h-7 rounded border border-slate-300 bg-white px-2.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-45"
            >
              Next
            </button>
          </div>
        </div>
      </div>

      {/* Audit Detail / Diff Modal */}
      {selectedLog && selectedDetails && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-[2px]"
          role="dialog"
          aria-modal="true"
          aria-labelledby="audit-detail-title"
        >
          <div className="flex max-h-[88vh] w-full max-w-2xl flex-col overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-2xl">
            <div className="flex items-start justify-between border-b border-slate-100 px-6 py-4">
              <div>
                <div className="flex items-center gap-2">
                  <h2 id="audit-detail-title" className="text-lg font-bold text-slate-900">
                    Audit Record Details
                  </h2>
                  <span
                    className={`rounded-full border px-2.5 py-0.5 text-[11px] font-bold ${
                      ACTION_STYLES[selectedLog.action] ??
                      'border-slate-200 bg-slate-100 text-slate-700'
                    }`}
                  >
                    {selectedLog.action}
                  </span>
                </div>
                <p className="mt-0.5 text-xs text-slate-500">
                  {new Date(selectedLog.createdAt).toLocaleString()}
                </p>
              </div>
              <button
                type="button"
                onClick={() => setSelectedLog(null)}
                aria-label="Close"
                className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
              >
                <X className="h-5 w-5" />
              </button>
            </div>

            <div className="flex-1 space-y-4 overflow-y-auto px-6 py-4 text-xs">
              <div className="grid grid-cols-2 gap-3 rounded-xl border border-slate-200 bg-slate-50/70 p-3.5">
                <div>
                  <div className="text-[10px] font-bold uppercase text-slate-400">Actor</div>
                  <div className="mt-0.5 font-semibold text-slate-900">
                    {selectedLog.actorName || selectedLog.actorRole || 'System'}
                    {selectedLog.actorLogin ? ` (@${selectedLog.actorLogin})` : ''}
                  </div>
                </div>
                <div>
                  <div className="text-[10px] font-bold uppercase text-slate-400">Department</div>
                  <div className="mt-0.5 font-semibold text-slate-900">
                    {selectedLog.departmentName || '—'}
                  </div>
                </div>
                <div>
                  <div className="text-[10px] font-bold uppercase text-slate-400">Entity</div>
                  <div className="mt-0.5 font-mono text-slate-800">
                    {selectedLog.entityType} · {selectedLog.entityId}
                  </div>
                </div>
                <div>
                  <div className="text-[10px] font-bold uppercase text-slate-400">
                    Request ID / IP
                  </div>
                  <div className="mt-0.5 truncate font-mono text-slate-700">
                    {selectedLog.requestId || '—'}
                    {selectedDetails.ipAddress ? ` · ${selectedDetails.ipAddress}` : ''}
                  </div>
                </div>
              </div>

              {selectedDetails.reason && (
                <div className="rounded-lg border border-amber-200 bg-amber-50 px-3.5 py-2.5 text-amber-900">
                  <strong>Reason / Summary:</strong> {selectedDetails.reason}
                </div>
              )}

              {diffKeys.length > 0 && (
                <div>
                  <div className="mb-1.5 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                    Field Changes (Before → After)
                  </div>
                  <div className="overflow-hidden rounded-xl border border-slate-200">
                    <table className="w-full border-collapse text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 bg-slate-50 text-[10px] font-bold uppercase text-slate-500">
                          <th className="px-3 py-2">Field</th>
                          <th className="px-3 py-2">Before</th>
                          <th className="px-3 py-2">After</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {diffKeys.map((key) => (
                          <tr key={key}>
                            <td className="px-3 py-2 font-mono font-semibold text-slate-700">
                              {key}
                            </td>
                            <td className="max-w-[200px] break-all px-3 py-2 font-mono text-rose-700 bg-rose-50/40">
                              {formatValue(selectedDetails.oldValue?.[key])}
                            </td>
                            <td className="max-w-[200px] break-all px-3 py-2 font-mono text-emerald-700 bg-emerald-50/40">
                              {formatValue(selectedDetails.newValue?.[key])}
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </div>
              )}

              <div>
                <div className="mb-1.5 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                  Raw Payload JSON
                </div>
                <pre className="max-h-56 overflow-auto rounded-xl border border-slate-200 bg-slate-900 p-3 font-mono text-[11px] text-slate-100">
                  {selectedDetails.raw
                    ? JSON.stringify(selectedDetails.raw, null, 2)
                    : selectedLog.detailsJson || 'null'}
                </pre>
              </div>
            </div>

            <div className="flex justify-end border-t border-slate-200 px-6 py-3">
              <button
                type="button"
                onClick={() => setSelectedLog(null)}
                className="h-9 rounded-lg bg-slate-800 px-4 text-xs font-semibold text-white hover:bg-slate-900"
              >
                Close
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Purge > 30 Days Confirmation Modal */}
      {showPurgeModal && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/50 p-4 backdrop-blur-[2px]"
          role="dialog"
          aria-modal="true"
          aria-labelledby="purge-modal-title"
        >
          <div className="w-full max-w-md rounded-2xl border border-slate-200 bg-white shadow-2xl">
            <div className="flex items-start justify-between border-b border-slate-100 px-5 py-4">
              <h2 id="purge-modal-title" className="text-base font-bold text-slate-900">
                Purge Expired Audit Logs
              </h2>
              <button
                type="button"
                onClick={() => setShowPurgeModal(false)}
                disabled={purging}
                aria-label="Close"
                className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
              >
                <X className="h-4 w-4" />
              </button>
            </div>
            <div className="space-y-3 px-5 py-4 text-sm">
              <p className="text-slate-700">
                Permanently delete{' '}
                <strong className="text-rose-700">{stats?.olderThan30Days ?? 0}</strong> audit log
                record{(stats?.olderThan30Days ?? 0) === 1 ? '' : 's'} older than{' '}
                <strong>30 days</strong>?
              </p>
              <div className="rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-xs text-amber-900">
                Records from the last 30 days are strictly protected and cannot be deleted. Consider
                clicking <strong>Export CSV</strong> first to archive older logs.
              </div>
              <textarea
                value={purgeReason}
                onChange={(e) => setPurgeReason(e.target.value.slice(0, 255))}
                rows={2}
                placeholder="Optional audit note (e.g. Monthly 30-day retention cleanup)..."
                className="w-full rounded-lg border border-slate-300 px-3 py-2 text-xs text-slate-800 placeholder:text-slate-400 focus:border-indigo-500 focus:outline-none"
              />
            </div>
            <div className="flex justify-end gap-2 border-t border-slate-100 px-5 py-3">
              <button
                type="button"
                onClick={() => setShowPurgeModal(false)}
                disabled={purging}
                className="h-9 rounded-lg border border-slate-300 bg-white px-4 text-xs font-semibold text-slate-700 hover:bg-slate-50"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={() => void handlePurge()}
                disabled={purging}
                className="h-9 rounded-lg bg-rose-600 px-4 text-xs font-semibold text-white hover:bg-rose-700 disabled:opacity-50"
              >
                {purging ? 'Purging...' : 'Delete Older Than 30 Days'}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
