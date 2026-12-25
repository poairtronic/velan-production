import React, { useCallback, useEffect, useState } from 'react';
import {
  engineeringApi,
  type OperationDto,
  type OperationFamilyDto,
  type ProcessTemplateDto,
  type ProcessTemplateStepDto,
} from '@/lib/api/engineering';
import { ApiError } from '@/lib/api/client';
import { MasterDataPageShell } from './MasterDataPageShell';

export function ProcessTemplatesPage(): React.JSX.Element {
  const [rows, setRows] = useState<ProcessTemplateDto[]>([]);
  const [activeOps, setActiveOps] = useState<OperationDto[]>([]);
  const [families, setFamilies] = useState<OperationFamilyDto[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<'all' | 'active' | 'inactive'>('all');

  // Full-page builder state
  const [builderOpen, setBuilderOpen] = useState(false);
  const [editing, setEditing] = useState<ProcessTemplateDto | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [familyId, setFamilyId] = useState('');
  const [opSearch, setOpSearch] = useState('');
  const [steps, setSteps] = useState<ProcessTemplateStepDto[]>([]);
  const [dragIdx, setDragIdx] = useState<number | null>(null);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  // Clone modal state
  const [cloneSource, setCloneSource] = useState<ProcessTemplateDto | null>(null);
  const [cloneCode, setCloneCode] = useState('');
  const [cloneName, setCloneName] = useState('');
  const [cloneBusy, setCloneBusy] = useState(false);

  const loadTemplates = useCallback(async () => {
    setIsLoading(true);
    setError(null);
    try {
      const listParams: { q?: string; active?: boolean } = {};
      if (search) listParams.q = search;
      if (statusFilter !== 'all') listParams.active = statusFilter === 'active';
      const [data, opData, famData] = await Promise.all([
        engineeringApi.processTemplates.list(listParams),
        engineeringApi.operations.list({ active: true }),
        engineeringApi.operationFamilies.list({ active: true }),
      ]);
      setRows(data);
      setActiveOps(opData);
      setFamilies(famData);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load process templates');
    } finally {
      setIsLoading(false);
    }
  }, [search, statusFilter]);

  useEffect(() => {
    void loadTemplates();
  }, [loadTemplates]);

  const openCreate = () => {
    setEditing(null);
    setCode('');
    setName('');
    setFamilyId('');
    setOpSearch('');
    setSteps([]);
    setSubmitError(null);
    setBuilderOpen(true);
  };

  const openEdit = async (row: ProcessTemplateDto) => {
    setEditing(row);
    setCode(row.code);
    setName(row.name);
    setFamilyId('');
    setOpSearch('');
    setSubmitError(null);
    setBuilderOpen(true);
    try {
      const detail = await engineeringApi.processTemplates.getById(row.id);
      setSteps(detail.steps ?? []);
    } catch {
      setSteps([]);
    }
  };

  const ensureTemplateSaved = async (): Promise<ProcessTemplateDto> => {
    if (editing) {
      const latest = await engineeringApi.processTemplates.getById(editing.id);
      if (latest.name === name.trim()) {
        return latest;
      }
      return await engineeringApi.processTemplates.update(editing.id, {
        name: name.trim(),
        description: null,
        version: latest.version ?? editing.version ?? 0,
      });
    }
    const created = await engineeringApi.processTemplates.create({
      code: code.trim(),
      name: name.trim(),
      description: null,
    });
    setEditing(created);
    return created;
  };

  const handleSave = async (activateAfter: boolean) => {
    if (!code.trim() || !name.trim()) {
      setSubmitError('Template Code and Template Name are required.');
      return;
    }
    setIsSubmitting(true);
    setSubmitError(null);
    try {
      const saved = await ensureTemplateSaved();
      const latest = await engineeringApi.processTemplates.getById(saved.id);
      if (activateAfter && latest.status === 'DRAFT') {
        await engineeringApi.processTemplates.activate(latest.id, latest.version ?? 0);
      }
      setBuilderOpen(false);
      await loadTemplates();
    } catch (err) {
      if (err instanceof ApiError) {
        const detailsText =
          err.details && typeof err.details === 'object'
            ? Object.entries(err.details as Record<string, unknown>)
                .map(([k, v]) => `${k}: ${String(v)}`)
                .join('; ')
            : '';
        setSubmitError(detailsText ? `${err.message}: ${detailsText}` : err.message);
      } else {
        setSubmitError('Failed to save template');
      }
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleAddOp = async (op: OperationDto) => {
    setSubmitError(null);
    try {
      const tmpl = editing ?? (await ensureTemplateSaved());
      await engineeringApi.processTemplates.steps.add(tmpl.id, op.id, tmpl.version ?? 0);
      const detail = await engineeringApi.processTemplates.getById(tmpl.id);
      setSteps(detail.steps ?? []);
      setEditing(detail);
      await loadTemplates();
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Failed to add operation');
    }
  };

  const handleRemoveStep = async (stepId: string) => {
    if (!editing) return;
    setSubmitError(null);
    try {
      await engineeringApi.processTemplates.steps.remove(editing.id, stepId, editing.version ?? 0);
      const detail = await engineeringApi.processTemplates.getById(editing.id);
      setSteps(detail.steps ?? []);
      setEditing(detail);
      await loadTemplates();
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Failed to remove step');
    }
  };

  const handleMoveStep = async (index: number, dir: -1 | 1) => {
    if (!editing) return;
    const target = index + dir;
    if (target < 0 || target >= steps.length) return;
    const reordered = [...steps];
    const [item] = reordered.splice(index, 1);
    if (!item) return;
    reordered.splice(target, 0, item);
    setSteps(reordered);
    try {
      await engineeringApi.processTemplates.steps.reorder(
        editing.id,
        reordered.map((s) => s.id),
        editing.version ?? 0,
      );
      const detail = await engineeringApi.processTemplates.getById(editing.id);
      setSteps(detail.steps ?? []);
      setEditing(detail);
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Failed to reorder steps');
    }
  };

  const handleToggleStatus = async (row: ProcessTemplateDto) => {
    try {
      if (row.status === 'DRAFT') {
        await engineeringApi.processTemplates.activate(row.id, row.version ?? 0);
      } else if (row.active) {
        await engineeringApi.processTemplates.deactivate(row.id, row.version ?? 0);
      } else {
        await engineeringApi.processTemplates.reactivate(row.id, row.version ?? 0);
      }
      await loadTemplates();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to update template status');
    }
  };

  const openClone = (row: ProcessTemplateDto) => {
    setCloneSource(row);
    setCloneCode(`${row.code}-COPY`);
    setCloneName(`${row.name} (Copy)`);
  };

  const handleCloneSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!cloneSource) return;
    setCloneBusy(true);
    try {
      await engineeringApi.processTemplates.clone(cloneSource.id, {
        code: cloneCode.trim(),
        name: cloneName.trim(),
      });
      setCloneSource(null);
      await loadTemplates();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to clone template');
    } finally {
      setCloneBusy(false);
    }
  };

  const availableOps = activeOps
    .filter((op) => !steps.some((s) => s.operationId === op.id))
    .filter((op) => {
      if (!opSearch.trim()) return true;
      const q = opSearch.trim().toLowerCase();
      return op.code.toLowerCase().includes(q) || op.name.toLowerCase().includes(q);
    });

  if (builderOpen) {
    return (
      <div className="w-full p-6 space-y-5 text-xs">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <button
              type="button"
              onClick={() => setBuilderOpen(false)}
              className="text-secondary font-semibold hover:underline mb-1"
            >
              ← Back to Process Templates
            </button>
            <h1 className="text-2xl font-bold">
              {editing ? `Edit Template (${editing.code})` : 'New Process Template'}
            </h1>
          </div>
          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={isSubmitting}
              onClick={() => void handleSave(false)}
              className="px-4 py-2 rounded-lg bg-surface-container-high font-semibold"
            >
              Save Draft
            </button>
            <button
              type="button"
              disabled={isSubmitting}
              onClick={() => void handleSave(true)}
              className="px-4 py-2 rounded-lg bg-primary-container text-on-primary font-bold"
            >
              Save &amp; Activate
            </button>
          </div>
        </div>

        {submitError && (
          <div className="p-3 rounded-xl bg-error/10 border border-error/30 text-error font-semibold">
            {submitError}
          </div>
        )}

        {/* Step 1: Template Basic Info */}
        <section className="bg-surface-container-lowest rounded-xl border border-outline-variant/40 p-4 grid grid-cols-1 md:grid-cols-3 gap-4">
          <div>
            <label className="block font-semibold mb-1">Template Code *</label>
            <input
              type="text"
              required
              disabled={Boolean(editing)}
              value={code}
              onChange={(e) => setCode(e.target.value)}
              placeholder="e.g. TMPL-APG-A"
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50 disabled:opacity-60 font-mono"
            />
          </div>
          <div>
            <label className="block font-semibold mb-1">Template Name *</label>
            <input
              type="text"
              required
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="e.g. APG Manufacturing Flow A"
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            />
          </div>
          <div>
            <label className="block font-semibold mb-1">Product Family</label>
            <select
              value={familyId}
              onChange={(e) => setFamilyId(e.target.value)}
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            >
              <option value="">General</option>
              {families.map((f) => (
                <option key={f.id} value={f.id}>
                  {f.code} — {f.name}
                </option>
              ))}
            </select>
          </div>
        </section>

        {/* Step 2 & 3: 2-Column Operations Library + Ordered Stages */}
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
          <section className="lg:col-span-5 bg-surface-container-lowest rounded-xl border border-outline-variant/40 p-4 space-y-3">
            <div className="font-bold text-sm">Master Operations Library</div>
            <input
              type="text"
              value={opSearch}
              onChange={(e) => setOpSearch(e.target.value)}
              placeholder="Search operations..."
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            />
            <div className="space-y-2 max-h-[420px] overflow-y-auto">
              {availableOps.map((op) => (
                <div
                  key={op.id}
                  className="flex items-center justify-between p-2.5 rounded-lg bg-surface-container-low border border-outline-variant/30"
                >
                  <div>
                    <div className="font-mono font-bold text-secondary">{op.code}</div>
                    <div className="font-semibold">{op.name}</div>
                    <div className="text-[11px] text-on-surface-variant">{op.sectionName}</div>
                  </div>
                  <button
                    type="button"
                    onClick={() => void handleAddOp(op)}
                    className="px-3 py-1 rounded-lg bg-secondary text-on-secondary font-bold"
                  >
                    + Add
                  </button>
                </div>
              ))}
              {availableOps.length === 0 && (
                <div className="text-on-surface-variant text-center py-6">No more active operations available.</div>
              )}
            </div>
          </section>

          <section className="lg:col-span-7 bg-surface-container-lowest rounded-xl border border-outline-variant/40 p-4 space-y-3">
            <div className="font-bold text-sm">Ordered Stages ({steps.length})</div>
            {steps.length === 0 ? (
              <div className="text-on-surface-variant text-center py-10 border border-dashed border-outline-variant rounded-xl">
                Click <strong>+ Add</strong> on an operation from the left to build the sequence.
              </div>
            ) : (
              <div className="space-y-2">
                {steps.map((s, idx) => (
                  <div
                    key={s.id}
                    draggable
                    onDragStart={() => setDragIdx(idx)}
                    onDragOver={(e) => e.preventDefault()}
                    onDrop={async () => {
                      if (dragIdx === null || dragIdx === idx || !editing) return;
                      const reordered = [...steps];
                      const [item] = reordered.splice(dragIdx, 1);
                      if (!item) return;
                      reordered.splice(idx, 0, item);
                      setDragIdx(null);
                      setSteps(reordered);
                      try {
                        await engineeringApi.processTemplates.steps.reorder(
                          editing.id,
                          reordered.map((st) => st.id),
                          editing.version ?? 0,
                        );
                        const detail = await engineeringApi.processTemplates.getById(editing.id);
                        setSteps(detail.steps ?? []);
                        setEditing(detail);
                      } catch (err) {
                        setSubmitError(err instanceof ApiError ? err.message : 'Failed to reorder steps');
                      }
                    }}
                    className="flex items-center justify-between p-3 rounded-lg bg-surface-container-low border border-outline-variant/30 cursor-grab active:cursor-grabbing"
                  >
                    <div className="flex items-center gap-3">
                      <span className="px-2 py-0.5 rounded bg-surface-container font-mono font-bold">
                        S{idx + 1}
                      </span>
                      <div>
                        <div className="font-mono font-bold text-secondary">{s.operationCode}</div>
                        <div className="font-semibold">{s.operationName}</div>
                      </div>
                    </div>
                    <div className="flex items-center gap-1">
                      <button
                        type="button"
                        onClick={() => void handleMoveStep(idx, -1)}
                        disabled={idx === 0}
                        className="px-2 py-1 rounded bg-surface-container-high disabled:opacity-40"
                      >
                        ↑
                      </button>
                      <button
                        type="button"
                        onClick={() => void handleMoveStep(idx, 1)}
                        disabled={idx === steps.length - 1}
                        className="px-2 py-1 rounded bg-surface-container-high disabled:opacity-40"
                      >
                        ↓
                      </button>
                      <button
                        type="button"
                        onClick={() => void handleRemoveStep(s.id)}
                        className="px-2.5 py-1 rounded bg-error/10 text-error font-semibold"
                      >
                        Remove
                      </button>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </section>
        </div>
      </div>
    );
  }

  return (
    <>
      <MasterDataPageShell
        title="Process Templates"
        subtitle="Ordered sequence of unique operations for manufacturing."
        newButtonLabel="New Template"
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
        renderExtraActions={(row) => (
          <button
            type="button"
            onClick={() => openClone(row)}
            className="px-2.5 py-1 rounded bg-surface-container-low hover:bg-surface-container-high font-semibold"
          >
            Clone
          </button>
        )}
        emptyMessage="No process templates found."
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
            key: 'stepCount',
            header: 'Steps',
            render: (r) => <span className="font-mono">{r.stepCount}</span>,
          },
          {
            key: 'usageCount',
            header: 'In Use',
            render: (r) => <span className="font-mono">{r.usageCount}</span>,
          },
          {
            key: 'status',
            header: 'Status',
            render: (r) => (
              <span
                className={`px-2 py-0.5 rounded-full font-semibold ${
                  r.active
                    ? 'bg-secondary-container text-on-secondary-container'
                    : 'bg-surface-container text-on-surface-variant'
                }`}
              >
                {r.status}
              </span>
            ),
          },
        ]}
        drawerOpen={false}
        drawerTitle=""
        onDrawerClose={() => {}}
        onDrawerSubmit={(e) => e.preventDefault()}
        drawerContent={null}
      />

      {cloneSource && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-primary/30 backdrop-blur-[1px] p-4">
          <form
            onSubmit={handleCloneSubmit}
            className="w-full max-w-sm bg-surface-container-lowest rounded-2xl border border-outline-variant/40 shadow-2xl p-6 space-y-4 text-xs"
          >
            <h3 className="text-base font-bold">Clone Template ({cloneSource.code})</h3>
            <div>
              <label className="block font-semibold mb-1">New Code *</label>
              <input
                type="text"
                required
                value={cloneCode}
                onChange={(e) => setCloneCode(e.target.value)}
                className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50 font-mono"
              />
            </div>
            <div>
              <label className="block font-semibold mb-1">New Name *</label>
              <input
                type="text"
                required
                value={cloneName}
                onChange={(e) => setCloneName(e.target.value)}
                className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
              />
            </div>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setCloneSource(null)}
                className="px-4 py-2 rounded-lg bg-surface-container-high font-semibold"
              >
                Cancel
              </button>
              <button
                type="submit"
                disabled={cloneBusy}
                className="px-4 py-2 rounded-lg bg-primary-container text-on-primary font-bold disabled:opacity-50"
              >
                {cloneBusy ? 'Cloning...' : 'Clone as Draft'}
              </button>
            </div>
          </form>
        </div>
      )}
    </>
  );
}
