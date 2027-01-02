import React, { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import {
  orderApi,
  type PurchaseOrderDetailDto,
  type PurchaseOrderDto,
} from '@/lib/api/types/order';
import { ApiError, NetworkError } from '@/lib/api/client';
import { useAuth } from '@/features/iam/AuthContext';

export function PurchaseOrdersListPage(): React.JSX.Element {
  const { user } = useAuth();
  const isAdmin = user?.roles?.includes('ADMIN') ?? false;

  const [items, setItems] = useState<PurchaseOrderDto[]>([]);
  const [totalElements, setTotalElements] = useState(0);
  const [page, setPage] = useState(0);
  const pageSize = 50;

  const [searchInput, setSearchInput] = useState('');
  const [query, setQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState('ALL');

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [syncMsg, setSyncMsg] = useState<string | null>(null);
  const [, setSyncing] = useState(false);
  const [rmStatus, setRmStatus] = useState<{
    intakeEnabled: boolean;
    lastPollSuccessAt?: string | null;
    availableForImportCount?: number;
    importedCount?: number;
    openAttentionCount?: number;
  } | null>(null);

  // PO Detail Drawer state
  const [detailPo, setDetailPo] = useState<PurchaseOrderDetailDto | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<string | null>(null);

  // Cancel PO Modal state
  const [cancelTarget, setCancelTarget] = useState<PurchaseOrderDto | null>(null);
  const [cancelReason, setCancelReason] = useState('');
  const [cancelError, setCancelError] = useState<string | null>(null);
  const [cancelling, setCancelling] = useState(false);

  const loadPurchaseOrders = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await orderApi.listPurchaseOrders({
        page,
        size: pageSize,
        status: statusFilter,
        q: query,
      });
      setItems(res.items ?? []);
      setTotalElements(res.totalElements ?? 0);
    } catch (err) {
      if (err instanceof NetworkError) setError('Cannot reach the server');
      else setError(err instanceof ApiError ? err.message : 'Failed to load Purchase Orders');
    } finally {
      setLoading(false);
    }
  }, [page, pageSize, statusFilter, query]);

  useEffect(() => {
    void loadPurchaseOrders();
    orderApi
      .rmIntakeStatus()
      .then((s) => setRmStatus(s))
      .catch(() => {});
  }, [loadPurchaseOrders]);

  const handleSearchSubmit = (e: React.FormEvent): void => {
    e.preventDefault();
    setPage(0);
    setQuery(searchInput);
  };

  const handleSyncRm = async (): Promise<void> => {
    setSyncMsg(null);
    setSyncing(true);
    try {
      await orderApi.triggerRmSync().catch(() => null);
      const status = await orderApi.rmIntakeStatus();
      setRmStatus(status);
      setSyncMsg(
        status.intakeEnabled
          ? `RM sync completed. Imported: ${status.importedCount ?? 0}, Available: ${status.availableForImportCount ?? 0}.`
          : 'RM intake is currently DISABLED.',
      );
      await loadPurchaseOrders();
    } catch (err) {
      setSyncMsg(err instanceof ApiError ? err.message : 'RM sync failed');
    } finally {
      setSyncing(false);
    }
  };

  const handleOpenDetail = async (poId: string): Promise<void> => {
    setDetailLoading(true);
    setDetailError(null);
    setDetailPo(null);
    try {
      const detail = await orderApi.getPurchaseOrderDetail(poId);
      setDetailPo(detail);
    } catch (err) {
      setDetailError(err instanceof ApiError ? err.message : 'Failed to load PO details');
    } finally {
      setDetailLoading(false);
    }
  };

  const handleCancelSubmit = async (e: React.FormEvent): Promise<void> => {
    e.preventDefault();
    if (!cancelTarget) return;
    const trimmed = cancelReason.trim();
    if (trimmed.length <= 10) {
      setCancelError('Cancellation reason must be more than 10 characters.');
      return;
    }
    setCancelling(true);
    setCancelError(null);
    try {
      await orderApi.cancelPurchaseOrder(cancelTarget.id, trimmed);
      setCancelTarget(null);
      setCancelReason('');
      await loadPurchaseOrders();
    } catch (err) {
      setCancelError(err instanceof ApiError ? err.message : 'Failed to cancel Purchase Order');
    } finally {
      setCancelling(false);
    }
  };

  const totalPages = Math.max(1, Math.ceil(totalElements / pageSize));

  return (
    <div className="w-full p-6 space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <p className="text-[11px] font-bold uppercase tracking-wider text-primary">
            2. Intake &amp; Orders
          </p>
          <h1 className="text-2xl font-bold text-on-surface">Purchase Orders</h1>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={handleSyncRm}
            className="px-3 py-2 rounded-lg bg-surface-container-high text-xs font-semibold text-on-surface"
          >
            Sync from RM
          </button>
          <Link
            to="/orders/purchase-orders/edit"
            className="px-4 py-2 rounded-lg bg-primary-container text-on-primary font-semibold text-sm"
          >
            + New PO / SC
          </Link>
        </div>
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
          placeholder="Search PO or SC number..."
          className="flex-1 min-w-[200px] h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs"
        />
        <select
          aria-label="Filter by status"
          value={statusFilter}
          onChange={(e) => {
            setPage(0);
            setStatusFilter(e.target.value);
          }}
          className="h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs font-medium"
        >
          <option value="ALL">All Statuses</option>
          <option value="ACTIVE">ACTIVE</option>
          <option value="CANCELLED">CANCELLED</option>
        </select>
        <button
          type="submit"
          className="h-9 px-4 rounded-lg bg-primary-container text-on-primary text-xs font-semibold"
        >
          Search
        </button>
        {(query || statusFilter !== 'ALL') && (
          <button
            type="button"
            onClick={() => {
              setSearchInput('');
              setQuery('');
              setStatusFilter('ALL');
              setPage(0);
            }}
            className="h-9 px-3 rounded-lg bg-surface-container-high text-xs font-semibold text-on-surface"
          >
            Clear
          </button>
        )}
      </form>

      {/* RM Sync Status Bar */}
      {rmStatus && (
        <div className="px-4 py-2.5 rounded-xl border border-outline-variant/40 bg-surface-container-low flex flex-wrap items-center justify-between gap-2 text-xs">
          <div className="flex items-center gap-2">
            <span
              className={`px-2 py-0.5 rounded-full font-semibold ${
                rmStatus.intakeEnabled
                  ? 'bg-secondary-container text-on-secondary-container'
                  : 'bg-surface-container-high text-on-surface-variant'
              }`}
            >
              RM Intake: {rmStatus.intakeEnabled ? 'ENABLED' : 'DISABLED'}
            </span>
            <span className="text-on-surface-variant">
              Last Sync:{' '}
              {rmStatus.lastPollSuccessAt
                ? new Date(rmStatus.lastPollSuccessAt).toLocaleString()
                : 'Never'}
            </span>
          </div>
          <div className="flex items-center gap-3 text-on-surface-variant">
            <span>Imported: <strong className="text-on-surface">{rmStatus.importedCount ?? 0}</strong></span>
            <span>Available: <strong className="text-on-surface">{rmStatus.availableForImportCount ?? 0}</strong></span>
            <span>Attention: <strong className="text-on-surface">{rmStatus.openAttentionCount ?? 0}</strong></span>
          </div>
        </div>
      )}

      {syncMsg && (
        <div className="p-3 rounded-lg bg-secondary-container text-on-secondary-container text-xs font-medium">
          {syncMsg}
        </div>
      )}
      {loading && <div className="text-sm text-on-surface-variant">Loading Purchase Orders...</div>}
      {error && (
        <div className="p-3 rounded-lg bg-error-container text-on-error-container text-xs font-medium">{error}</div>
      )}

      {!loading && !error && items.length === 0 && (
        <div className="p-6 rounded-xl border border-outline-variant/40 bg-surface-container-lowest text-sm text-on-surface-variant">
          No Purchase Orders found.
        </div>
      )}

      <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
        {items.map((po) => (
          <div
            key={po.id}
            className="p-5 rounded-xl border border-outline-variant/40 bg-surface-container-lowest flex flex-col justify-between gap-4"
          >
            <div>
              <div className="flex items-center gap-2">
                <span className="font-bold text-base text-on-surface">{po.poNumber}</span>
                <span
                  className={`px-2 py-0.5 rounded-full text-[11px] font-semibold ${
                    po.status === 'CANCELLED'
                      ? 'bg-error-container text-on-error-container'
                      : 'bg-secondary-container text-on-secondary-container'
                  }`}
                >
                  {po.status}
                </span>
                {typeof po.sizeCardCount === 'number' && (
                  <span className="text-xs text-on-surface-variant">
                    {po.sizeCardCount} SC{po.sizeCardCount === 1 ? '' : 's'}
                  </span>
                )}
              </div>
              {po.customerName && (
                <div className="text-xs text-on-surface-variant mt-0.5">{po.customerName}</div>
              )}
            </div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => void handleOpenDetail(po.id)}
                className="px-3 py-1.5 rounded-lg bg-primary-container text-on-primary text-xs font-semibold"
              >
                Open
              </button>
              {isAdmin && po.status === 'ACTIVE' && (
                <button
                  type="button"
                  onClick={() => {
                    setCancelTarget(po);
                    setCancelReason('');
                    setCancelError(null);
                  }}
                  className="px-3 py-1.5 rounded-lg bg-error-container text-on-error-container text-xs font-semibold"
                >
                  Cancel PO
                </button>
              )}
            </div>
          </div>
        ))}
      </div>

      {/* Pagination */}
      {!loading && totalElements > 0 && (
        <div className="flex items-center justify-between pt-2 text-xs text-on-surface-variant">
          <span>
            Page {page + 1} of {totalPages} ({totalElements} total)
          </span>
          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={page === 0}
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

      {/* PO Detail Drawer */}
      {(detailLoading || detailError || detailPo) && (
        <div className="fixed inset-0 z-50 flex justify-end bg-black/30 backdrop-blur-[1px]">
          <div className="w-full max-w-lg bg-surface-container-lowest h-full shadow-2xl border-l border-outline-variant/40 flex flex-col">
            <div className="px-6 py-4 border-b border-outline-variant/30 flex items-center justify-between bg-surface-container-low">
              <div>
                <h2 className="text-base font-bold text-on-surface">
                  {detailPo ? `PO ${detailPo.poNumber}` : 'Purchase Order Details'}
                </h2>
                {detailPo && (
                  <p className="text-xs text-on-surface-variant">
                    Status: {detailPo.status} • {detailPo.sizeCards?.length ?? 0} Size Cards
                  </p>
                )}
              </div>
              <div className="flex items-center gap-2">
                {detailPo && detailPo.status === 'ACTIVE' && (
                  <Link
                    to={`/orders/purchase-orders/edit?poId=${detailPo.id}`}
                    className="px-3 py-1 rounded-lg bg-primary-container text-on-primary text-xs font-semibold"
                  >
                    + Add SC
                  </Link>
                )}
                <button
                  type="button"
                  onClick={() => {
                    setDetailPo(null);
                    setDetailError(null);
                  }}
                  className="px-2.5 py-1 rounded-lg bg-surface-container-high text-xs font-semibold"
                >
                  Close
                </button>
              </div>
            </div>
            <div className="p-6 flex-1 overflow-y-auto space-y-3">
              {detailLoading && <div className="text-xs text-on-surface-variant">Loading Size Cards...</div>}
              {detailError && (
                <div className="p-3 rounded-lg bg-error-container text-on-error-container text-xs">{detailError}</div>
              )}
              {detailPo && detailPo.sizeCards?.length === 0 && (
                <div className="text-xs text-on-surface-variant">No Size Cards under this PO yet.</div>
              )}
              {detailPo?.sizeCards?.map((sc) => (
                <div
                  key={sc.id}
                  className="p-3 rounded-xl border border-outline-variant/40 bg-surface-container-low flex items-center justify-between"
                >
                  <div>
                    <div className="flex items-center gap-2">
                      <span className="font-bold text-sm text-on-surface">{sc.scNumber}</span>
                      <span className="px-2 py-0.5 rounded-full text-[10px] font-semibold bg-secondary-container text-on-secondary-container">
                        {sc.status}
                      </span>
                    </div>
                    <div className="text-xs text-on-surface-variant mt-0.5">
                      {sc.productCount} product{sc.productCount === 1 ? '' : 's'}
                      {sc.source ? ` • Source: ${sc.source}` : ''}
                    </div>
                  </div>
                  <div className="flex items-center gap-2">
                    {sc.status === 'DRAFT_INTAKE' && (
                      <Link
                        to={`/orders/purchase-orders/edit?poId=${detailPo.id}&scId=${sc.id}`}
                        className="px-3 py-1.5 rounded-lg bg-surface-container-high text-xs font-semibold text-on-surface"
                      >
                        Edit SC
                      </Link>
                    )}
                    <Link
                      to={`/orders/size-cards/details?scId=${sc.id}`}
                      className="px-3 py-1.5 rounded-lg bg-primary-container text-on-primary text-xs font-semibold"
                    >
                      Open SC
                    </Link>
                  </div>
                </div>
              ))}
            </div>
          </div>
        </div>
      )}

      {/* Cancel PO Modal */}
      {cancelTarget && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/30 backdrop-blur-[1px] p-4">
          <form
            onSubmit={handleCancelSubmit}
            className="w-full max-w-md bg-surface-container-lowest rounded-2xl border border-outline-variant/40 shadow-2xl p-6 space-y-4"
          >
            <h3 className="text-base font-bold text-on-surface">
              Cancel Purchase Order {cancelTarget.poNumber}
            </h3>
            <p className="text-xs text-on-surface-variant">
              Please provide a cancellation reason (more than 10 characters).
            </p>
            <textarea
              rows={3}
              value={cancelReason}
              onChange={(e) => setCancelReason(e.target.value)}
              placeholder="Enter reason for cancelling this PO..."
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs"
            />
            {cancelError && (
              <div className="p-2.5 rounded-lg bg-error-container text-on-error-container text-xs">{cancelError}</div>
            )}
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setCancelTarget(null)}
                className="px-4 py-2 rounded-lg bg-surface-container-high text-xs font-semibold"
              >
                Close
              </button>
              <button
                type="submit"
                disabled={cancelling}
                className="px-4 py-2 rounded-lg bg-error text-on-error text-xs font-bold disabled:opacity-50"
              >
                {cancelling ? 'Cancelling...' : 'Confirm Cancel PO'}
              </button>
            </div>
          </form>
        </div>
      )}
    </div>
  );
}
