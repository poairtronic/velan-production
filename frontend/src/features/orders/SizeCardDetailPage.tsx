import React, { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';
import { apiRequest, ApiError, NetworkError } from '@/lib/api/client';
import { orderApi } from '@/lib/api/types/order';
import { useAuth } from '@/features/iam/AuthContext';

interface StageCounts {
  awaitingMaterial?: number;
  inProduction?: number;
  waiting?: number;
  qc?: number;
  vendor?: number;
  completed?: number;
}

interface ScProductRow {
  id: string;
  productName: string;
  quantity: number;
  materialIssued?: boolean;
  materialIssuedByRm?: boolean;
  totalIssuedQty?: number;
  requestedQty?: number;
  hasRmRevision?: boolean;
  stageCounts?: StageCounts;
  currentOperations?: string[];
}

interface ScDetailDto {
  id: string;
  scNumber: string;
  poNumber?: string;
  status: string;
  source?: string;
  hasRmRevision?: boolean;
  products?: ScProductRow[];
  scProducts?: ScProductRow[];
  lines?: ScProductRow[];
}

export function SizeCardDetailPage(): React.JSX.Element {
  const { user } = useAuth();
  const isAdmin = user?.roles?.includes('ADMIN') ?? false;
  const isPm = user?.roles?.includes('PM') ?? false;
  const canManageProduction = isPm || isAdmin;
  const canMarkRmIssued =
    isPm ||
    isAdmin ||
    (user?.roles?.includes('QC') ?? false) ||
    (user?.roles?.includes('OPERATOR') ?? false);
  const navigate = useNavigate();

  const [searchParams] = useSearchParams();
  const scId = searchParams.get('scId') ?? '';

  const [sc, setSc] = useState<ScDetailDto | null>(null);
  const [readyToStart, setReadyToStart] = useState(false);
  const [startReasons, setStartReasons] = useState<string[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [starting, setStarting] = useState(false);

  // Cancel SC Modal
  const [cancelModalOpen, setCancelModalOpen] = useState(false);
  const [cancelReason, setCancelReason] = useState('');
  const [cancelError, setCancelError] = useState<string | null>(null);
  const [cancelling, setCancelling] = useState(false);

  const load = useCallback(async () => {
    if (!scId) {
      setError('Missing scId query parameter');
      setLoading(false);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      const [scRes, readinessRes, materialRes] = await Promise.all([
        apiRequest<ScDetailDto>(`/api/v1/size-cards/${scId}`),
        orderApi.getStartReadiness(scId).catch(() => ({
          ready: false,
          readyToStart: false,
          headerReasons: ['Could not verify start readiness'],
          products: [],
        })),
        orderApi.getMaterialStatus(scId).catch(() => ({ products: [] })),
      ]);
      const matMap = new Map(
        (materialRes.products ?? []).map((m) => [m.scProductId, m]),
      );
      const mergeRows = (rows?: ScProductRow[]): ScProductRow[] | undefined =>
        rows?.map((r) => {
          const mat = matMap.get(r.id);
          const issued = mat?.status === 'ISSUED';
          return {
            ...r,
            materialIssued: Boolean(r.materialIssued) || issued,
            materialIssuedByRm: Boolean(r.materialIssuedByRm) || (issued && mat?.source === 'RM'),
          };
        });
      const mergedSc: ScDetailDto = { ...scRes };
      const mergedProducts = mergeRows(scRes.products);
      const mergedScProducts = mergeRows(scRes.scProducts);
      const mergedLines = mergeRows(scRes.lines);
      if (mergedProducts !== undefined) mergedSc.products = mergedProducts;
      if (mergedScProducts !== undefined) mergedSc.scProducts = mergedScProducts;
      if (mergedLines !== undefined) mergedSc.lines = mergedLines;

      setSc(mergedSc);
      setReadyToStart(Boolean(readinessRes.ready ?? readinessRes.readyToStart));
      const collectedReasons: string[] = [...(readinessRes.headerReasons ?? [])];
      for (const pr of readinessRes.products ?? []) {
        if (!pr.ready && pr.reasons.length > 0) {
          collectedReasons.push(`${pr.productName}: ${pr.reasons.join('; ')}`);
        }
      }
      setStartReasons(collectedReasons);
    } catch (err) {
      if (err instanceof NetworkError) setError('Cannot reach the server');
      else setError(err instanceof ApiError ? err.message : 'Failed to load Size Card details');
    } finally {
      setLoading(false);
    }
  }, [scId]);

  useEffect(() => {
    void load();
  }, [load]);

  const handleMaterialIssued = async (scProductId: string): Promise<void> => {
    setNotice(null);
    setError(null);
    try {
      await orderApi.markMaterialIssued(scId, scProductId);
      setNotice('Material marked as issued.');
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to mark material issued');
    }
  };

  const handleStartProduction = async (): Promise<void> => {
    setNotice(null);
    setError(null);
    setStarting(true);
    try {
      await orderApi.startProduction(scId, (sc as { version?: number } | null)?.version ?? 0);
      setNotice('Production started. Pieces generated.');
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to start production');
    } finally {
      setStarting(false);
    }
  };

  const handleCancelSubmit = async (e: React.FormEvent): Promise<void> => {
    e.preventDefault();
    const trimmed = cancelReason.trim();
    if (trimmed.length <= 10) {
      setCancelError('Cancellation reason must be more than 10 characters.');
      return;
    }
    setCancelling(true);
    setCancelError(null);
    try {
      await orderApi.cancelSizeCard(scId, trimmed);
      setCancelModalOpen(false);
      navigate('/orders/size-cards');
    } catch (err) {
      setCancelError(err instanceof ApiError ? err.message : 'Failed to cancel Size Card');
    } finally {
      setCancelling(false);
    }
  };

  const productRows = sc ? (sc.products ?? sc.scProducts ?? sc.lines ?? []) : [];
  const isProductFullyIssued = (p: ScProductRow): boolean => {
    if (p.materialIssued || p.materialIssuedByRm) return true;
    if (typeof p.totalIssuedQty === 'number' && typeof p.requestedQty === 'number' && p.requestedQty > 0 && p.totalIssuedQty >= p.requestedQty) {
      return true;
    }
    const scCounts = p.stageCounts;
    const released = scCounts
      ? (scCounts.inProduction ?? 0) + (scCounts.waiting ?? 0) + (scCounts.qc ?? 0) + (scCounts.vendor ?? 0) + (scCounts.completed ?? 0)
      : 0;
    return p.quantity > 0 && released >= p.quantity;
  };
  const issuedCount = productRows.filter(isProductFullyIssued).length;
  const materialBadge =
    productRows.length === 0
      ? null
      : issuedCount === 0
        ? 'Pending RM Issued'
        : issuedCount < productRows.length
          ? 'Partially Issued'
          : 'RM Issued';

  return (
    <div className="w-full p-6 space-y-5">
      {/* Breadcrumb & Header */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <div className="text-[11px] font-bold uppercase tracking-wider text-primary flex items-center gap-1.5">
            <Link to="/orders/size-cards" className="hover:underline">
              Size Cards
            </Link>
            <span>/</span>
            <span>{sc ? sc.scNumber : '...'}</span>
          </div>
          <div className="flex items-center gap-2 mt-1">
            <h1 className="text-2xl font-bold text-on-surface">
              {sc ? sc.scNumber : 'Size Card Details'}
            </h1>
            {sc && (
              <>
                <span className="px-2.5 py-0.5 rounded-full text-xs font-semibold bg-secondary-container text-on-secondary-container">
                  {sc.status}
                </span>
                {sc.source && (
                  <span className="px-2.5 py-0.5 rounded-full text-xs font-semibold bg-surface-container-high text-on-surface">
                    {sc.source}
                  </span>
                )}
                {sc.status === 'DRAFT_INTAKE' && (
                  <span
                    className={`px-2.5 py-0.5 rounded-full text-xs font-semibold ${
                      readyToStart
                        ? 'bg-secondary-container text-on-secondary-container'
                        : 'bg-surface-container-high text-on-surface-variant'
                    }`}
                  >
                    {readyToStart ? 'Ready to Start' : 'Not Ready to Start'}
                  </span>
                )}
                {materialBadge && (
                  <span
                    className={`px-2.5 py-0.5 rounded-full text-xs font-semibold ${
                      materialBadge === 'RM Issued'
                        ? 'bg-secondary-container text-on-secondary-container'
                        : 'bg-surface-container-high text-on-surface-variant'
                    }`}
                  >
                    {materialBadge}
                  </span>
                )}
                {sc.hasRmRevision && (
                  <span className="px-2.5 py-0.5 rounded-full text-xs font-semibold bg-error-container text-on-error-container">
                    RM Revision Flagged
                  </span>
                )}
              </>
            )}
          </div>
        </div>

        <div className="flex items-center gap-2">
          <Link
            to={`/engineering/design-inputs?scId=${scId}`}
            className="px-3 py-2 rounded-lg bg-surface-container-high text-xs font-semibold text-on-surface"
          >
            Engineering &amp; Design Inputs
          </Link>
          {sc?.status === 'ACTIVE' && (
            <Link
              to="/execution/pm-board"
              className="px-3 py-2 rounded-lg bg-secondary-container text-on-secondary-container text-xs font-semibold"
            >
              View on Shop Floor
            </Link>
          )}
          {canManageProduction && sc?.status === 'DRAFT_INTAKE' && (
            <button
              type="button"
              disabled={!readyToStart || issuedCount < productRows.length || starting}
              onClick={() => void handleStartProduction()}
              title={
                !readyToStart
                  ? 'All products must have a startable template and confirmed design'
                  : issuedCount < productRows.length
                    ? 'Mark RM Issued for all products before starting production'
                    : 'Start production and generate pieces'
              }
              className="px-4 py-2 rounded-lg bg-primary-container text-on-primary text-xs font-semibold disabled:opacity-40"
            >
              {starting ? 'Starting...' : 'Start Production'}
            </button>
          )}
          {isAdmin && sc && sc.status !== 'CANCELLED' && (
            <button
              type="button"
              onClick={() => {
                setCancelReason('');
                setCancelError(null);
                setCancelModalOpen(true);
              }}
              className="px-4 py-2 rounded-lg bg-error-container text-on-error-container text-xs font-semibold"
            >
              Cancel SC
            </button>
          )}
        </div>
      </div>

      {notice && (
        <div className="p-3 rounded-lg bg-secondary-container text-on-secondary-container text-xs font-medium">
          {notice}
        </div>
      )}
      {sc?.status === 'DRAFT_INTAKE' && !readyToStart && startReasons.length > 0 && (
        <div className="p-3 rounded-lg bg-surface-container-high border border-outline-variant/40 text-on-surface text-xs">
          <div className="font-semibold mb-1">Cannot start production yet:</div>
          <ul className="list-disc list-inside space-y-0.5 text-on-surface-variant">
            {startReasons.map((r, i) => (
              <li key={i}>{r}</li>
            ))}
          </ul>
        </div>
      )}
      {loading && <div className="text-sm text-on-surface-variant">Loading Size Card...</div>}
      {error && (
        <div className="p-3 rounded-lg bg-error-container text-on-error-container text-xs font-medium">{error}</div>
      )}

      {sc && (
        <div className="space-y-3">
          {productRows.length === 0 ? (
            <div className="p-6 rounded-xl border border-outline-variant/40 bg-surface-container-lowest text-sm text-on-surface-variant">
              No products found in this Size Card.
            </div>
          ) : (
            productRows.map((prod) => {
              const scCounts = prod.stageCounts;
              return (
                <div
                  key={prod.id}
                  className="p-4 rounded-xl border border-outline-variant/40 bg-surface-container-lowest space-y-3"
                >
                  <div className="flex flex-wrap items-center justify-between gap-3">
                    <div>
                      <div className="flex items-center gap-2">
                        <span className="font-bold text-sm text-on-surface">{prod.productName}</span>
                        {prod.hasRmRevision && (
                          <span className="px-2 py-0.5 rounded-full text-[10px] font-semibold bg-error-container text-on-error-container">
                            RM Revision
                          </span>
                        )}
                      </div>
                      <div className="text-xs text-on-surface-variant mt-0.5">
                        Qty: {prod.quantity} NOS • Material:{' '}
                        <span className="font-semibold">
                          {prod.materialIssuedByRm || prod.materialIssued
                            ? typeof prod.totalIssuedQty === 'number' && typeof prod.requestedQty === 'number' && prod.requestedQty > 0 && prod.totalIssuedQty > 0 && prod.totalIssuedQty < prod.requestedQty
                              ? `Partially issued (${Math.floor(prod.totalIssuedQty)} of ${Math.floor(prod.requestedQty)})`
                              : 'Issued'
                            : typeof prod.totalIssuedQty === 'number' && typeof prod.requestedQty === 'number' && prod.requestedQty > 0 && prod.totalIssuedQty > 0
                              ? prod.totalIssuedQty < prod.requestedQty
                                ? `Partially issued (${Math.floor(prod.totalIssuedQty)} of ${Math.floor(prod.requestedQty)})`
                                : 'Issued'
                              : 'Not issued'}
                        </span>
                      </div>
                    </div>

                    {canMarkRmIssued && !isProductFullyIssued(prod) && (
                      <button
                        type="button"
                        onClick={() => void handleMaterialIssued(prod.id)}
                        className="px-3 py-1.5 rounded-lg bg-secondary-container text-on-secondary-container text-xs font-semibold"
                      >
                        Mark RM Issued
                      </button>
                    )}
                  </div>

                  {/* Stage Breakdown */}
                  <div className="grid grid-cols-3 sm:grid-cols-6 gap-2 text-center">
                    <div className="p-2 rounded-lg bg-surface-container-low">
                      <div className="text-[10px] text-on-surface-variant">Awaiting Mat.</div>
                      <div className="text-xs font-bold">{scCounts?.awaitingMaterial ?? 0}</div>
                    </div>
                    <div className="p-2 rounded-lg bg-surface-container-low">
                      <div className="text-[10px] text-on-surface-variant">In Production</div>
                      <div className="text-xs font-bold">{scCounts?.inProduction ?? 0}</div>
                    </div>
                    <div className="p-2 rounded-lg bg-surface-container-low">
                      <div className="text-[10px] text-on-surface-variant">Waiting</div>
                      <div className="text-xs font-bold">{scCounts?.waiting ?? 0}</div>
                    </div>
                    <div className="p-2 rounded-lg bg-surface-container-low">
                      <div className="text-[10px] text-on-surface-variant">QC</div>
                      <div className="text-xs font-bold">{scCounts?.qc ?? 0}</div>
                    </div>
                    <div className="p-2 rounded-lg bg-surface-container-low">
                      <div className="text-[10px] text-on-surface-variant">Vendor</div>
                      <div className="text-xs font-bold">{scCounts?.vendor ?? 0}</div>
                    </div>
                    <div className="p-2 rounded-lg bg-surface-container-low">
                      <div className="text-[10px] text-on-surface-variant">Completed</div>
                      <div className="text-xs font-bold">{scCounts?.completed ?? 0}</div>
                    </div>
                  </div>

                  {prod.currentOperations && prod.currentOperations.length > 0 && (
                    <div className="text-xs text-on-surface-variant">
                      Current Operations: <span className="font-medium text-on-surface">{prod.currentOperations.join(', ')}</span>
                    </div>
                  )}
                </div>
              );
            })
          )}
        </div>
      )}

      {/* Cancel SC Modal */}
      {cancelModalOpen && sc && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/30 backdrop-blur-[1px] p-4">
          <form
            onSubmit={handleCancelSubmit}
            className="w-full max-w-md bg-surface-container-lowest rounded-2xl border border-outline-variant/40 shadow-2xl p-6 space-y-4"
          >
            <h3 className="text-base font-bold text-on-surface">Cancel Size Card {sc.scNumber}</h3>
            <p className="text-xs text-on-surface-variant">
              Please provide a cancellation reason (more than 10 characters).
            </p>
            <textarea
              rows={3}
              value={cancelReason}
              onChange={(e) => setCancelReason(e.target.value)}
              placeholder="Enter reason for cancelling this Size Card..."
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs"
            />
            {cancelError && (
              <div className="p-2.5 rounded-lg bg-error-container text-on-error-container text-xs">{cancelError}</div>
            )}
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setCancelModalOpen(false)}
                className="px-4 py-2 rounded-lg bg-surface-container-high text-xs font-semibold"
              >
                Close
              </button>
              <button
                type="submit"
                disabled={cancelling}
                className="px-4 py-2 rounded-lg bg-error text-on-error text-xs font-bold disabled:opacity-50"
              >
                {cancelling ? 'Cancelling...' : 'Confirm Cancel SC'}
              </button>
            </div>
          </form>
        </div>
      )}
    </div>
  );
}
