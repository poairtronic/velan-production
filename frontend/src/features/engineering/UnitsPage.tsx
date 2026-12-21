import React, { useCallback, useEffect, useState } from 'react';
import { engineeringApi, type UnitDto } from '@/lib/api/engineering';
import { ApiError } from '@/lib/api/client';
import { MasterDataPageShell } from './MasterDataPageShell';

export function UnitsPage(): React.JSX.Element {
  const [rows, setRows] = useState<UnitDto[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<'all' | 'active' | 'inactive'>('all');

  const [drawerOpen, setDrawerOpen] = useState(false);
  const [editing, setEditing] = useState<UnitDto | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const loadUnits = useCallback(async () => {
    setIsLoading(true);
    setError(null);
    try {
      const listParams: { q?: string; active?: boolean } = {};
      if (search) listParams.q = search;
      if (statusFilter !== 'all') listParams.active = statusFilter === 'active';
      const data = await engineeringApi.units.list(listParams);
      setRows(data);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load units');
    } finally {
      setIsLoading(false);
    }
  }, [search, statusFilter]);

  useEffect(() => {
    void loadUnits();
  }, [loadUnits]);

  const openCreate = () => {
    setEditing(null);
    setCode('');
    setName('');
    setSubmitError(null);
    setDrawerOpen(true);
  };

  const openEdit = (row: UnitDto) => {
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
        await engineeringApi.units.update(editing.id, { name: name.trim() });
      } else {
        await engineeringApi.units.create({ code: code.trim(), name: name.trim() });
      }
      setDrawerOpen(false);
      await loadUnits();
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Failed to save unit');
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleToggleStatus = async (row: UnitDto) => {
    try {
      await engineeringApi.units.updateStatus(row.id, { active: !row.active });
      await loadUnits();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to update unit status');
    }
  };

  return (
    <MasterDataPageShell
      title="Units"
      subtitle="Units of measurement used by numeric parameters."
      newButtonLabel="New Unit"
      searchPlaceholder="Search by symbol or name..."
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
      emptyMessage="No units found."
      columns={[
        {
          key: 'code',
          header: 'Symbol',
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
      drawerTitle={editing ? `Edit Unit (${editing.code})` : 'New Unit'}
      onDrawerClose={() => setDrawerOpen(false)}
      onDrawerSubmit={handleSubmit}
      isSubmitting={isSubmitting}
      submitError={submitError}
      drawerContent={
        <>
          <div>
            <label className="block font-semibold mb-1">Symbol *</label>
            <input
              type="text"
              required
              disabled={Boolean(editing)}
              value={code}
              onChange={(e) => setCode(e.target.value)}
              placeholder="e.g. mm, µm, HRC"
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50 disabled:opacity-60 font-mono"
            />
            {editing && (
              <p className="text-[11px] text-on-surface-variant mt-1">Symbol cannot be changed after creation.</p>
            )}
          </div>
          <div>
            <label className="block font-semibold mb-1">Name *</label>
            <input
              type="text"
              required
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="e.g. Millimeter"
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            />
          </div>
        </>
      }
    />
  );
}
