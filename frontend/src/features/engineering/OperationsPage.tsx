import React, { useCallback, useEffect, useState } from 'react';
import {
  engineeringApi,
  type ChecklistDto,
  type MachineDto,
  type OperationChecklistLinkDto,
  type OperationDto,
  type OperationFamilyDto,
  type OperationMachineLinkDto,
  type OperationParameterLinkDto,
  type ParameterDto,
  type SectionDto,
} from '@/lib/api/engineering';
import { ApiError } from '@/lib/api/client';
import { MasterDataPageShell } from './MasterDataPageShell';

export function OperationsPage(): React.JSX.Element {
  const [rows, setRows] = useState<OperationDto[]>([]);
  const [sections, setSections] = useState<SectionDto[]>([]);
  const [families, setFamilies] = useState<OperationFamilyDto[]>([]);
  const [activeChecklists, setActiveChecklists] = useState<ChecklistDto[]>([]);
  const [activeParameters, setActiveParameters] = useState<ParameterDto[]>([]);
  const [activeMachines, setActiveMachines] = useState<MachineDto[]>([]);

  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<'all' | 'active' | 'inactive'>('all');
  const [familyFilter, setFamilyFilter] = useState('');

  const [drawerOpen, setDrawerOpen] = useState(false);
  const [editing, setEditing] = useState<OperationDto | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [sectionId, setSectionId] = useState('');
  const [operationFamilyId, setOperationFamilyId] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  const [linkedChecklists, setLinkedChecklists] = useState<OperationChecklistLinkDto[]>([]);
  const [linkedParameters, setLinkedParameters] = useState<OperationParameterLinkDto[]>([]);
  const [linkedMachines, setLinkedMachines] = useState<OperationMachineLinkDto[]>([]);
  const [selChecklistId, setSelChecklistId] = useState('');
  const [selParameterId, setSelParameterId] = useState('');
  const [paramQuery, setParamQuery] = useState('');
  const [paramMenuOpen, setParamMenuOpen] = useState(false);
  const [selMachineId, setSelMachineId] = useState('');

  useEffect(() => {
    if (!drawerOpen) return;
    const q = paramQuery.trim();
    if (!q) return;
    let active = true;
    const timer = setTimeout(() => {
      engineeringApi.parameters
        .list({ active: true, q, size: 100 })
        .then((res) => {
          if (!active) return;
          setActiveParameters((prev) => {
            const byId = new Map<string, ParameterDto>();
            prev.forEach((p) => byId.set(p.id, p));
            (res || []).forEach((p) => byId.set(p.id, p));
            return Array.from(byId.values());
          });
        })
        .catch(() => {});
    }, 200);
    return () => {
      active = false;
      clearTimeout(timer);
    };
  }, [drawerOpen, paramQuery]);

  const loadOperations = useCallback(async () => {
    setIsLoading(true);
    setError(null);
    try {
      const listParams: { q?: string; active?: boolean; operationFamilyId?: string } = {};
      if (search) listParams.q = search;
      if (statusFilter !== 'all') listParams.active = statusFilter === 'active';
      if (familyFilter) listParams.operationFamilyId = familyFilter;
      const [opData, secData, famData, chkData, prmData, mchData] = await Promise.all([
        engineeringApi.operations.list(listParams),
        engineeringApi.sections.list({ active: true }),
        engineeringApi.operationFamilies.list({ active: true }),
        engineeringApi.checklists.list({ active: true }),
        engineeringApi.parameters.list({ active: true, size: 100 }),
        engineeringApi.machines.list({ active: true }),
      ]);
      setRows(opData);
      setSections(secData);
      setFamilies(famData);
      setActiveChecklists(chkData);
      setActiveParameters(prmData);
      setActiveMachines(mchData);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load operations');
    } finally {
      setIsLoading(false);
    }
  }, [search, statusFilter, familyFilter]);

  useEffect(() => {
    void loadOperations();
  }, [loadOperations]);

  const loadLinks = async (opId: string) => {
    const [chks, prms, mchs] = await Promise.all([
      engineeringApi.operations.checklists.list(opId),
      engineeringApi.operations.parameters.list(opId),
      engineeringApi.operations.machines.list(opId),
    ]);
    setLinkedChecklists(chks);
    setLinkedParameters(prms);
    setLinkedMachines(mchs);
  };

  const openCreate = () => {
    setEditing(null);
    setCode('');
    setName('');
    setSectionId(sections[0]?.id ?? '');
    const generalFamily = families.find((f) => f.code === 'GENERAL');
    setOperationFamilyId(generalFamily?.id ?? '');
    setLinkedChecklists([]);
    setLinkedParameters([]);
    setLinkedMachines([]);
    setSubmitError(null);
    setDrawerOpen(true);
  };

  const openEdit = (row: OperationDto) => {
    setEditing(row);
    setCode(row.code);
    setName(row.name);
    setSectionId(row.sectionId);
    setOperationFamilyId(row.operationFamilyId ?? '');
    setLinkedChecklists([]);
    setLinkedParameters([]);
    setLinkedMachines([]);
    setSubmitError(null);
    setDrawerOpen(true);
    void loadLinks(row.id);
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSubmitting(true);
    setSubmitError(null);
    try {
      if (editing) {
        await engineeringApi.operations.update(editing.id, {
          name: name.trim(),
          sectionId,
          kind: 'IN_HOUSE',
          operationFamilyId: operationFamilyId || null,
        });
        setDrawerOpen(false);
      } else {
        const created = await engineeringApi.operations.create({
          code: code.trim(),
          name: name.trim(),
          sectionId,
          kind: 'IN_HOUSE',
          operationFamilyId: operationFamilyId || null,
        });
        setEditing(created);
        await loadLinks(created.id);
      }
      await loadOperations();
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Failed to save operation');
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleToggleStatus = async (row: OperationDto) => {
    try {
      await engineeringApi.operations.updateStatus(row.id, { active: !row.active });
      await loadOperations();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to update operation status');
    }
  };

  return (
    <MasterDataPageShell
      extraFilters={
        <select
          id="op-family-filter"
          value={familyFilter}
          onChange={(e) => setFamilyFilter(e.target.value)}
          className="px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/40 text-xs focus:outline-none focus:border-primary"
          aria-label="Filter by Operation Family"
        >
          <option value="">All Families</option>
          {families.map((f) => (
            <option key={f.id} value={f.id}>
              {f.name}
            </option>
          ))}
        </select>
      }
      title="Operations"
      subtitle="Vendor-neutral operations with section, checklists, individual parameters, and machines."
      newButtonLabel="New Operation"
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
      emptyMessage="No operations found."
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
          key: 'sectionName',
          header: 'Section',
          render: (r) => <span>{r.sectionName}</span>,
        },
        {
          key: 'operationFamilyName',
          header: 'Operation Family',
          render: (r) => <span>{r.operationFamilyName ?? 'General'}</span>,
        },
        {
          key: 'checklistCount',
          header: 'Checklists',
          render: (r) => <span className="font-mono">{r.checklistCount}</span>,
        },
        {
          key: 'directParameterCount',
          header: 'Parameters',
          render: (r) => <span className="font-mono">{r.directParameterCount}</span>,
        },
        {
          key: 'machineCount',
          header: 'Machines',
          render: (r) => <span className="font-mono">{r.machineCount}</span>,
        },
        {
          key: 'usageCount',
          header: 'Templates',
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
      drawerTitle={editing ? `Edit Operation (${editing.code})` : 'New Operation'}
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
              placeholder="e.g. OP-TRN"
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
          <div>
            <label className="block font-semibold mb-1">Section *</label>
            <select
              required
              value={sectionId}
              onChange={(e) => setSectionId(e.target.value)}
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            >
              <option value="" disabled>
                Select active section...
              </option>
              {sections.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.code} — {s.name}
                </option>
              ))}
            </select>
          </div>
          <div>
            <label className="block font-semibold mb-1">Operation Family</label>
            <select
              value={operationFamilyId}
              onChange={(e) => setOperationFamilyId(e.target.value)}
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            >
              <option value="">General (default)</option>
              {editing?.operationFamilyId &&
                !families.some((f) => f.id === editing.operationFamilyId) && (
                  <option value={editing.operationFamilyId}>
                    {editing.operationFamilyName ?? 'Current family'} (inactive)
                  </option>
                )}
              {families.map((f) => (
                <option key={f.id} value={f.id}>
                  {f.code} — {f.name}
                </option>
              ))}
            </select>
          </div>

          {!editing ? (
            <p className="pt-3 border-t border-outline-variant/30 text-on-surface-variant">
              Click <strong>Save</strong> first to create the operation, then attach checklists, parameters, and machines.
            </p>
          ) : (
            <div className="pt-3 border-t border-outline-variant/30 space-y-4">
              {/* Checklists */}
              <div className="space-y-1.5">
                <div className="font-bold">Checklists ({linkedChecklists.length})</div>
                <div className="flex gap-2">
                  <select
                    value={selChecklistId}
                    onChange={(e) => setSelChecklistId(e.target.value)}
                    className="flex-1 px-2 py-1.5 rounded bg-surface-container-low border border-outline-variant/50"
                  >
                    <option value="">Add active checklist...</option>
                    {activeChecklists
                      .filter((c) => !linkedChecklists.some((lc) => lc.checklistId === c.id))
                      .map((c) => (
                        <option key={c.id} value={c.id}>
                          {c.code} — {c.name}
                        </option>
                      ))}
                  </select>
                  <button
                    type="button"
                    disabled={!selChecklistId}
                    onClick={async () => {
                      if (!selChecklistId) return;
                      setSubmitError(null);
                      try {
                        await engineeringApi.operations.checklists.add(editing.id, selChecklistId);
                        setSelChecklistId('');
                        await loadLinks(editing.id);
                        await loadOperations();
                      } catch (err) {
                        setSubmitError(err instanceof ApiError ? err.message : 'Failed to add checklist');
                      }
                    }}
                    className="px-3 py-1.5 rounded bg-secondary text-on-secondary font-bold disabled:opacity-40"
                  >
                    Add
                  </button>
                </div>
                {linkedChecklists.map((lc) => (
                  <div key={lc.checklistId} className="flex items-center justify-between p-2 rounded bg-surface-container-low">
                    <span>
                      <strong className="font-mono mr-1.5">{lc.code}</strong>
                      {lc.name}
                    </span>
                    <button
                      type="button"
                      onClick={async () => {
                        await engineeringApi.operations.checklists.remove(editing.id, lc.checklistId);
                        await loadLinks(editing.id);
                        await loadOperations();
                      }}
                      className="px-2 py-0.5 rounded bg-error/10 text-error font-semibold"
                    >
                      Remove
                    </button>
                  </div>
                ))}
              </div>

              {/* Direct Parameters */}
              <div className="space-y-1.5">
                <div className="font-bold">Direct Parameters ({linkedParameters.length})</div>
                <div className="flex gap-2 min-w-0 relative">
                  <div className="flex-1 min-w-0 relative">
                    <input
                      type="text"
                      value={paramQuery}
                      onFocus={() => setParamMenuOpen(true)}
                      onChange={(e) => {
                        setParamQuery(e.target.value);
                        setSelParameterId('');
                        setParamMenuOpen(true);
                      }}
                      placeholder="Search and select active parameter..."
                      className="w-full px-2.5 py-1.5 rounded bg-surface-container-low border border-outline-variant/50 text-xs focus:outline-none focus:ring-1 focus:ring-primary"
                    />
                    {paramMenuOpen && (
                      <div className="absolute left-0 right-0 top-full mt-1 z-30 max-h-56 overflow-y-auto rounded border border-outline-variant/60 bg-white shadow-lg divide-y divide-slate-100">
                        {activeParameters
                          .filter((p) => !linkedParameters.some((lp) => lp.parameterId === p.id))
                          .filter((p) => {
                            const q = paramQuery.trim().toLowerCase();
                            if (!q) return true;
                            return (
                              p.code.toLowerCase().includes(q) ||
                              p.name.toLowerCase().includes(q) ||
                              (p.kind || '').toLowerCase().includes(q) ||
                              (p.dataType || '').toLowerCase().includes(q)
                            );
                          })
                          .map((p) => (
                            <button
                              key={p.id}
                              type="button"
                              onClick={() => {
                                setSelParameterId(p.id);
                                setParamQuery(p.code === p.name ? p.code : `${p.code} — ${p.name}`);
                                setParamMenuOpen(false);
                              }}
                              className="w-full px-2.5 py-2 text-left hover:bg-slate-50 flex items-center justify-between gap-2"
                            >
                              <div className="min-w-0">
                                <div className="text-xs font-medium text-slate-800 truncate">{p.code}</div>
                                {p.name !== p.code && (
                                  <div className="text-[11px] text-slate-500 truncate">{p.name}</div>
                                )}
                              </div>
                              <div className="flex items-center gap-1 shrink-0">
                                <span className={`px-1.5 py-0.5 rounded text-[10px] font-semibold ${p.kind === 'DYNAMIC' ? 'bg-emerald-100 text-emerald-800' : 'bg-slate-100 text-slate-600'}`}>
                                  {p.kind}
                                </span>
                                <span className="px-1.5 py-0.5 rounded bg-indigo-50 text-indigo-700 text-[10px] font-medium">
                                  {p.dataType}
                                </span>
                              </div>
                            </button>
                          ))}
                        <button
                          type="button"
                          onClick={() => setParamMenuOpen(false)}
                          className="w-full px-2.5 py-1.5 text-center text-[11px] text-slate-500 hover:bg-slate-50"
                        >
                          Close
                        </button>
                      </div>
                    )}
                  </div>
                  <button
                    type="button"
                    disabled={!selParameterId}
                    onClick={async () => {
                      if (!selParameterId) return;
                      setSubmitError(null);
                      try {
                        await engineeringApi.operations.parameters.add(editing.id, selParameterId);
                        setSelParameterId('');
                        setParamQuery('');
                        setParamMenuOpen(false);
                        await loadLinks(editing.id);
                        await loadOperations();
                      } catch (err) {
                        setSubmitError(err instanceof ApiError ? err.message : 'Failed to attach parameter');
                      }
                    }}
                    className="shrink-0 px-3 py-1.5 rounded bg-secondary text-on-secondary font-bold disabled:opacity-40"
                  >
                    Add
                  </button>
                </div>
                {linkedParameters.map((lp) => (
                  <div key={lp.parameterId} className="flex items-center justify-between p-2 rounded bg-surface-container-low">
                    <span>
                      <strong className="font-mono mr-1.5">{lp.code}</strong>
                      {lp.name}
                    </span>
                    <button
                      type="button"
                      onClick={async () => {
                        await engineeringApi.operations.parameters.remove(editing.id, lp.parameterId);
                        await loadLinks(editing.id);
                        await loadOperations();
                      }}
                      className="px-2 py-0.5 rounded bg-error/10 text-error font-semibold"
                    >
                      Remove
                    </button>
                  </div>
                ))}
              </div>

              {/* Machines */}
              <div className="space-y-1.5">
                <div className="font-bold">Machines ({linkedMachines.length})</div>
                <div className="flex gap-2">
                  <select
                    value={selMachineId}
                    onChange={(e) => setSelMachineId(e.target.value)}
                    className="flex-1 px-2 py-1.5 rounded bg-surface-container-low border border-outline-variant/50"
                  >
                    <option value="">Add active machine...</option>
                    {activeMachines
                      .filter((m) => !linkedMachines.some((lm) => lm.machineId === m.id))
                      .map((m) => (
                        <option key={m.id} value={m.id}>
                          {m.code} — {m.name}
                        </option>
                      ))}
                  </select>
                  <button
                    type="button"
                    disabled={!selMachineId}
                    onClick={async () => {
                      if (!selMachineId) return;
                      setSubmitError(null);
                      try {
                        await engineeringApi.operations.machines.add(editing.id, selMachineId);
                        setSelMachineId('');
                        await loadLinks(editing.id);
                        await loadOperations();
                      } catch (err) {
                        setSubmitError(err instanceof ApiError ? err.message : 'Failed to add machine');
                      }
                    }}
                    className="px-3 py-1.5 rounded bg-secondary text-on-secondary font-bold disabled:opacity-40"
                  >
                    Add
                  </button>
                </div>
                {linkedMachines.map((lm) => (
                  <div key={lm.machineId} className="flex items-center justify-between p-2 rounded bg-surface-container-low">
                    <span>
                      <strong className="font-mono mr-1.5">{lm.code}</strong>
                      {lm.name}
                    </span>
                    <button
                      type="button"
                      onClick={async () => {
                        await engineeringApi.operations.machines.remove(editing.id, lm.machineId);
                        await loadLinks(editing.id);
                        await loadOperations();
                      }}
                      className="px-2 py-0.5 rounded bg-error/10 text-error font-semibold"
                    >
                      Remove
                    </button>
                  </div>
                ))}
              </div>
            </div>
          )}
        </>
      }
    />
  );
}
