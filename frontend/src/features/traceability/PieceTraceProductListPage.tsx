import React, { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ApiError, NetworkError } from '@/lib/api/client';
import { traceabilityApi, type ScTraceDetail } from '@/lib/api/traceability';
import { TraceExportMenu } from './TraceExportMenu';
import { formatIst, scStatusBadgeClass } from './traceabilityUtils';

export function PieceTraceProductListPage(): React.JSX.Element {
  const { scId = '' } = useParams();
  const [data, setData] = useState<ScTraceDetail | null>(null);
  const [search, setSearch] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    if (!scId) return;
    setLoading(true);
    setError(null);
    try {
      const res = await traceabilityApi.getScDetail(scId);
      setData(res);
    } catch (err) {
      if (err instanceof NetworkError) setError('Cannot reach the server');
      else setError(err instanceof ApiError ? err.message : 'Failed to load SC products');
    } finally {
      setLoading(false);
    }
  }, [scId]);

  useEffect(() => {
    void load();
  }, [load]);

  const filteredProducts = (data?.products ?? []).filter((p) => {
    const q = search.trim().toLowerCase();
    if (!q) return true;
    return p.productName.toLowerCase().includes(q);
  });

  return (
    <div className="w-full p-6 space-y-5">
      {/* Back + Breadcrumb */}
      <div className="flex flex-wrap items-center gap-3">
        <Link
          to="/orders/traceability"
          className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-outline-variant/50 bg-surface-container-lowest hover:bg-surface-container-low text-xs font-semibold text-on-surface transition-colors"
        >
          <span className="material-symbols-outlined text-[16px]">arrow_back</span>
          <span>Back</span>
        </Link>
        <nav aria-label="Breadcrumb" className="flex flex-wrap items-center gap-1.5 text-xs text-on-surface-variant">
          <Link to="/orders/traceability" className="hover:text-primary hover:underline font-medium">
            Piece Traceability
          </Link>
          <span>/</span>
          <span className="font-semibold text-on-surface">
            SC {data?.sc.scNumber ?? '...'}
          </span>
        </nav>
      </div>

      {/* Header */}
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <h1 className="text-2xl font-bold text-on-surface">
              SC {data?.sc.scNumber ?? '—'}
            </h1>
            {data && (
              <>
                <span className={`px-2.5 py-0.5 rounded-full text-[11px] font-bold border ${scStatusBadgeClass(data.sc.status)}`}>
                  {data.sc.status}
                </span>
                <span className="px-2 py-0.5 rounded bg-surface-container-high text-on-surface-variant text-[10px] font-semibold">
                  {data.sc.source}
                </span>
              </>
            )}
          </div>
          {data && (
            <p className="text-xs text-on-surface-variant">
              PO: <span className="font-mono font-semibold">{data.sc.poNumber || '—'}</span>
              {' • '}Created: {formatIst(data.sc.createdAt)}
              {' • '}{data.sc.productCount} product{data.sc.productCount === 1 ? '' : 's'}
              {' • '}{data.sc.pieceCount} piece{data.sc.pieceCount === 1 ? '' : 's'}
            </p>
          )}
        </div>

        {data && (
          <div className="flex flex-wrap items-center gap-3">
            <Link
              to={`/orders/size-cards/details?scId=${data.sc.id}`}
              className="px-3 py-1.5 rounded-lg border border-outline-variant/50 text-xs font-semibold text-on-surface hover:bg-surface-container-low"
            >
              Open Size Card
            </Link>
            <TraceExportMenu
              scope="sc"
              id={data.sc.id}
              label="Export SC"
              fallbackFilename={`trace_sc_${data.sc.scNumber}`}
            />
          </div>
        )}
      </div>

      {/* KPI Strip */}
      {data && (
        <div className="grid grid-cols-2 sm:grid-cols-4 gap-3">
          <div className="p-3.5 rounded-xl border border-outline-variant/40 bg-surface-container-lowest">
            <div className="text-[10px] font-bold uppercase text-on-surface-variant">Total Pieces</div>
            <div className="text-2xl font-bold text-on-surface mt-0.5">{data.sc.pieceCount}</div>
          </div>
          <div className="p-3.5 rounded-xl border border-emerald-200 bg-emerald-50/50">
            <div className="text-[10px] font-bold uppercase text-emerald-700">Completed</div>
            <div className="text-2xl font-bold text-emerald-800 mt-0.5">{data.sc.completedPieces}</div>
          </div>
          <div className="p-3.5 rounded-xl border border-rose-200 bg-rose-50/50">
            <div className="text-[10px] font-bold uppercase text-rose-700">Hold / Failed / Scrap</div>
            <div className="text-2xl font-bold text-rose-800 mt-0.5">{data.sc.failedOrHoldPieces}</div>
          </div>
          <div className="p-3.5 rounded-xl border border-amber-200 bg-amber-50/50">
            <div className="text-[10px] font-bold uppercase text-amber-800">Flagged Pieces</div>
            <div className="text-2xl font-bold text-amber-900 mt-0.5">{data.sc.issuePieces}</div>
          </div>
        </div>
      )}

      {/* Search */}
      <div className="flex flex-wrap items-center gap-2">
        <input
          type="text"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Filter products in this SC..."
          className="w-full sm:w-80 h-9 px-3 rounded-lg bg-surface-container-lowest border border-outline-variant/50 text-xs"
        />
      </div>

      {error && (
        <div className="p-3 rounded-lg bg-error-container text-on-error-container text-xs font-medium">
          {error}
        </div>
      )}

      <div className="rounded-xl border border-outline-variant/40 bg-surface-container-lowest overflow-x-auto">
        {loading ? (
          <div className="p-8 text-center text-sm text-on-surface-variant">Loading products...</div>
        ) : filteredProducts.length === 0 ? (
          <div className="p-8 text-center text-sm text-on-surface-variant">
            No products found in this Size Card.
          </div>
        ) : (
          <table className="min-w-full divide-y divide-outline-variant/30 text-xs">
            <thead className="bg-surface-container-low text-on-surface-variant uppercase tracking-wide text-[10px]">
              <tr>
                <th className="px-4 py-3 text-left">Product</th>
                <th className="px-4 py-3 text-right">Order Qty</th>
                <th className="px-4 py-3 text-right">Pieces</th>
                <th className="px-4 py-3 text-right">Steps</th>
                <th className="px-4 py-3 text-right">Completed</th>
                <th className="px-4 py-3 text-right">In Progress</th>
                <th className="px-4 py-3 text-right">Hold / Reject</th>
                <th className="px-4 py-3 text-right">Scrapped</th>
                <th className="px-4 py-3 text-right">Replacements</th>
                <th className="px-4 py-3 text-right">Issues</th>
                <th className="px-4 py-3 text-right">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-outline-variant/25">
              {filteredProducts.map((p) => (
                <tr key={p.scProductId} className="hover:bg-surface-container-low/60 transition-colors">
                  <td className="px-4 py-3 font-bold text-on-surface">
                    <Link
                      to={`/orders/traceability/${scId}/products/${p.scProductId}`}
                      className="text-primary hover:underline"
                    >
                      {p.productName}
                    </Link>
                  </td>
                  <td className="px-4 py-3 text-right font-semibold">{p.quantity}</td>
                  <td className="px-4 py-3 text-right font-semibold">{p.pieceCount}</td>
                  <td className="px-4 py-3 text-right text-on-surface-variant">{p.stepCount}</td>
                  <td className="px-4 py-3 text-right text-emerald-700 font-semibold">{p.completedPieces}</td>
                  <td className="px-4 py-3 text-right text-blue-700 font-semibold">{p.inProgressPieces}</td>
                  <td className="px-4 py-3 text-right">
                    {p.failedOrHoldPieces > 0 ? (
                      <span className="px-2 py-0.5 rounded-full bg-rose-100 text-rose-800 border border-rose-200 text-[10px] font-bold">
                        {p.failedOrHoldPieces}
                      </span>
                    ) : '0'}
                  </td>
                  <td className="px-4 py-3 text-right text-on-surface-variant">{p.scrappedPieces}</td>
                  <td className="px-4 py-3 text-right">
                    {p.replacementPieces > 0 ? (
                      <span className="px-2 py-0.5 rounded-full bg-purple-100 text-purple-800 border border-purple-200 text-[10px] font-bold">
                        {p.replacementPieces}
                      </span>
                    ) : '0'}
                  </td>
                  <td className="px-4 py-3 text-right">
                    {p.issueCount > 0 ? (
                      <span className="px-2 py-0.5 rounded-full bg-amber-100 text-amber-900 border border-amber-200 text-[10px] font-bold">
                        {p.issueCount}
                      </span>
                    ) : '0'}
                  </td>
                  <td className="px-4 py-3 text-right whitespace-nowrap">
                    <Link
                      to={`/orders/traceability/${scId}/products/${p.scProductId}`}
                      className="inline-flex items-center gap-1 px-3 py-1.5 rounded-lg bg-primary-container text-on-primary text-[11px] font-semibold hover:opacity-90"
                    >
                      View Pieces →
                    </Link>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
