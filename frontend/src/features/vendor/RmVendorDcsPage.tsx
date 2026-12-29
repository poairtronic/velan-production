import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { ApiError, apiRequest } from '@/lib/api/client';
import { rmReadApi, type RmDcDto } from '@/lib/api/rmRead';

const STATUS_OPTIONS = ['ALL', 'OPEN', 'DISPATCHED', 'PARTIALLY_RETURNED', 'CLOSED'] as const;

function formatDate(iso: string | null): string {
  if (!iso) return '-';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  return d.toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' });
}

function statusBadgeClass(status: string | null): string {
  switch ((status || '').toUpperCase()) {
    case 'CLOSED':
      return 'bg-emerald-100 text-emerald-800';
    case 'PARTIALLY_RETURNED':
      return 'bg-amber-100 text-amber-900';
    case 'DISPATCHED':
      return 'bg-blue-100 text-blue-800';
    case 'OPEN':
      return 'bg-slate-200 text-slate-800';
    default:
      return 'bg-surface-container text-on-surface-variant';
  }
}

export function RmVendorDcsPage(): React.JSX.Element {
  const [dcs, setDcs] = useState<RmDcDto[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [unavailableMessage, setUnavailableMessage] = useState<string | null>(null);
  const [unavailableState, setUnavailableState] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<string>('ALL');
  const [expandedIds, setExpandedIds] = useState<Record<string, boolean>>({});
  const [linkMessage, setLinkMessage] = useState<string | null>(null);
  const [linkingKey, setLinkingKey] = useState<string | null>(null);

  const handleLinkToRequest = async (markId: string, dcItemId: string, dcNumber: string | null) => {
    setLinkingKey(`${markId}::${dcItemId}`);
    setError(null);
    setLinkMessage(null);
    try {
      await apiRequest(`/api/v1/vendor-requests/${markId}/link-dc-item`, {
        method: 'POST',
        body: { dcItemId },
      });
      setLinkMessage(`Linked DC ${dcNumber || ''} line to Production request.`);
      await loadDcs();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to link DC line');
    } finally {
      setLinkingKey(null);
    }
  };

  const loadDcs = useCallback(async () => {
    setIsLoading(true);
    setError(null);
    setUnavailableMessage(null);
    setUnavailableState(null);
    try {
      const params: { q?: string; status?: string } = {};
      if (search.trim()) params.q = search.trim();
      if (statusFilter !== 'ALL') params.status = statusFilter;
      const data = await rmReadApi.listDcs(params);
      if (!data.available) {
        setDcs([]);
        setUnavailableState(data.state);
        setUnavailableMessage(data.message || 'RM Type 1 DCs are currently unavailable.');
      } else {
        setDcs(data.items || []);
      }
    } catch (err) {
      setDcs([]);
      setError(err instanceof ApiError ? err.message : 'Failed to load RM Type 1 DCs');
    } finally {
      setIsLoading(false);
    }
  }, [search, statusFilter]);

  useEffect(() => {
    void loadDcs();
  }, [loadDcs]);

  const stats = useMemo(() => {
    let lines = 0;
    let totalSent = 0;
    let totalReceived = 0;
    let totalQcPassed = 0;
    let totalQcRejected = 0;
    for (const dc of dcs) {
      for (const line of dc.items || []) {
        lines += 1;
        totalSent += line.qtySent;
        totalReceived += line.actualReceivedQty;
        totalQcPassed += line.qcPassedQty;
        totalQcRejected += line.qcRejectedQty;
      }
    }
    return { dcCount: dcs.length, lines, totalSent, totalReceived, totalQcPassed, totalQcRejected };
  }, [dcs]);

  const getKey = (dc: RmDcDto, idx: number) => dc.id || `${dc.dcNumber ?? 'dc'}-${idx}`;

  const toggleExpand = (key: string) => {
    setExpandedIds((prev) => ({ ...prev, [key]: !prev[key] }));
  };

  const expandAll = () => {
    const next: Record<string, boolean> = {};
    dcs.forEach((dc, idx) => {
      next[getKey(dc, idx)] = true;
    });
    setExpandedIds(next);
  };

  const collapseAll = () => {
    setExpandedIds({});
  };

  const shouldAutoExpand = Boolean(search.trim()) || dcs.length <= 10;

  return (
    <div className="p-6 space-y-5">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <div className="flex items-center gap-2">
            <h1 className="text-2xl font-bold text-on-surface">RM Vendor DCs</h1>
            <span className="px-2 py-0.5 text-xs font-semibold rounded-full bg-surface-container-high text-on-surface-variant">
              Read-only · Type 1
            </span>
          </div>
          <p className="text-sm text-on-surface-variant mt-1">
            Live view of RM Type 1 (PRODUCTION_PROCESS_OUTWARD) delivery challans. Received shows RM&apos;s{' '}
            <code className="text-xs font-mono">actualReceivedQty</code>.
          </p>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={expandAll}
            disabled={dcs.length === 0}
            className="px-3 py-2 rounded-lg border border-outline-variant/60 text-xs font-semibold hover:bg-surface-container-low disabled:opacity-50"
          >
            Expand All
          </button>
          <button
            type="button"
            onClick={collapseAll}
            disabled={dcs.length === 0}
            className="px-3 py-2 rounded-lg border border-outline-variant/60 text-xs font-semibold hover:bg-surface-container-low disabled:opacity-50"
          >
            Collapse All
          </button>
          <button
            type="button"
            onClick={() => void loadDcs()}
            disabled={isLoading}
            className="px-4 py-2 rounded-lg bg-secondary text-on-secondary text-sm font-semibold hover:opacity-90 disabled:opacity-60"
          >
            {isLoading ? 'Refreshing...' : 'Refresh'}
          </button>
        </div>
      </div>

      {unavailableMessage && (
        <div
          role="alert"
          className={`p-4 rounded-lg border text-sm ${
            unavailableState === 'DISABLED'
              ? 'bg-amber-50 border-amber-200 text-amber-900'
              : 'bg-red-50 border-red-200 text-red-800'
          }`}
        >
          <span className="font-semibold">
            {unavailableState === 'DISABLED' ? 'RM Integration Disabled: ' : 'RM Unavailable: '}
          </span>
          {unavailableMessage}
        </div>
      )}

      {error && (
        <div role="alert" className="p-4 rounded-lg bg-red-50 border border-red-200 text-red-800 text-sm">
          {error}
        </div>
      )}

      {linkMessage && (
        <div className="p-4 rounded-lg bg-emerald-50 border border-emerald-200 text-emerald-800 text-sm">
          {linkMessage}
        </div>
      )}

      <div className="grid grid-cols-2 sm:grid-cols-6 gap-3">
        <SummaryCard label="DCs" value={stats.dcCount} />
        <SummaryCard label="Product Lines" value={stats.lines} />
        <SummaryCard label="Sent" value={stats.totalSent} />
        <SummaryCard label="Received" value={stats.totalReceived} />
        <SummaryCard label="QC Passed" value={stats.totalQcPassed} />
        <SummaryCard label="QC Rejected" value={stats.totalQcRejected} highlight={stats.totalQcRejected > 0} />
      </div>

      <div className="flex flex-wrap items-center gap-3">
        <input
          type="text"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Search DC number, vendor, SC #, product, process..."
          className="w-full sm:w-96 px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50 text-sm"
        />
        <select
          value={statusFilter}
          onChange={(e) => setStatusFilter(e.target.value)}
          aria-label="Filter by status"
          className="px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50 text-sm"
        >
          {STATUS_OPTIONS.map((opt) => (
            <option key={opt} value={opt}>
              {opt === 'ALL' ? 'All Statuses' : opt.replaceAll('_', ' ')}
            </option>
          ))}
        </select>
      </div>

      <div className="bg-surface-container-lowest rounded-xl border border-outline-variant/40 overflow-x-auto">
        {isLoading ? (
          <div className="p-8 text-center text-sm text-on-surface-variant">Loading RM Type 1 DCs...</div>
        ) : dcs.length === 0 ? (
          <div className="p-8 text-center text-sm text-on-surface-variant">
            {unavailableMessage ? 'No DCs shown while RM is unavailable.' : 'No Type 1 DCs found.'}
          </div>
        ) : (
          <table className="min-w-full divide-y divide-outline-variant/30 text-sm">
            <thead className="bg-surface-container-low text-on-surface-variant text-xs uppercase tracking-wide">
              <tr>
                <th className="px-3 py-3 text-left font-semibold w-10"></th>
                <th className="px-3 py-3 text-left font-semibold">DC Number</th>
                <th className="px-3 py-3 text-left font-semibold">Vendor</th>
                <th className="px-3 py-3 text-left font-semibold">Date</th>
                <th className="px-3 py-3 text-left font-semibold">Process</th>
                <th className="px-3 py-3 text-left font-semibold">Status</th>
                <th className="px-3 py-3 text-left font-semibold">Products</th>
                <th className="px-3 py-3 text-right font-semibold">Sent</th>
                <th className="px-3 py-3 text-right font-semibold" title="RM actualReceivedQty">
                  Received
                </th>
                <th className="px-3 py-3 text-right font-semibold">QC Passed</th>
                <th className="px-3 py-3 text-right font-semibold">QC Rejected</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-outline-variant/20">
              {dcs.map((dc, idx) => {
                const key = getKey(dc, idx);
                const lines = dc.items || [];
                const isExpanded = expandedIds[key] ?? shouldAutoExpand;
                const sent = lines.reduce((sum, l) => sum + l.qtySent, 0);
                const received = lines.reduce((sum, l) => sum + l.actualReceivedQty, 0);
                const qcPassed = lines.reduce((sum, l) => sum + l.qcPassedQty, 0);
                const qcRejected = lines.reduce((sum, l) => sum + l.qcRejectedQty, 0);

                return (
                  <React.Fragment key={key}>
                    <tr
                      className="hover:bg-surface-container-low/50 cursor-pointer"
                      onClick={() => toggleExpand(key)}
                    >
                      <td className="px-3 py-2.5 text-center font-mono text-xs text-on-surface-variant">
                        {lines.length > 0 ? (isExpanded ? '▾' : '▸') : ''}
                      </td>
                      <td className="px-3 py-2.5 font-mono font-bold text-secondary whitespace-nowrap">
                        {dc.dcNumber || '-'}
                      </td>
                      <td className="px-3 py-2.5 font-medium text-on-surface">{dc.vendorName || '-'}</td>
                      <td className="px-3 py-2.5 whitespace-nowrap text-on-surface-variant">
                        {formatDate(dc.date)}
                      </td>
                      <td className="px-3 py-2.5 text-on-surface-variant">{dc.processName || '-'}</td>
                      <td className="px-3 py-2.5 whitespace-nowrap">
                        <span
                          className={`px-2 py-0.5 rounded-full text-xs font-semibold ${statusBadgeClass(dc.status)}`}
                        >
                          {dc.status || '-'}
                        </span>
                      </td>
                      <td className="px-3 py-2.5 text-on-surface-variant">
                        {lines.length === 1
                          ? lines[0]?.productName || '-'
                          : `${lines.length} product line${lines.length === 1 ? '' : 's'}`}
                      </td>
                      <td className="px-3 py-2.5 text-right font-semibold tabular-nums">{sent}</td>
                      <td className="px-3 py-2.5 text-right font-semibold tabular-nums">{received}</td>
                      <td className="px-3 py-2.5 text-right tabular-nums text-emerald-700 font-medium">{qcPassed}</td>
                      <td
                        className={`px-3 py-2.5 text-right tabular-nums font-medium ${
                          qcRejected > 0 ? 'text-red-700 font-bold' : 'text-on-surface-variant'
                        }`}
                      >
                        {qcRejected}
                      </td>
                    </tr>
                    {isExpanded && lines.length > 0 && (
                      <tr className="bg-surface-container-low/40">
                        <td colSpan={11} className="px-6 py-3">
                          <table className="min-w-full text-xs border border-outline-variant/30 rounded-lg overflow-hidden bg-surface-container-lowest">
                            <thead className="bg-surface-container-low text-on-surface-variant uppercase tracking-wide">
                              <tr>
                                <th className="px-3 py-2 text-left font-semibold">SC #</th>
                                <th className="px-3 py-2 text-left font-semibold">Product</th>
                                <th className="px-3 py-2 text-right font-semibold">Sent</th>
                                <th className="px-3 py-2 text-right font-semibold" title="RM actualReceivedQty">
                                  Received
                                </th>
                                <th className="px-3 py-2 text-right font-semibold">QC Passed</th>
                                <th className="px-3 py-2 text-right font-semibold">QC Rejected</th>
                              </tr>
                            </thead>
                            <tbody className="divide-y divide-outline-variant/20">
                              {lines.map((line, lIdx) => (
                                <tr key={line.lineId || `${key}-line-${lIdx}`}>
                                  <td className="px-3 py-1.5 font-mono text-on-surface-variant whitespace-nowrap">
                                    {line.scNumber || '-'}
                                  </td>
                                  <td className="px-3 py-1.5 text-on-surface">
                                    <div>{line.productName || '-'}</div>
                                    {!line.requestId && line.unlinkedProductionProduct && (
                                      <div className="mt-1 flex flex-wrap items-center gap-1.5">
                                        <span className="px-1.5 py-0.5 rounded bg-amber-100 text-amber-900 text-[10px] font-semibold">
                                          Manual DC — not linked to a request
                                        </span>
                                        {(line.matchingRequests || []).map((cand) => {
                                          const itemId = line.dcItemId || line.lineId || '';
                                          const btnKey = `${cand.markId}::${itemId}`;
                                          return (
                                            <button
                                              key={btnKey}
                                              type="button"
                                              disabled={linkingKey === btnKey || !itemId}
                                              onClick={(e) => {
                                                e.stopPropagation();
                                                void handleLinkToRequest(cand.markId, itemId, dc.dcNumber);
                                              }}
                                              className="px-2 py-0.5 rounded bg-indigo-600 text-white text-[10px] font-semibold hover:bg-indigo-500 disabled:opacity-50"
                                            >
                                              {linkingKey === btnKey
                                                ? 'Linking...'
                                                : `Link to ${cand.operationName} (${cand.pendingQty} pend)`}
                                            </button>
                                          );
                                        })}
                                      </div>
                                    )}
                                  </td>
                                  <td className="px-3 py-1.5 text-right tabular-nums">{line.qtySent}</td>
                                  <td className="px-3 py-1.5 text-right tabular-nums font-semibold">
                                    {line.actualReceivedQty}
                                  </td>
                                  <td className="px-3 py-1.5 text-right tabular-nums text-emerald-700">
                                    {line.qcPassedQty}
                                  </td>
                                  <td
                                    className={`px-3 py-1.5 text-right tabular-nums ${
                                      line.qcRejectedQty > 0 ? 'text-red-700 font-bold' : 'text-on-surface-variant'
                                    }`}
                                  >
                                    {line.qcRejectedQty}
                                  </td>
                                </tr>
                              ))}
                            </tbody>
                          </table>
                        </td>
                      </tr>
                    )}
                  </React.Fragment>
                );
              })}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}

function SummaryCard({
  label,
  value,
  highlight = false,
}: {
  label: string;
  value: number;
  highlight?: boolean;
}): React.JSX.Element {
  return (
    <div className="bg-surface-container-lowest rounded-xl border border-outline-variant/40 px-4 py-3">
      <div className="text-xs font-medium text-on-surface-variant uppercase tracking-wide">{label}</div>
      <div className={`text-xl font-bold mt-0.5 tabular-nums ${highlight ? 'text-red-700' : 'text-on-surface'}`}>
        {value}
      </div>
    </div>
  );
}
