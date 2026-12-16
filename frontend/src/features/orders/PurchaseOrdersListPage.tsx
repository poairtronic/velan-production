import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { orderApi, type PurchaseOrderDto } from '@/lib/api/types/order';
import { ApiError, NetworkError } from '@/lib/api/client';

export function PurchaseOrdersListPage(): React.JSX.Element {
  const [items, setItems] = useState<PurchaseOrderDto[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [syncMsg, setSyncMsg] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    orderApi
      .listPurchaseOrders(0, 50)
      .then((res) => {
        if (active) setItems(res.items ?? []);
      })
      .catch((err) => {
        if (!active) return;
        if (err instanceof NetworkError) setError('Cannot reach the server');
        else setError(err instanceof ApiError ? err.message : 'Failed to load Purchase Orders');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  const handleSyncRm = async (): Promise<void> => {
    setSyncMsg(null);
    try {
      const status = await orderApi.rmIntakeStatus();
      setSyncMsg(status.intakeEnabled ? 'RM intake is enabled.' : 'RM intake is in FAKE/disabled mode.');
    } catch (err) {
      setSyncMsg(err instanceof ApiError ? err.message : 'RM sync check failed');
    }
  };

  return (
    <div className="space-y-5 max-w-6xl">
      <div className="flex items-center justify-between">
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
          No Purchase Orders found yet.
        </div>
      )}

      <div className="space-y-3">
        {items.map((po) => (
          <div
            key={po.id}
            className="p-4 rounded-xl border border-outline-variant/40 bg-surface-container-lowest flex items-center justify-between"
          >
            <div>
              <div className="flex items-center gap-2">
                <span className="font-bold text-base text-on-surface">{po.poNumber}</span>
                <span className="px-2 py-0.5 rounded-full text-[11px] font-semibold bg-secondary-container text-on-secondary-container">
                  {po.status}
                </span>
              </div>
              {po.customerName && (
                <div className="text-xs text-on-surface-variant mt-0.5">{po.customerName}</div>
              )}
            </div>
            <Link
              to={`/orders/purchase-orders/edit?poId=${po.id}`}
              className="px-3 py-1.5 rounded-lg bg-surface-container-high text-xs font-semibold text-on-surface"
            >
              Edit
            </Link>
          </div>
        ))}
      </div>
    </div>
  );
}
