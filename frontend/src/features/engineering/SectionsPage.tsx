import React, { useCallback, useEffect, useState } from 'react';
import { engineeringApi, type SectionDto } from '@/lib/api/engineering';
import { ApiError } from '@/lib/api/client';
import { MasterDataPageShell } from './MasterDataPageShell';

export function SectionsPage(): React.JSX.Element {
  const [rows, setRows] = useState<SectionDto[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<'all' | 'active' | 'inactive'>('all');

  const [drawerOpen, setDrawerOpen] = useState(false);
  const [editing, setEditing] = useState<SectionDto | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const loadSections = useCallback(async () => {
    setIsLoading(true);
    setError(null);
    try {
      const listParams: { q?: string; active?: boolean } = {};
      if (search) listParams.q = search;
      if (statusFilter !== 'all') listParams.active = statusFilter === 'active';
      const data = await engineeringApi.sections.list(listParams);
      setRows(data);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load sections');
    } finally {
      setIsLoading(false);
    }
  }, [search, statusFilter]);

  useEffect(() => {
    void loadSections();
  }, [loadSections]);

  const openCreate = () => {
    setEditing(null);
    setCode('');
    setName('');
    setSubmitError(null);
    setDrawerOpen(true);
  };

  const openEdit = (row: SectionDto) => {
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
      const payload = { code: code.trim(), name: name.trim() };
      if (editing) {
        await engineeringApi.sections.update(editing.id, payload);
      } else {
        await engineeringApi.sections.create(payload);
      }
      setDrawerOpen(false);
      await loadSections();
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Failed to save section');
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleToggleStatus = async (row: SectionDto) => {
    try {
      await engineeringApi.sections.updateStatus(row.id, { active: !row.active });
      await loadSections();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to update section status');
    }
  };

  return (
    <MasterDataPageShell
      title="Sections"
      subtitle="Shop-floor sections that group operations (e.g. Turning, Milling)."
      newButtonLabel="New Section"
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
      emptyMessage="No sections found."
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
          key: 'operationCount',
          header: 'Operations',
          render: (r) => <span className="font-mono">{r.operationCount ?? 0}</span>,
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
      drawerTitle={editing ? `Edit Section (${editing.code})` : 'New Section'}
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
              placeholder="e.g. SEC-TRN"
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50 disabled:opacity-60 font-mono"
            />
            {editing && (
              <p className="text-[11px] text-on-surface-variant mt-1">Code cannot be changed after creation.</p>
            )}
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
