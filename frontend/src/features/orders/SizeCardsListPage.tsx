import React, { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { orderApi, type SizeCardDto } from '@/lib/api/types/order';
import { ApiError, NetworkError } from '@/lib/api/client';

export function SizeCardsListPage(): React.JSX.Element {
  const [items, setItems] = useState<SizeCardDto[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    orderApi
      .listSizeCards(0, 50)
      .then((res) => {
        if (active) setItems(res.items ?? []);
      })
      .catch((err) => {
        if (!active) return;
        if (err instanceof NetworkError) setError('Cannot reach the server');
        else setError(err instanceof ApiError ? err.message : 'Failed to load Size Cards');
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, []);

  return (
    <div className="space-y-5 max-w-6xl">
      <div className="flex items-center justify-between">
        <div>
          <p className="text-[11px] font-bold uppercase tracking-wider text-primary">
            Size Card Intake • Source: RM | Manual
          </p>
          <h1 className="text-2xl font-bold text-on-surface">Size Cards (SC)</h1>
        </div>
        <Link
          to="/orders/purchase-orders/edit"
          className="px-4 py-2 rounded-lg bg-primary-container text-on-primary font-semibold text-sm"
        >
          + New PO / SC
        </Link>
      </div>

      {loading && <div className="text-sm text-on-surface-variant">Loading Size Cards...</div>}
      {error && (
        <div className="p-3 rounded-lg bg-error-container text-on-error-container text-xs font-medium">{error}</div>
      )}

      {!loading && !error && items.length === 0 && (
        <div className="p-6 rounded-xl border border-outline-variant/40 bg-surface-container-lowest text-sm text-on-surface-variant">
          No Size Cards found yet. Create one via <strong>+ New PO / SC</strong> or sync from RM.
        </div>
      )}

      <div className="space-y-3">
        {items.map((sc) => (
          <div
            key={sc.id}
            className="p-4 rounded-xl border border-outline-variant/40 bg-surface-container-lowest flex items-center justify-between"
          >
            <div>
              <div className="flex items-center gap-2">
                <span className="font-bold text-base text-on-surface">{sc.scNumber}</span>
                <span className="px-2 py-0.5 rounded-full text-[11px] font-semibold bg-secondary-container text-on-secondary-container">
                  {sc.status}
                </span>
              </div>
            </div>
            <Link
              to={`/orders/size-cards/details?scId=${sc.id}`}
              className="px-3 py-1.5 rounded-lg bg-surface-container-high text-xs font-semibold text-on-surface"
            >
              Open {sc.scNumber}
            </Link>
          </div>
        ))}
      </div>
    </div>
  );
}
