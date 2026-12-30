import React, { useCallback, useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { ApiError, NetworkError } from '@/lib/api/client';
import { traceabilityApi, type ScTraceSummary } from '@/lib/api/traceability';
import { formatIst, scStatusBadgeClass } from './traceabilityUtils';

export function PieceTraceScListPage(): React.JSX.Element {
  const [searchParams, setSearchParams] = useSearchParams();
  const initialQ = searchParams.get('q') ?? '';
  const initialStatus = searchParams.get('status') ?? 'ALL';
  const initialSource = searchParams.get('source') ?? 'ALL';
  const initialPage = Number.parseInt(searchParams.get('page') ?? '0', 10) || 0;

  const [searchInput, setSearchInput] = useState(initialQ);
  const [items, setItems] = useState<ScTraceSummary[]>([]);
  const [totalElements, setTotalElements] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const pageSize = 30;

  const updateParams = (updates: Record<string, string | null>): void => {
    const next = new URLSearchParams(searchParams);
    for (const [k, v] of Object.entries(updates)) {
      if (!v || v === 'ALL' || (k === 'page' && v === '0')) next.delete(k);
      else next.set(k, v);
    }
    setSearchParams(next, { replace: true });
  };

  const load = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await traceabilityApi.listScs({
        q: initialQ,
        status: initialStatus,
        source: initialSource,
        page: initialPage,
        size: pageSize,
      });
      setItems(res.items ?? []);
      setTotalElements(res.totalElements ?? 0);
      setTotalPages(Math.max(1, res.totalPages ?? 1));
    } catch (err) {
      if (err instanceof NetworkError) setError('Cannot reach the server');
      else setError(err instanceof ApiError ? err.message : 'Failed to load Size Cards');
    } finally {
      setLoading(false);
    }
  }, [initialQ, initialStatus, initialSource, initialPage]);

  useEffect(() => {
    void load();
  }, [load]);

  const handleSearchSubmit = (e: React.FormEvent): void => {
    e.preventDefault();
    updateParams({ q: searchInput.trim() || null, page: '0' });
  };

  return (
    <div className="w-full p-6 space-y-5">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <p className="text-[11px] font-bold uppercase tracking-wider text-primary">
            Read-Only Audit &amp; Verification
          </p>
          <h1 className="text-2xl font-bold text-on-surface">Piece Traceability</h1>
          <p className="text-xs text-on-surface-variant mt-0.5">
            Drill down from Size Card → Product → Individual Piece to inspect every operation, operator &amp; QC value, rework, exception, and upcoming step.
          </p>
        </div>
        <div className="text-xs text-on-surface-variant">
          {totalElements} Size Card{totalElements === 1 ? '' : 's'}
        </div>
      </div>

      {/* Filters */}
      <form
        onSubmit={handleSearchSubmit}
        className="flex flex-wrap items-center gap-2 p-3 rounded-xl border border-outline-variant/40 bg-surface-container-lowest"
      >
        <input
          type="text"
          value={searchInput}
          onChange={(e) => setSearchInput(e.target.value)}
          placeholder="Search SC number or PO number..."
          className="flex-1 min-w-[220px] h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs"
        />
        <select
          aria-label="Filter by SC status"
          value={initialStatus}
          onChange={(e) => updateParams({ status: e.target.value, page: '0' })}
          className="h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs font-medium"
        >
          <option value="ALL">All Statuses</option>
          <option value="ACTIVE">ACTIVE</option>
          <option value="COMPLETED">COMPLETED</option>
          <option value="DRAFT_INTAKE">DRAFT_INTAKE</option>
          <option value="CANCELLED">CANCELLED</option>
          <option value="ARCHIVED">ARCHIVED</option>
        </select>
        <select
          aria-label="Filter by source"
          value={initialSource}
          onChange={(e) => updateParams({ source: e.target.value, page: '0' })}
          className="h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs font-medium"
        >
          <option value="ALL">All Sources</option>
          <option value="RM">RM</option>
          <option value="MANUAL">MANUAL</option>
          <option value="EXCEL">EXCEL</option>
        </select>
        <button
          type="submit"
          className="h-9 px-4 rounded-lg bg-primary-container text-on-primary text-xs font-semibold"
        >
          Search
        </button>
        {(initialQ || initialStatus !== 'ALL' || initialSource !== 'ALL') && (
          <button
            type="button"
            onClick={() => {
              setSearchInput('');
              updateParams({ q: null, status: null, source: null, page: '0' });
            }}
            className="h-9 px-3 rounded-lg border border-outline-variant/50 text-xs font-medium text-on-surface-variant hover:bg-surface-container-low"
          >
            Clear
          </button>
        )}
      </form>

      {error && (
        <div className="p-3 rounded-lg bg-error-container text-on-error-container text-xs font-medium">
          {error}
        </div>
      )}

      <div className="rounded-xl border border-outline-variant/40 bg-surface-container-lowest overflow-x-auto">
        {loading ? (
          <div className="p-8 text-center text-sm text-on-surface-variant">Loading Size Cards...</div>
        ) : items.length === 0 ? (
          <div className="p-8 text-center text-sm text-on-surface-variant">
            No Size Cards match your current filters.
          </div>
        ) : (
          <table className="min-w-full divide-y divide-outline-variant/30 text-xs">
            <thead className="bg-surface-container-low text-on-surface-variant uppercase tracking-wide text-[10px]">
              <tr>
                <th className="px-4 py-3 text-left">SC Number</th>
                <th className="px-4 py-3 text-left">PO Number</th>
                <th className="px-4 py-3 text-left">Status</th>
                <th className="px-4 py-3 text-left">Source</th>
                <th className="px-4 py-3 text-right">Products</th>
                <th className="px-4 py-3 text-right">Pieces</th>
                <th className="px-4 py-3 text-right">Completed</th>
                <th className="px-4 py-3 text-right">Hold / Failed</th>
                <th className="px-4 py-3 text-right">Flagged Issues</th>
                <th className="px-4 py-3 text-left">Created (IST)</th>
                <th className="px-4 py-3 text-right">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-outline-variant/25">
              {items.map((sc) => (
                <tr key={sc.id} className="hover:bg-surface-container-low/60 transition-colors">
                  <td className="px-4 py-3 font-mono font-bold whitespace-nowrap">
                    <Link to={`/orders/traceability/${sc.id}`} className="text-primary hover:underline">
                      {sc.scNumber}
                    </Link>
                  </td>
                  <td className="px-4 py-3 font-mono text-on-surface-variant whitespace-nowrap">
                    {sc.poNumber || '—'}
                  </td>
                  <td className="px-4 py-3 whitespace-nowrap">
                    <span className={`px-2 py-0.5 rounded-full text-[10px] font-bold border ${scStatusBadgeClass(sc.status)}`}>
                      {sc.status}
                    </span>
                  </td>
                  <td className="px-4 py-3 whitespace-nowrap">
                    <span className="px-2 py-0.5 rounded bg-surface-container-high text-on-surface-variant text-[10px] font-semibold">
                      {sc.source}
                    </span>
                  </td>
                  <td className="px-4 py-3 text-right font-semibold">{sc.productCount}</td>
                  <td className="px-4 py-3 text-right font-semibold">{sc.pieceCount}</td>
                  <td className="px-4 py-3 text-right text-emerald-700 font-semibold">{sc.completedPieces}</td>
                  <td className="px-4 py-3 text-right">
                    {sc.failedOrHoldPieces > 0 ? (
                      <span className="px-2 py-0.5 rounded-full bg-rose-100 text-rose-800 border border-rose-200 font-bold text-[10px]">
                        {sc.failedOrHoldPieces}
                      </span>
                    ) : (
                      <span className="text-on-surface-variant">0</span>
                    )}
                  </td>
                  <td className="px-4 py-3 text-right">
                    {sc.issuePieces > 0 ? (
                      <span className="px-2 py-0.5 rounded-full bg-amber-100 text-amber-900 border border-amber-200 font-bold text-[10px]">
                        {sc.issuePieces} piece{sc.issuePieces === 1 ? '' : 's'}
                      </span>
                    ) : (
                      <span className="text-on-surface-variant">0</span>
                    )}
                  </td>
                  <td className="px-4 py-3 text-on-surface-variant whitespace-nowrap">
                    {formatIst(sc.createdAt)}
                  </td>
                  <td className="px-4 py-3 text-right whitespace-nowrap">
                    <Link
                      to={`/orders/traceability/${sc.id}`}
                      className="inline-flex items-center gap-1 px-3 py-1.5 rounded-lg bg-primary-container text-on-primary text-[11px] font-semibold hover:opacity-90"
                    >
                      Open →
                    </Link>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {/* Pagination */}
      {totalPages > 1 && (
        <div className="flex items-center justify-between text-xs">
          <span className="text-on-surface-variant">
            Page {initialPage + 1} of {totalPages}
          </span>
          <div className="flex gap-2">
            <button
              type="button"
              disabled={initialPage <= 0}
              onClick={() => updateParams({ page: String(initialPage - 1) })}
              className="px-3 py-1.5 rounded-lg border border-outline-variant/50 bg-surface-container-lowest disabled:opacity-40"
            >
              Previous
            </button>
            <button
              type="button"
              disabled={initialPage + 1 >= totalPages}
              onClick={() => updateParams({ page: String(initialPage + 1) })}
              className="px-3 py-1.5 rounded-lg border border-outline-variant/50 bg-surface-container-lowest disabled:opacity-40"
            >
              Next
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
