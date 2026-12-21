import React, { useCallback, useEffect, useState } from 'react';
import {
  engineeringApi,
  type ChecklistDto,
  type ChecklistParameterDto,
  type OperationFamilyDto,
  type ParameterDto,
} from '@/lib/api/engineering';
import { ApiError } from '@/lib/api/client';
import { MasterDataPageShell } from './MasterDataPageShell';

export function ChecklistsPage(): React.JSX.Element {
  const [rows, setRows] = useState<ChecklistDto[]>([]);
  const [activeParams, setActiveParams] = useState<ParameterDto[]>([]);
  const [families, setFamilies] = useState<OperationFamilyDto[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<'all' | 'active' | 'inactive'>('all');

  const [drawerOpen, setDrawerOpen] = useState(false);
  const [editing, setEditing] = useState<ChecklistDto | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const [linkedParams, setLinkedParams] = useState<ChecklistParameterDto[]>([]);
  const [selectedParamId, setSelectedParamId] = useState('');
  const [paramSearch, setParamSearch] = useState('');
  const [paramFamilyFilter, setParamFamilyFilter] = useState('ALL');
  const [paramBusy, setParamBusy] = useState(false);

  const loadChecklists = useCallback(async () => {
    setIsLoading(true);
    setError(null);
    try {
      const listParams: { q?: string; active?: boolean } = {};
      if (search) listParams.q = search;
      if (statusFilter !== 'all') listParams.active = statusFilter === 'active';
      const [data, paramsData, famData] = await Promise.all([
        engineeringApi.checklists.list(listParams),
        engineeringApi.parameters.list({ active: true }),
        engineeringApi.operationFamilies.list({ active: true }),
      ]);
      setRows(data);
      setActiveParams(paramsData);
      setFamilies(famData);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load checklists');
    } finally {
      setIsLoading(false);
    }
  }, [search, statusFilter]);

  useEffect(() => {
    void loadChecklists();
  }, [loadChecklists]);

  const loadLinkedParams = async (checklistId: string) => {
    try {
      const list = await engineeringApi.checklists.parameters.list(checklistId);
      setLinkedParams(list);
    } catch {
      setLinkedParams([]);
    }
  };

  const openCreate = () => {
    setEditing(null);
    setCode('');
    setName('');
    setDescription('');
    setLinkedParams([]);
    setSelectedParamId('');
    setSubmitError(null);
    setDrawerOpen(true);
  };

  const openEdit = (row: ChecklistDto) => {
    setEditing(row);
    setCode(row.code);
    setName(row.name);
    setDescription(row.description ?? '');
    setLinkedParams([]);
    setSelectedParamId('');
    setSubmitError(null);
    setDrawerOpen(true);
    void loadLinkedParams(row.id);
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSubmitting(true);
    setSubmitError(null);
    try {
      if (editing) {
        await engineeringApi.checklists.update(editing.id, {
          name: name.trim(),
          description: description.trim() || null,
        });
        setDrawerOpen(false);
      } else {
        const created = await engineeringApi.checklists.create({
          code: code.trim(),
          name: name.trim(),
          description: description.trim() || null,
        });
        setEditing(created);
        await loadLinkedParams(created.id);
      }
      await loadChecklists();
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Failed to save checklist');
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleToggleStatus = async (row: ChecklistDto) => {
    try {
      await engineeringApi.checklists.updateStatus(row.id, { active: !row.active });
      await loadChecklists();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to update checklist status');
    }
  };

  const handleAddParam = async () => {
    if (!editing || !selectedParamId) return;
    setParamBusy(true);
    setSubmitError(null);
    try {
      await engineeringApi.checklists.parameters.add(editing.id, selectedParamId);
      setSelectedParamId('');
      await loadLinkedParams(editing.id);
      await loadChecklists();
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Failed to add parameter');
    } finally {
      setParamBusy(false);
    }
  };

  const handleRemoveParam = async (parameterId: string) => {
    if (!editing) return;
    setParamBusy(true);
    try {
      await engineeringApi.checklists.parameters.remove(editing.id, parameterId);
      await loadLinkedParams(editing.id);
      await loadChecklists();
    } finally {
      setParamBusy(false);
    }
  };

  const handleMoveParam = async (index: number, dir: -1 | 1) => {
    if (!editing) return;
    const target = index + dir;
    if (target < 0 || target >= linkedParams.length) return;
    const reordered = [...linkedParams];
    const [item] = reordered.splice(index, 1);
    if (!item) return;
    reordered.splice(target, 0, item);
    setLinkedParams(reordered);
    await engineeringApi.checklists.parameters.reorder(
      editing.id,
      reordered.map((p) => p.parameterId),
    );
  };

  const availableParams = activeParams.filter((p) => {
    if (linkedParams.some((lp) => lp.parameterId === p.id)) return false;
    if (paramFamilyFilter !== 'ALL' && (p.operationFamilyName || 'General') !== paramFamilyFilter) {
      return false;
    }
    if (paramSearch.trim()) {
      const q = paramSearch.trim().toLowerCase();
      return p.code.toLowerCase().includes(q) || p.name.toLowerCase().includes(q);
    }
    return true;
  });

  const familyOptions = families.length > 0
    ? families.map((f) => f.name)
    : ['General'];

  return (
    <MasterDataPageShell
      title="Checklists"
      subtitle="Reusable ordered parameter groups attached to operations."
      newButtonLabel="New Checklist"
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
      emptyMessage="No checklists found."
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
          key: 'parameterCount',
          header: 'Parameters',
          render: (r) => <span className="font-mono">{r.parameterCount}</span>,
        },
        {
          key: 'usageCount',
          header: 'Used in Operations',
          render: (r) => <span className="font-mono">{r.usageCount}</span>,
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
      drawerTitle={editing ? `Edit Checklist (${editing.code})` : 'New Checklist'}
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
              placeholder="e.g. CHK-TRN-01"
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
              placeholder="e.g. Turning Setup Checklist"
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            />
          </div>
          <div>
            <label className="block font-semibold mb-1">Description</label>
            <textarea
              rows={2}
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              placeholder="Optional notes..."
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            />
          </div>

          <div className="pt-3 border-t border-outline-variant/30 space-y-2">
            <div className="font-bold">Parameters ({linkedParams.length})</div>
            {!editing ? (
              <p className="text-on-surface-variant">
                Click <strong>Save</strong> first to create the checklist, then add parameters here.
              </p>
            ) : (
              <>
                <div className="flex gap-2">
                  <input
                    type="text"
                    value={paramSearch}
                    onChange={(e) => setParamSearch(e.target.value)}
                    placeholder="Search parameters..."
                    className="flex-1 px-2 py-1.5 rounded bg-surface-container-low border border-outline-variant/50"
                  />
                  <select
                    value={paramFamilyFilter}
                    onChange={(e) => setParamFamilyFilter(e.target.value)}
                    className="px-2 py-1.5 rounded bg-surface-container-low border border-outline-variant/50"
                  >
                    <option value="ALL">All Families</option>
                    {familyOptions.map((fam) => (
                      <option key={fam} value={fam}>
                        {fam}
                      </option>
                    ))}
                  </select>
                </div>
                <div className="flex gap-2">
                  <select
                    value={selectedParamId}
                    onChange={(e) => setSelectedParamId(e.target.value)}
                    className="flex-1 px-2 py-1.5 rounded bg-surface-container-low border border-outline-variant/50"
                  >
                    <option value="">Select active parameter...</option>
                    {availableParams.map((p) => (
                      <option key={p.id} value={p.id}>
                        {p.code} — {p.name} ({p.dataType})
                      </option>
                    ))}
                  </select>
                  <button
                    type="button"
                    disabled={!selectedParamId || paramBusy}
                    onClick={() => void handleAddParam()}
                    className="px-3 py-1.5 rounded bg-secondary text-on-secondary font-bold disabled:opacity-40"
                  >
                    Add
                  </button>
                </div>

                <div className="space-y-1.5">
                  {linkedParams.map((lp, idx) => (
                    <div
                      key={lp.parameterId}
                      className="flex items-center justify-between p-2 rounded-lg bg-surface-container-low border border-outline-variant/30"
                    >
                      <div>
                        <span className="font-mono font-bold mr-2">#{idx + 1}</span>
                        <span className="font-semibold">{lp.name}</span>
                        <span className="ml-2 text-[10px] px-1.5 py-0.5 rounded bg-surface-container">
                          {lp.dataType}
                        </span>
                      </div>
                      <div className="flex items-center gap-1">
                        <button
                          type="button"
                          onClick={() => void handleMoveParam(idx, -1)}
                          disabled={idx === 0}
                          className="px-1.5 py-0.5 rounded bg-surface-container-high disabled:opacity-40"
                        >
                          ↑
                        </button>
                        <button
                          type="button"
                          onClick={() => void handleMoveParam(idx, 1)}
                          disabled={idx === linkedParams.length - 1}
                          className="px-1.5 py-0.5 rounded bg-surface-container-high disabled:opacity-40"
                        >
                          ↓
                        </button>
                        <button
                          type="button"
                          onClick={() => void handleRemoveParam(lp.parameterId)}
                          className="px-2 py-0.5 rounded bg-error/10 text-error font-semibold"
                        >
                          Remove
                        </button>
                      </div>
                    </div>
                  ))}
                </div>

                {linkedParams.length > 0 && (
                  <div className="pt-3 border-t border-outline-variant/30 space-y-2">
                    <div className="text-[11px] font-bold uppercase tracking-wider text-secondary">
                      Operator Preview
                    </div>
                    <div className="space-y-2 p-3 rounded-xl bg-surface-container-low border border-outline-variant/30">
                      {linkedParams.map((lp) => (
                        <div key={lp.parameterId} className="space-y-1">
                          <div className="font-semibold">
                            {lp.name} {lp.unit ? <span className="font-mono text-on-surface-variant">({lp.unit})</span> : null}
                          </div>
                          {lp.dataType === 'NUMERIC' && (
                            <input
                              type="number"
                              disabled
                              placeholder={`Enter value${lp.unit ? ` (${lp.unit})` : ''}`}
                              className="w-full px-2.5 py-1.5 rounded bg-surface-container-lowest border border-outline-variant/40"
                            />
                          )}
                          {lp.dataType === 'YES_NO' && (
                            <div className="flex gap-2">
                              <span className="px-3 py-1 rounded bg-surface-container-lowest border border-outline-variant/40">Yes / OK</span>
                              <span className="px-3 py-1 rounded bg-surface-container-lowest border border-outline-variant/40">No / Not OK</span>
                            </div>
                          )}
                          {lp.dataType === 'SINGLE_SELECT' && (
                            <select disabled className="w-full px-2.5 py-1.5 rounded bg-surface-container-lowest border border-outline-variant/40">
                              <option>Select option...</option>
                            </select>
                          )}
                          {lp.dataType === 'TEXT' && (
                            <input
                              type="text"
                              disabled
                              placeholder="Enter text..."
                              className="w-full px-2.5 py-1.5 rounded bg-surface-container-lowest border border-outline-variant/40"
                            />
                          )}
                          {(lp.dataType === 'IMAGE' || lp.dataType === 'SIGNATURE') && (
                            <div className="px-2.5 py-2 rounded border border-dashed border-outline-variant text-on-surface-variant">
                              {lp.dataType === 'SIGNATURE' ? 'Signature pad' : 'Upload image / PDF / Excel'}
                            </div>
                          )}
                        </div>
                      ))}
                    </div>
                  </div>
                )}
              </>
            )}
          </div>
        </>
      }
    />
  );
}
