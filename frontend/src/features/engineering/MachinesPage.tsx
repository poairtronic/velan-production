import React, { useCallback, useEffect, useState } from 'react';
import { engineeringApi, type MachineDto, type SectionDto } from '@/lib/api/engineering';
import { ApiError } from '@/lib/api/client';
import { MasterDataPageShell } from './MasterDataPageShell';

export function MachinesPage(): React.JSX.Element {
  const [rows, setRows] = useState<MachineDto[]>([]);
  const [sections, setSections] = useState<SectionDto[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<'all' | 'active' | 'inactive'>('all');

  const [drawerOpen, setDrawerOpen] = useState(false);
  const [editing, setEditing] = useState<MachineDto | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [sectionId, setSectionId] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const loadMachines = useCallback(async () => {
    setIsLoading(true);
    setError(null);
    try {
      const listParams: { q?: string; active?: boolean } = {};
      if (search) listParams.q = search;
      if (statusFilter !== 'all') listParams.active = statusFilter === 'active';
      const [data, secData] = await Promise.all([
        engineeringApi.machines.list(listParams),
        engineeringApi.sections.list({ active: true }),
      ]);
      setRows(data);
      setSections(secData);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load machines');
    } finally {
      setIsLoading(false);
    }
  }, [search, statusFilter]);

  useEffect(() => {
    void loadMachines();
  }, [loadMachines]);

  const openCreate = () => {
    setEditing(null);
    setCode('');
    setName('');
    setSectionId('');
    setSubmitError(null);
    setDrawerOpen(true);
  };

  const openEdit = (row: MachineDto) => {
    setEditing(row);
    setCode(row.code);
    setName(row.name);
    setSectionId(row.sectionId ?? '');
    setSubmitError(null);
    setDrawerOpen(true);
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSubmitting(true);
    setSubmitError(null);
    try {
      const payloadSectionId = sectionId || null;
      if (editing) {
        await engineeringApi.machines.update(editing.id, { name: name.trim(), sectionId: payloadSectionId });
      } else {
        await engineeringApi.machines.create({ code: code.trim(), name: name.trim(), sectionId: payloadSectionId });
      }
      setDrawerOpen(false);
      await loadMachines();
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Failed to save machine');
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleToggleStatus = async (row: MachineDto) => {
    try {
      await engineeringApi.machines.updateStatus(row.id, { active: !row.active });
      await loadMachines();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to update machine status');
    }
  };

  return (
    <MasterDataPageShell
      title="Machines"
      subtitle="Machines assigned to operations."
      newButtonLabel="New Machine"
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
      emptyMessage="No machines found."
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
          key: 'assignedOperations',
          header: 'Assigned Operations',
          render: (r) =>
            r.assignedOperations && r.assignedOperations.length > 0 ? (
              <span className="text-on-surface-variant">{r.assignedOperations.join(', ')}</span>
            ) : (
              <span className="text-on-surface-variant">—</span>
            ),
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
      drawerTitle={editing ? `Edit Machine (${editing.code})` : 'New Machine'}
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
              placeholder="e.g. MCH-CNC-01"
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
              placeholder="e.g. CNC Turning Center 01"
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            />
          </div>
          <div>
            <label className="block font-semibold mb-1">Section (Optional)</label>
            <select
              value={sectionId}
              onChange={(e) => setSectionId(e.target.value)}
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            >
              <option value="">None</option>
              {sections.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.code} — {s.name}
                </option>
              ))}
            </select>
          </div>
        </>
      }
    />
  );
}
