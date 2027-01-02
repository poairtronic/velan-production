import React, { useCallback, useEffect, useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { ApiError, NetworkError } from '@/lib/api/client';
import {
  traceabilityApi,
  type PieceTraceSummary,
  type ProductTraceSummary,
  type ScTraceSummary,
} from '@/lib/api/traceability';
import { TraceExportMenu } from './TraceExportMenu';
import { formatIst, pieceStatusBadgeClass, stepStatusBadgeClass } from './traceabilityUtils';

export function PieceTracePieceListPage(): React.JSX.Element {
  const { scId = '', scProductId = '' } = useParams();
  const [searchParams, setSearchParams] = useSearchParams();

  const q = searchParams.get('q') ?? '';
  const statusFilter = searchParams.get('status') ?? 'ALL';
  const issuesOnly = searchParams.get('issuesOnly') === 'true';

  const [sc, setSc] = useState<ScTraceSummary | null>(null);
  const [product, setProduct] = useState<ProductTraceSummary | null>(null);
  const [pieces, setPieces] = useState<PieceTraceSummary[]>([]);
  const [searchInput, setSearchInput] = useState(q);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const updateParams = (updates: Record<string, string | null>): void => {
    const next = new URLSearchParams(searchParams);
    for (const [k, v] of Object.entries(updates)) {
      if (!v || v === 'ALL' || v === 'false') next.delete(k);
      else next.set(k, v);
    }
    setSearchParams(next, { replace: true });
  };

  const load = useCallback(async () => {
    if (!scId || !scProductId) return;
    setLoading(true);
    setError(null);
    try {
      const [scRes, piecesRes] = await Promise.all([
        traceabilityApi.getScDetail(scId),
        traceabilityApi.listPieces(scProductId, { q, status: statusFilter, issuesOnly }),
      ]);
      setSc(scRes.sc);
      setProduct(scRes.products.find((p) => p.scProductId === scProductId) ?? null);
      setPieces(piecesRes);
    } catch (err) {
      if (err instanceof NetworkError) setError('Cannot reach the server');
      else setError(err instanceof ApiError ? err.message : 'Failed to load pieces');
    } finally {
      setLoading(false);
    }
  }, [scId, scProductId, q, statusFilter, issuesOnly]);

  useEffect(() => {
    void load();
  }, [load]);

  const handleSearch = (e: React.FormEvent): void => {
    e.preventDefault();
    updateParams({ q: searchInput.trim() || null });
  };

  return (
    <div className="w-full p-6 space-y-5">
      {/* Back + Breadcrumb */}
      <div className="flex flex-wrap items-center gap-3">
        <Link
          to={`/orders/traceability/${scId}`}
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
          <Link to={`/orders/traceability/${scId}`} className="hover:text-primary hover:underline font-medium">
            SC {sc?.scNumber ?? '...'}
          </Link>
          <span>/</span>
          <span className="font-semibold text-on-surface">
            {product?.productName ?? 'Product'}
          </span>
        </nav>
      </div>

      {/* Header */}
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-on-surface">
            {product?.productName ?? 'Product Pieces'}
          </h1>
          <p className="text-xs text-on-surface-variant mt-0.5">
            SC {sc?.scNumber ?? '—'}
            {product && ` • Order Qty: ${product.quantity} • ${product.pieceCount} piece(s) generated • ${product.stepCount} template step(s)`}
          </p>
        </div>

        <TraceExportMenu
          scope="product"
          id={scProductId}
          label="Export Product"
          fallbackFilename={`trace_product_${sc?.scNumber ?? 'sc'}_${product?.productName ?? 'product'}`}
        />
      </div>

      {/* Filters */}
      <form
        onSubmit={handleSearch}
        className="flex flex-wrap items-center gap-2 p-3 rounded-xl border border-outline-variant/40 bg-surface-container-lowest"
      >
        <input
          type="text"
          value={searchInput}
          onChange={(e) => setSearchInput(e.target.value)}
          placeholder="Search serial number (e.g. JIG FEET - 1)..."
          className="flex-1 min-w-[220px] h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs"
        />
        <select
          aria-label="Filter by piece status"
          value={statusFilter}
          onChange={(e) => updateParams({ status: e.target.value })}
          className="h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs font-medium"
        >
          <option value="ALL">All Piece Statuses</option>
          <option value="COMPLETED">COMPLETED</option>
          <option value="IN_PRODUCTION">IN_PRODUCTION</option>
          <option value="IN_PRODUCTION_REWORK">IN_PRODUCTION_REWORK</option>
          <option value="IN_PRODUCTION_EXTRA_PROCESS">IN_PRODUCTION_EXTRA_PROCESS</option>
          <option value="ON_HOLD_QC_FAILED">ON_HOLD_QC_FAILED</option>
          <option value="AWAITING_MATERIAL">AWAITING_MATERIAL</option>
          <option value="AWAITING_REPLACEMENT_RELEASE">AWAITING_REPLACEMENT_RELEASE</option>
          <option value="REJECTED">REJECTED</option>
          <option value="SCRAPPED">SCRAPPED</option>
          <option value="CANCELLED">CANCELLED</option>
        </select>
        <label className="inline-flex items-center gap-2 h-9 px-3 rounded-lg border border-outline-variant/50 bg-surface-container-low text-xs font-semibold cursor-pointer select-none">
          <input
            type="checkbox"
            checked={issuesOnly}
            onChange={(e) => updateParams({ issuesOnly: e.target.checked ? 'true' : null })}
            className="accent-rose-600"
          />
          <span>Issues Only</span>
        </label>
        <button
          type="submit"
          className="h-9 px-4 rounded-lg bg-primary-container text-on-primary text-xs font-semibold"
        >
          Search
        </button>
        {(q || statusFilter !== 'ALL' || issuesOnly) && (
          <button
            type="button"
            onClick={() => {
              setSearchInput('');
              updateParams({ q: null, status: null, issuesOnly: null });
            }}
            className="h-9 px-3 rounded-lg border border-outline-variant/50 text-xs text-on-surface-variant"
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
          <div className="p-8 text-center text-sm text-on-surface-variant">Loading pieces...</div>
        ) : pieces.length === 0 ? (
          <div className="p-8 text-center text-sm text-on-surface-variant">
            {issuesOnly
              ? 'No pieces with flagged issues for this product.'
              : 'No pieces generated yet for this product.'}
          </div>
        ) : (
          <table className="min-w-full divide-y divide-outline-variant/30 text-xs">
            <thead className="bg-surface-container-low text-on-surface-variant uppercase tracking-wide text-[10px]">
              <tr>
                <th className="px-4 py-3 text-left">Piece</th>
                <th className="px-4 py-3 text-left">Stage</th>
                <th className="px-4 py-3 text-left">Status</th>
                <th className="px-4 py-3 text-center">Steps</th>
                <th className="px-4 py-3 text-left">Current Step</th>
                <th className="px-4 py-3 text-left">Data</th>
                <th className="px-4 py-3 text-left">Issue Flags</th>
                <th className="px-4 py-3 text-left">Last Activity (IST)</th>
                <th className="px-4 py-3 text-right">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-outline-variant/25">
              {pieces.map((p) => {
                const hasIssue = p.hasFail || p.hasOot || p.hasException || p.hasRework || p.hasExtraOrAdhoc;
                return (
                  <tr
                    key={p.pieceId}
                    className={`transition-colors ${
                      p.hasFail || p.hasException
                        ? 'bg-rose-50/35 hover:bg-rose-50/65'
                        : p.hasOot || p.hasRework
                          ? 'bg-amber-50/35 hover:bg-amber-50/65'
                          : 'hover:bg-surface-container-low/60'
                    }`}
                  >
                    <td className="px-4 py-3">
                      <div className="flex flex-wrap items-center gap-2">
                        <Link
                          to={`/orders/traceability/pieces/${p.pieceId}`}
                          className="font-bold text-primary hover:underline"
                        >
                          {p.displayLabel}
                        </Link>
                        {p.isReplacement && (
                          <span className="px-1.5 py-0.5 rounded bg-purple-100 text-purple-800 border border-purple-200 text-[9px] font-bold uppercase">
                            Replacement
                          </span>
                        )}
                      </div>
                      {p.displayLabel !== p.serialNumber && (
                        <div className="text-[10px] font-mono text-on-surface-variant">{p.serialNumber}</div>
                      )}
                    </td>
                    <td className="px-4 py-3 whitespace-nowrap">
                      {p.stageLabel ? (
                        <span className="px-2 py-0.5 rounded-full text-[10px] font-bold bg-surface-container text-on-surface border border-outline-variant/50">
                          {p.stageLabel}
                        </span>
                      ) : (
                        <span className="text-on-surface-variant">—</span>
                      )}
                    </td>
                    <td className="px-4 py-3 whitespace-nowrap">
                      <span className={`px-2 py-0.5 rounded-full text-[10px] font-bold border ${pieceStatusBadgeClass(p.status)}`}>
                        {p.status}
                      </span>
                    </td>
                    <td className="px-4 py-3 text-center font-mono font-semibold whitespace-nowrap">
                      {p.completedSteps} / {p.totalSteps}
                    </td>
                    <td className="px-4 py-3 whitespace-nowrap">
                      {p.currentStepName ? (
                        <div className="flex items-center gap-1.5">
                          <span className="font-medium text-on-surface">{p.currentStepName}</span>
                          {p.currentOpStatus && (
                            <span className={`px-1.5 py-0.5 rounded text-[9px] font-bold border ${stepStatusBadgeClass(p.currentOpStatus)}`}>
                              {p.currentOpStatus}
                            </span>
                          )}
                        </div>
                      ) : (
                        <span className="text-on-surface-variant">Not started</span>
                      )}
                    </td>
                    <td className="px-4 py-3 whitespace-nowrap">
                      <div className="flex flex-wrap gap-1">
                        {p.hasDynamicSpecs ? (
                          <span className="px-1.5 py-0.5 rounded bg-sky-100 text-sky-800 border border-sky-200 text-[9px] font-bold">
                            EXCEL SPEC
                          </span>
                        ) : (
                          <span className="px-1.5 py-0.5 rounded bg-slate-100 text-slate-600 border border-slate-200 text-[9px] font-semibold">
                            STATIC
                          </span>
                        )}
                        {p.hasQcValues && (
                          <span className="px-1.5 py-0.5 rounded bg-emerald-100 text-emerald-800 border border-emerald-200 text-[9px] font-bold">
                            QC DATA
                          </span>
                        )}
                      </div>
                    </td>
                    <td className="px-4 py-3">
                      {hasIssue ? (
                        <div className="flex flex-wrap gap-1">
                          {p.hasFail && (
                            <span className="px-1.5 py-0.5 rounded bg-rose-100 text-rose-800 border border-rose-300 text-[9px] font-bold">
                              FAIL
                            </span>
                          )}
                          {p.hasOot && (
                            <span className="px-1.5 py-0.5 rounded bg-amber-100 text-amber-900 border border-amber-300 text-[9px] font-bold">
                              OOT
                            </span>
                          )}
                          {p.hasException && (
                            <span className="px-1.5 py-0.5 rounded bg-red-100 text-red-900 border border-red-300 text-[9px] font-bold">
                              NCR
                            </span>
                          )}
                          {p.hasRework && (
                            <span className="px-1.5 py-0.5 rounded bg-orange-100 text-orange-900 border border-orange-300 text-[9px] font-bold">
                              REWORK
                            </span>
                          )}
                          {p.hasExtraOrAdhoc && (
                            <span className="px-1.5 py-0.5 rounded bg-indigo-100 text-indigo-800 border border-indigo-200 text-[9px] font-bold">
                              EXTRA/AD-HOC
                            </span>
                          )}
                        </div>
                      ) : (
                        <span className="text-[11px] text-emerald-700 font-medium">Clean</span>
                      )}
                    </td>
                    <td className="px-4 py-3 text-on-surface-variant whitespace-nowrap">
                      {formatIst(p.lastActivityAt)}
                    </td>
                    <td className="px-4 py-3 text-right whitespace-nowrap">
                      <Link
                        to={`/orders/traceability/pieces/${p.pieceId}`}
                        className="inline-flex items-center gap-1 px-3 py-1.5 rounded-lg bg-primary-container text-on-primary text-[11px] font-semibold hover:opacity-90"
                      >
                        Open Trace →
                      </Link>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
