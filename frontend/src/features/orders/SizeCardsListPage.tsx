import React, { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { orderApi, type SizeCardDto } from '@/lib/api/types/order';
import { ApiError, NetworkError } from '@/lib/api/client';

export function SizeCardsListPage(): React.JSX.Element {
  const [items, setItems] = useState<SizeCardDto[]>([]);
  const [totalElements, setTotalElements] = useState(0);
  const [page, setPage] = useState(0);
  const pageSize = 50;

  const [searchInput, setSearchInput] = useState('');
  const [query, setQuery] = useState('');
  const [statusFilter, setStatusFilter] = useState('ALL');
  const [sourceFilter, setSourceFilter] = useState('ALL');

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadSizeCards = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await orderApi.listSizeCards({
        page,
        size: pageSize,
        status: statusFilter,
        source: sourceFilter,
        q: query,
      });
      setItems(res.items ?? []);
      setTotalElements(res.totalElements ?? 0);
    } catch (err) {
      if (err instanceof NetworkError) setError('Cannot reach the server');
      else setError(err instanceof ApiError ? err.message : 'Failed to load Size Cards');
    } finally {
      setLoading(false);
    }
  }, [page, pageSize, statusFilter, sourceFilter, query]);

  useEffect(() => {
    void loadSizeCards();
  }, [loadSizeCards]);

  const handleSearchSubmit = (e: React.FormEvent): void => {
    e.preventDefault();
    setPage(0);
    setQuery(searchInput);
  };

  const totalPages = Math.max(1, Math.ceil(totalElements / pageSize));

  return (
    <div className="w-full p-6 space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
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

      {/* Search & Filter Bar */}
      <form
        onSubmit={handleSearchSubmit}
        className="flex flex-wrap items-center gap-2 p-3 rounded-xl border border-outline-variant/40 bg-surface-container-lowest"
      >
        <input
          type="text"
          value={searchInput}
          onChange={(e) => setSearchInput(e.target.value)}
          placeholder="Search SC number or PO number..."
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
          <option value="DRAFT_INTAKE">DRAFT_INTAKE</option>
          <option value="ACTIVE">ACTIVE</option>
          <option value="CANCELLED">CANCELLED</option>
        </select>
        <select
          aria-label="Filter by source"
          value={sourceFilter}
          onChange={(e) => {
            setPage(0);
            setSourceFilter(e.target.value);
          }}
          className="h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs font-medium"
        >
          <option value="ALL">All Sources</option>
          <option value="RM">RM</option>
          <option value="MANUAL">MANUAL</option>
        </select>
        <button
          type="submit"
          className="h-9 px-4 rounded-lg bg-primary-container text-on-primary text-xs font-semibold"
        >
          Search
        </button>
        {(query || statusFilter !== 'ALL' || sourceFilter !== 'ALL') && (
          <button
            type="button"
            onClick={() => {
              setSearchInput('');
              setQuery('');
              setStatusFilter('ALL');
              setSourceFilter('ALL');
              setPage(0);
            }}
            className="h-9 px-3 rounded-lg bg-surface-container-high text-xs font-semibold text-on-surface"
          >
            Clear
          </button>
        )}
      </form>

      {loading && <div className="text-sm text-on-surface-variant">Loading Size Cards...</div>}
      {error && (
        <div className="p-3 rounded-lg bg-error-container text-on-error-container text-xs font-medium">{error}</div>
      )}

      {!loading && !error && items.length === 0 && (
        <div className="p-6 rounded-xl border border-outline-variant/40 bg-surface-container-lowest text-sm text-on-surface-variant">
          No Size Cards found. Create one via <strong>+ New PO / SC</strong> or sync from RM.
        </div>
      )}

      <div className="grid grid-cols-1 md:grid-cols-2 xl:grid-cols-3 gap-4">
        {items.map((sc) => (
          <div
            key={sc.id}
            className="p-5 rounded-xl border border-outline-variant/40 bg-surface-container-lowest flex items-center justify-between gap-4"
          >
            <div>
              <div className="flex items-center gap-2">
                <span className="font-bold text-base text-on-surface">{sc.scNumber}</span>
                <span
                  className={`px-2 py-0.5 rounded-full text-[11px] font-semibold ${
                    sc.status === 'CANCELLED'
                      ? 'bg-error-container text-on-error-container'
                      : 'bg-secondary-container text-on-secondary-container'
                  }`}
                >
                  {sc.status}
                </span>
              </div>
            </div>
            <Link
              to={`/orders/size-cards/details?scId=${sc.id}`}
              className="px-3 py-1.5 rounded-lg bg-primary-container text-on-primary text-xs font-semibold"
            >
              Open {sc.scNumber}
            </Link>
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
    </div>
  );
}
