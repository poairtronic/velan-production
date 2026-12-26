import React, { useCallback, useEffect, useState } from 'react';
import { ApiError } from '@/lib/api/client';
import { rmReadApi, type RmVendorDto } from '@/lib/api/rmRead';

export function VendorsPage(): React.JSX.Element {
  const [rows, setRows] = useState<RmVendorDto[]>([]);
  const [totalCount, setTotalCount] = useState(0);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [unavailableMessage, setUnavailableMessage] = useState<string | null>(null);
  const [unavailableState, setUnavailableState] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<'all' | 'active' | 'inactive'>('all');

  const loadVendors = useCallback(async () => {
    setIsLoading(true);
    setError(null);
    setUnavailableMessage(null);
    setUnavailableState(null);
    try {
      const params: { q?: string; active?: boolean } = {};
      if (search.trim()) params.q = search.trim();
      if (statusFilter !== 'all') params.active = statusFilter === 'active';
      const data = await rmReadApi.listVendors(params);
      if (!data.available) {
        setRows([]);
        setTotalCount(0);
        setUnavailableState(data.state);
        setUnavailableMessage(data.message || 'RM vendors are currently unavailable.');
      } else {
        setRows(data.items || []);
        setTotalCount(data.totalCount ?? (data.items ? data.items.length : 0));
      }
    } catch (err) {
      setRows([]);
      setTotalCount(0);
      setError(err instanceof ApiError ? err.message : 'Failed to load vendors from RM');
    } finally {
      setIsLoading(false);
    }
  }, [search, statusFilter]);

  useEffect(() => {
    void loadVendors();
  }, [loadVendors]);

  return (
    <div className="p-6 space-y-5">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <div className="flex items-center gap-2">
            <h1 className="text-2xl font-bold text-on-surface">Vendors</h1>
            <span className="px-2 py-0.5 text-xs font-semibold rounded-full bg-surface-container-high text-on-surface-variant">
              Read-only · RM Live
            </span>
          </div>
          <p className="text-sm text-on-surface-variant mt-1">
            Vendors are managed in RM and displayed here read-only. Showing {totalCount} vendor{totalCount === 1 ? '' : 's'}.
          </p>
        </div>
        <button
          type="button"
          onClick={() => void loadVendors()}
          disabled={isLoading}
          className="px-4 py-2 rounded-lg bg-secondary text-on-secondary text-sm font-semibold hover:opacity-90 disabled:opacity-60"
        >
          {isLoading ? 'Refreshing...' : 'Refresh'}
        </button>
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

      <div className="flex flex-wrap items-center gap-3">
        <input
          type="text"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Search by code or name..."
          className="w-full sm:w-80 px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50 text-sm"
        />
        <select
          value={statusFilter}
          onChange={(e) => setStatusFilter(e.target.value as 'all' | 'active' | 'inactive')}
          aria-label="Filter by status"
          className="px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50 text-sm"
        >
          <option value="all">All Statuses</option>
          <option value="active">Active</option>
          <option value="inactive">Inactive</option>
        </select>
      </div>

      <div className="bg-surface-container-lowest rounded-xl border border-outline-variant/40 overflow-x-auto">
        {isLoading ? (
          <div className="p-8 text-center text-sm text-on-surface-variant">Loading RM vendors...</div>
        ) : rows.length === 0 ? (
          <div className="p-8 text-center text-sm text-on-surface-variant">
            {unavailableMessage ? 'No vendors shown while RM is unavailable.' : 'No RM vendors found.'}
          </div>
        ) : (
          <table className="min-w-full divide-y divide-outline-variant/30 text-sm">
            <thead className="bg-surface-container-low text-on-surface-variant text-xs uppercase tracking-wide">
              <tr>
                <th className="px-4 py-3 text-left font-semibold">Code</th>
                <th className="px-4 py-3 text-left font-semibold">Name</th>
                <th className="px-4 py-3 text-left font-semibold">Status</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-outline-variant/20">
              {rows.map((r, idx) => (
                <tr key={r.id ?? `${r.code ?? 'v'}-${idx}`} className="hover:bg-surface-container-low/50">
                  <td className="px-4 py-2.5 font-mono font-bold text-secondary">{r.code || '-'}</td>
                  <td className="px-4 py-2.5 font-semibold text-on-surface">{r.name || '-'}</td>
                  <td className="px-4 py-2.5">
                    <span
                      className={`px-2 py-0.5 rounded-full text-xs font-semibold ${
                        r.active
                          ? 'bg-secondary-container text-on-secondary-container'
                          : 'bg-surface-container text-on-surface-variant'
                      }`}
                    >
                      {r.active ? 'Active' : 'Inactive'}
                    </span>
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
