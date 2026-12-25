import React, { useState } from 'react';
import { useAuth } from '@/features/iam/AuthContext';

export interface MasterDataColumn<T> {
  key: string;
  header: string;
  render: (row: T) => React.ReactNode;
  align?: 'left' | 'right';
}

export interface MasterDataPageShellProps<T extends { id: string; active: boolean }> {
  title: string;
  subtitle?: string;
  newButtonLabel: string;
  searchPlaceholder?: string;
  rows: T[];
  isLoading: boolean;
  error: string | null;
  columns: MasterDataColumn<T>[];
  search: string;
  onSearchChange: (value: string) => void;
  statusFilter: 'all' | 'active' | 'inactive';
  onStatusFilterChange: (value: 'all' | 'active' | 'inactive') => void;
  extraFilters?: React.ReactNode;
  onNewClick: () => void;
  onEditClick: (row: T) => void;
  onToggleStatus: (row: T) => void;
  renderExtraActions?: (row: T) => React.ReactNode;
  emptyMessage?: string;
  drawerOpen: boolean;
  drawerTitle: string;
  onDrawerClose: () => void;
  drawerContent: React.ReactNode;
  onDrawerSubmit: (e: React.FormEvent) => void;
  isSubmitting?: boolean;
  submitError?: string | null;
}

export function MasterDataPageShell<T extends { id: string; active: boolean }>({
  title,
  subtitle,
  newButtonLabel,
  searchPlaceholder = 'Search by code or name...',
  rows,
  isLoading,
  error,
  columns,
  search,
  onSearchChange,
  statusFilter,
  onStatusFilterChange,
  extraFilters,
  onNewClick,
  onEditClick,
  onToggleStatus,
  renderExtraActions,
  emptyMessage = 'No records found.',
  drawerOpen,
  drawerTitle,
  onDrawerClose,
  drawerContent,
  onDrawerSubmit,
  isSubmitting = false,
  submitError,
}: MasterDataPageShellProps<T>): React.JSX.Element {
  const { user } = useAuth();
  const canManage = user?.role === 'ADMIN' || user?.role === 'PM';
  const [confirmRow, setConfirmRow] = useState<T | null>(null);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [confirmBulkDelete, setConfirmBulkDelete] = useState(false);

  const allVisibleSelected =
    rows.length > 0 && rows.every((r) => selectedIds.includes(r.id));
  const selectedActiveRows = rows.filter((r) => selectedIds.includes(r.id) && r.active);

  const toggleSelectAll = () => {
    if (allVisibleSelected) {
      setSelectedIds([]);
    } else {
      setSelectedIds(rows.map((r) => r.id));
    }
  };

  const toggleSelectOne = (id: string) => {
    setSelectedIds((prev) =>
      prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id],
    );
  };

  return (
    <div className="w-full p-6 space-y-5 text-xs">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <div className="text-[11px] font-semibold uppercase tracking-wider text-secondary">
            Engineering &amp; Design • Master Data
          </div>
          <h1 className="text-2xl font-bold mt-0.5">{title}</h1>
          {subtitle && <p className="text-on-surface-variant mt-0.5">{subtitle}</p>}
        </div>
        {canManage && (
          <div className="flex items-center gap-2">
            {selectedIds.length > 0 && (
              <button
                type="button"
                disabled={selectedActiveRows.length === 0}
                onClick={() => setConfirmBulkDelete(true)}
                className="px-4 py-2 rounded-lg bg-error text-on-error font-bold hover:opacity-90 disabled:opacity-50"
              >
                Delete Selected ({selectedActiveRows.length})
              </button>
            )}
            <button
              type="button"
              onClick={onNewClick}
              className="px-4 py-2 rounded-lg bg-primary-container text-on-primary font-bold hover:opacity-90"
            >
              + {newButtonLabel}
            </button>
          </div>
        )}
      </div>

      {/* Filters */}
      <div className="flex flex-wrap items-center gap-3 bg-surface-container-lowest p-3 rounded-xl border border-outline-variant/40">
        <input
          type="text"
          value={search}
          onChange={(e) => onSearchChange(e.target.value)}
          placeholder={searchPlaceholder}
          className="flex-1 min-w-[220px] px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/40 focus:outline-none focus:border-primary"
        />
        {extraFilters}
        <div className="flex items-center gap-1 bg-surface-container-low p-1 rounded-lg">
          {(['all', 'active', 'inactive'] as const).map((status) => (
            <button
              key={status}
              type="button"
              onClick={() => onStatusFilterChange(status)}
              className={`px-3 py-1 rounded-md font-semibold capitalize ${
                statusFilter === status
                  ? 'bg-primary-container text-on-primary'
                  : 'text-on-surface-variant hover:text-on-surface'
              }`}
            >
              {status}
            </button>
          ))}
        </div>
      </div>

      {/* Error */}
      {error && (
        <div className="p-3 rounded-xl bg-error/10 border border-error/30 text-error font-semibold">
          {error}
        </div>
      )}

      {/* Table */}
      <div className="bg-surface-container-lowest rounded-xl border border-outline-variant/40 overflow-hidden">
        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="bg-surface-container-low text-on-surface-variant border-b border-outline-variant/30">
                {canManage && (
                  <th className="py-2.5 px-4 w-10">
                    <input
                      type="checkbox"
                      aria-label="Select all"
                      checked={allVisibleSelected}
                      onChange={toggleSelectAll}
                      className="rounded border-outline-variant"
                    />
                  </th>
                )}
                {columns.map((col) => (
                  <th
                    key={col.key}
                    className={`py-2.5 px-4 font-semibold ${col.align === 'right' ? 'text-right' : ''}`}
                  >
                    {col.header}
                  </th>
                ))}
                {canManage && <th className="py-2.5 px-4 text-right font-semibold">Actions</th>}
              </tr>
            </thead>
            <tbody className="divide-y divide-outline-variant/20">
              {isLoading ? (
                <tr>
                  <td colSpan={columns.length + (canManage ? 2 : 0)} className="py-8 text-center text-on-surface-variant">
                    Loading...
                  </td>
                </tr>
              ) : rows.length === 0 ? (
                <tr>
                  <td colSpan={columns.length + (canManage ? 2 : 0)} className="py-8 text-center text-on-surface-variant">
                    {emptyMessage}
                  </td>
                </tr>
              ) : (
                rows.map((row) => (
                  <tr key={row.id} className="hover:bg-surface-container-low/50">
                    {canManage && (
                      <td className="py-3 px-4 w-10">
                        <input
                          type="checkbox"
                          aria-label={`Select ${row.id}`}
                          checked={selectedIds.includes(row.id)}
                          onChange={() => toggleSelectOne(row.id)}
                          className="rounded border-outline-variant"
                        />
                      </td>
                    )}
                    {columns.map((col) => (
                      <td
                        key={col.key}
                        className={`py-3 px-4 ${col.align === 'right' ? 'text-right' : ''}`}
                      >
                        {col.render(row)}
                      </td>
                    ))}
                    {canManage && (
                      <td className="py-3 px-4 text-right space-x-1.5 whitespace-nowrap">
                        {renderExtraActions?.(row)}
                        <button
                          type="button"
                          onClick={() => onEditClick(row)}
                          className="px-2.5 py-1 rounded bg-surface-container-low hover:bg-surface-container-high font-semibold"
                        >
                          Edit
                        </button>
                        <button
                          type="button"
                          onClick={() => {
                            if (row.active) {
                              setConfirmRow(row);
                            } else {
                              onToggleStatus(row);
                            }
                          }}
                          className={`px-2.5 py-1 rounded font-semibold ${
                            row.active
                              ? 'bg-error/10 text-error hover:bg-error/20'
                              : 'bg-secondary-container text-on-secondary-container hover:opacity-90'
                          }`}
                        >
                          {row.active ? 'Delete' : 'Activate'}
                        </button>
                      </td>
                    )}
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </div>

      {/* Create / Edit Drawer */}
      {drawerOpen && (
        <div className="fixed inset-0 z-50 flex justify-end bg-primary/30 backdrop-blur-[1px]">
          <form
            onSubmit={onDrawerSubmit}
            className="w-full max-w-md bg-surface-container-lowest h-full shadow-2xl border-l border-outline-variant/40 flex flex-col"
          >
            <div className="px-6 py-4 border-b border-outline-variant/30 flex items-center justify-between bg-surface-container-low">
              <h2 className="text-base font-bold">{drawerTitle}</h2>
              <button
                type="button"
                onClick={onDrawerClose}
                className="p-1.5 rounded-lg hover:bg-surface-container-high"
              >
                <span className="material-symbols-outlined text-[18px]">close</span>
              </button>
            </div>
            <div className="flex-1 overflow-y-auto p-6 space-y-4">
              {submitError && (
                <div className="p-3 rounded-lg bg-error/10 border border-error/30 text-error font-semibold">
                  {submitError}
                </div>
              )}
              {drawerContent}
            </div>
            <div className="px-6 py-4 border-t border-outline-variant/30 flex justify-end gap-2 bg-surface-container-low">
              <button
                type="button"
                onClick={onDrawerClose}
                className="px-4 py-2 rounded-lg bg-surface-container-high font-semibold"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={isSubmitting}
                className="px-5 py-2 rounded-lg bg-primary-container text-on-primary font-bold disabled:opacity-50"
              >
                {isSubmitting ? 'Saving...' : 'Save'}
              </button>
            </div>
          </form>
        </div>
      )}

      {/* Deactivate Warning Modal */}
      {confirmRow && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-primary/30 backdrop-blur-[1px] p-4">
          <div className="w-full max-w-sm bg-surface-container-lowest rounded-2xl border border-outline-variant/40 shadow-2xl p-6 space-y-4">
            <h3 className="text-base font-bold">Confirm Delete</h3>
            <p className="text-on-surface-variant">
              Deleting (deactivating) this record hides it from new pickers. Existing records that already reference it will keep their values.
            </p>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setConfirmRow(null)}
                className="px-4 py-2 rounded-lg bg-surface-container-high font-semibold"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={() => {
                  const target = confirmRow;
                  setConfirmRow(null);
                  onToggleStatus(target);
                }}
                className="px-4 py-2 rounded-lg bg-error text-on-error font-bold"
              >
                Delete
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Bulk Delete Warning Modal */}
      {confirmBulkDelete && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-primary/30 backdrop-blur-[1px] p-4">
          <div className="w-full max-w-sm bg-surface-container-lowest rounded-2xl border border-outline-variant/40 shadow-2xl p-6 space-y-4">
            <h3 className="text-base font-bold">Confirm Bulk Delete</h3>
            <p className="text-on-surface-variant">
              Delete (deactivate) <strong>{selectedActiveRows.length}</strong> selected active record(s)? Existing records that reference them will keep their values.
            </p>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setConfirmBulkDelete(false)}
                className="px-4 py-2 rounded-lg bg-surface-container-high font-semibold"
              >
                Cancel
              </button>
              <button
                type="button"
                onClick={() => {
                  const targets = [...selectedActiveRows];
                  setConfirmBulkDelete(false);
                  setSelectedIds([]);
                  for (const r of targets) {
                    onToggleStatus(r);
                  }
                }}
                className="px-4 py-2 rounded-lg bg-error text-on-error font-bold"
              >
                Delete ({selectedActiveRows.length})
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
