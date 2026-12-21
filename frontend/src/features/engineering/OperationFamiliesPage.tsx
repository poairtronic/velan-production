import React, { useCallback, useEffect, useState } from 'react';
import { engineeringApi, type OperationFamilyDto } from '@/lib/api/engineering';
import { ApiError } from '@/lib/api/client';
import { MasterDataPageShell } from './MasterDataPageShell';

export function OperationFamiliesPage(): React.JSX.Element {
  const [rows, setRows] = useState<OperationFamilyDto[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<'all' | 'active' | 'inactive'>('all');

  const [drawerOpen, setDrawerOpen] = useState(false);
  const [editing, setEditing] = useState<OperationFamilyDto | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const loadFamilies = useCallback(async () => {
    setIsLoading(true);
    setError(null);
    try {
      const listParams: { q?: string; active?: boolean } = {};
      if (search) listParams.q = search;
      if (statusFilter !== 'all') listParams.active = statusFilter === 'active';
      const data = await engineeringApi.operationFamilies.list(listParams);
      setRows(data);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load operation families');
    } finally {
      setIsLoading(false);
    }
  }, [search, statusFilter]);

  useEffect(() => {
    void loadFamilies();
  }, [loadFamilies]);

  const openCreate = () => {
    setEditing(null);
    setCode('');
    setName('');
    setSubmitError(null);
    setDrawerOpen(true);
  };

  const openEdit = (row: OperationFamilyDto) => {
    setEditing(row);
    setCode(row.code);
    setName(row.name);
    setSubmitError(null);
    setDrawerOpen(true);
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSubmitting(true);
    setSubmitError(null);
    try {
      if (editing) {
        await engineeringApi.operationFamilies.update(editing.id, { name: name.trim() });
      } else {
        await engineeringApi.operationFamilies.create({ code: code.trim(), name: name.trim() });
      }
      setDrawerOpen(false);
      await loadFamilies();
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Failed to save operation family');
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleToggleStatus = async (row: OperationFamilyDto) => {
    try {
      await engineeringApi.operationFamilies.updateStatus(row.id, { active: !row.active });
      await loadFamilies();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to update status');
    }
  };

  return (
    <MasterDataPageShell
      title="Operation Families"
      subtitle="Group parameters by operation family (unassigned parameters default to General)."
      newButtonLabel="New Operation Family"
      searchPlaceholder="Search by code or name..."
      rows={rows}
      isLoading={isLoading}
      error={error}
      search={search}
      onSearchChange={setSearch}
      statusFilter={statusFilter}
      onStatusFilterChange={setStatusFilter}
      onNewClick={openCreate}
      onEditClick={openEdit}
      onToggleStatus={handleToggleStatus}
      emptyMessage="No operation families found."
      columns={[
        {
          key: 'code',
          header: 'Code',
          render: (r) => <span className="font-mono font-bold text-secondary">{r.code}</span>,
        },
        {
          key: 'name',
          header: 'Name',
          render: (r) => <span className="font-semibold">{r.name}</span>,
        },
        {
          key: 'active',
          header: 'Status',
          render: (r) => (
            <span
              className={`px-2 py-0.5 rounded-full font-semibold ${
                r.active
                  ? 'bg-secondary-container text-on-secondary-container'
                  : 'bg-surface-container text-on-surface-variant'
              }`}
            >
              {r.active ? 'Active' : 'Inactive'}
            </span>
          ),
        },
      ]}
      drawerOpen={drawerOpen}
      drawerTitle={editing ? `Edit Operation Family (${editing.code})` : 'New Operation Family'}
      onDrawerClose={() => setDrawerOpen(false)}
      onDrawerSubmit={handleSubmit}
      isSubmitting={isSubmitting}
      submitError={submitError}
      drawerContent={
        <>
          <div>
            <label className="block font-semibold mb-1">Code *</label>
            <input
              type="text"
              required
              disabled={Boolean(editing)}
              value={code}
              onChange={(e) => setCode(e.target.value)}
              placeholder="e.g. FAM-TRN"
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50 disabled:opacity-60 font-mono"
            />
          </div>
          <div>
            <label className="block font-semibold mb-1">Name *</label>
            <input
              type="text"
              required
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="e.g. Turning"
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            />
          </div>
        </>
      }
    />
  );
}
