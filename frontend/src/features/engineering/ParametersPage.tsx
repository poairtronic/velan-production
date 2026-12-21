import React, { useCallback, useEffect, useState } from 'react';
import {
  engineeringApi,
  type OperationFamilyDto,
  type ParameterDataType,
  type ParameterDto,
  type ParameterOptionDto,
  type UnitDto,
} from '@/lib/api/engineering';
import { ApiError } from '@/lib/api/client';
import { MasterDataPageShell } from './MasterDataPageShell';

const TYPE_LABELS: Record<ParameterDataType, string> = {
  NUMERIC: 'Numeric',
  YES_NO: 'Yes / No',
  SINGLE_SELECT: 'Single-select',
  TEXT: 'Text',
  SIGNATURE: 'Signature',
  IMAGE: 'Image',
};

export function ParametersPage(): React.JSX.Element {
  const [rows, setRows] = useState<ParameterDto[]>([]);
  const [units, setUnits] = useState<UnitDto[]>([]);
  const [families, setFamilies] = useState<OperationFamilyDto[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<'all' | 'active' | 'inactive'>('all');

  const [drawerOpen, setDrawerOpen] = useState(false);
  const [editing, setEditing] = useState<ParameterDto | null>(null);
  const [code, setCode] = useState('');
  const [name, setName] = useState('');
  const [description, setDescription] = useState('');
  const [operationFamilyId, setOperationFamilyId] = useState('');
  const [dataType, setDataType] = useState<ParameterDataType>('NUMERIC');
  const [unit, setUnit] = useState('');
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  // Options editor state (for SINGLE_SELECT)
  const [options, setOptions] = useState<ParameterOptionDto[]>([]);
  const [newOptCode, setNewOptCode] = useState('');
  const [newOptLabel, setNewOptLabel] = useState('');
  const [optBusy, setOptBusy] = useState(false);

  const loadParameters = useCallback(async () => {
    setIsLoading(true);
    setError(null);
    try {
      const listParams: { q?: string; active?: boolean } = {};
      if (search) listParams.q = search;
      if (statusFilter !== 'all') listParams.active = statusFilter === 'active';
      const [data, unitData, famData] = await Promise.all([
        engineeringApi.parameters.list(listParams),
        engineeringApi.units.list({ active: true }),
        engineeringApi.operationFamilies.list({ active: true }),
      ]);
      setRows(data);
      setUnits(unitData);
      setFamilies(famData);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load parameters');
    } finally {
      setIsLoading(false);
    }
  }, [search, statusFilter]);

  useEffect(() => {
    void loadParameters();
  }, [loadParameters]);

  const loadOptions = async (parameterId: string) => {
    try {
      const list = await engineeringApi.parameters.options.list(parameterId);
      setOptions(list);
    } catch {
      setOptions([]);
    }
  };

  const openCreate = () => {
    setEditing(null);
    setCode('');
    setName('');
    setDescription('');
    setOperationFamilyId('');
    setDataType('NUMERIC');
    setUnit(units[0]?.code ?? '');
    setOptions([]);
    setNewOptCode('');
    setNewOptLabel('');
    setSubmitError(null);
    setDrawerOpen(true);
  };

  const openEdit = (row: ParameterDto) => {
    setEditing(row);
    setCode(row.code);
    setName(row.name);
    setDescription(row.description ?? '');
    setOperationFamilyId(row.operationFamilyId ?? '');
    setDataType(row.dataType);
    setUnit(row.unit ?? '');
    setOptions([]);
    setNewOptCode('');
    setNewOptLabel('');
    setSubmitError(null);
    setDrawerOpen(true);
    if (row.dataType === 'SINGLE_SELECT') {
      void loadOptions(row.id);
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSubmitting(true);
    setSubmitError(null);
    try {
      const payloadUnit = dataType === 'NUMERIC' ? unit || null : null;
      const payloadKind = 'DYNAMIC';
      const payloadDesc = description.trim() || null;
      const payloadFamilyId = operationFamilyId || null;
      if (editing) {
        await engineeringApi.parameters.update(editing.id, {
          name: name.trim(),
          description: payloadDesc,
          operationFamilyId: payloadFamilyId,
          kind: payloadKind,
          dataType,
          unit: payloadUnit,
        });
        setDrawerOpen(false);
      } else {
        const created = await engineeringApi.parameters.create({
          code: code.trim(),
          name: name.trim(),
          description: payloadDesc,
          operationFamilyId: payloadFamilyId,
          kind: payloadKind,
          dataType,
          unit: payloadUnit,
        });
        if (dataType === 'SINGLE_SELECT') {
          setEditing(created);
          await loadOptions(created.id);
        } else {
          setDrawerOpen(false);
        }
      }
      await loadParameters();
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Failed to save parameter');
    } finally {
      setIsSubmitting(false);
    }
  };

  const handleToggleStatus = async (row: ParameterDto) => {
    try {
      await engineeringApi.parameters.updateStatus(row.id, { active: !row.active });
      await loadParameters();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to update parameter status');
    }
  };

  const handleAddOption = async () => {
    if (!editing || !newOptCode.trim() || !newOptLabel.trim()) return;
    setOptBusy(true);
    try {
      await engineeringApi.parameters.options.create(editing.id, {
        code: newOptCode.trim(),
        label: newOptLabel.trim(),
      });
      setNewOptCode('');
      setNewOptLabel('');
      await loadOptions(editing.id);
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Failed to add option');
    } finally {
      setOptBusy(false);
    }
  };

  const handleMoveOption = async (index: number, dir: -1 | 1) => {
    if (!editing) return;
    const target = index + dir;
    if (target < 0 || target >= options.length) return;
    const reordered = [...options];
    const [item] = reordered.splice(index, 1);
    if (!item) return;
    reordered.splice(target, 0, item);
    setOptions(reordered);
    await engineeringApi.parameters.options.reorder(
      editing.id,
      reordered.map((o) => o.id),
    );
  };

  const handleToggleOption = async (opt: ParameterOptionDto) => {
    if (!editing) return;
    await engineeringApi.parameters.options.updateStatus(editing.id, opt.id, { active: !opt.active });
    await loadOptions(editing.id);
  };

  return (
    <MasterDataPageShell
      title="Parameters"
      subtitle="Static parameters combined into checklists (Numeric, Yes/No, Single-select, Text, Signature, Image)."
      newButtonLabel="New Parameter"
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
      emptyMessage="No parameters found."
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
          key: 'dataType',
          header: 'Type',
          render: (r) => (
            <span className="px-2 py-0.5 rounded bg-surface-container font-semibold">
              {TYPE_LABELS[r.dataType] ?? r.dataType}
            </span>
          ),
        },
        {
          key: 'unit',
          header: 'Unit',
          render: (r) => (
            <span className="font-mono text-on-surface-variant">
              {r.dataType === 'NUMERIC' ? r.unit || '—' : '—'}
            </span>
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
      drawerTitle={editing ? `Edit Parameter (${editing.code})` : 'New Parameter'}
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
              placeholder="e.g. PRM-RPM"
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
              placeholder="e.g. Spindle RPM"
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            />
          </div>
          <div>
            <label className="block font-semibold mb-1">Description (visible to operator)</label>
            <textarea
              rows={2}
              value={description}
              onChange={(e) => setDescription(e.target.value)}
              placeholder="Instructions or notes shown to the operator..."
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            />
          </div>
          <div>
            <label className="block font-semibold mb-1">Operation Family (Optional)</label>
            <select
              value={operationFamilyId}
              onChange={(e) => setOperationFamilyId(e.target.value)}
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            >
              <option value="">General (Default)</option>
              {families.map((f) => (
                <option key={f.id} value={f.id}>
                  {f.code} — {f.name}
                </option>
              ))}
            </select>
          </div>
          <div>
            <label className="block font-semibold mb-1">Type *</label>
            <select
              value={dataType}
              onChange={(e) => setDataType(e.target.value as ParameterDataType)}
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
            >
              {(Object.keys(TYPE_LABELS) as ParameterDataType[]).map((t) => (
                <option key={t} value={t}>
                  {TYPE_LABELS[t]}
                </option>
              ))}
            </select>
          </div>

          {dataType === 'NUMERIC' && (
            <div>
              <label className="block font-semibold mb-1">Unit (Active Units)</label>
              <select
                value={unit}
                onChange={(e) => setUnit(e.target.value)}
                className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
              >
                <option value="">None</option>
                {units.map((u) => (
                  <option key={u.id} value={u.code}>
                    {u.code} — {u.name}
                  </option>
                ))}
              </select>
            </div>
          )}

          {dataType === 'SINGLE_SELECT' && (
            <div className="pt-3 border-t border-outline-variant/30 space-y-2">
              <div className="flex items-center justify-between">
                <span className="font-bold">Single-Select Options (min 2 active)</span>
                <span className="text-[11px] text-on-surface-variant">
                  {options.filter((o) => o.active).length} active
                </span>
              </div>
              {!editing ? (
                <p className="text-on-surface-variant">
                  Click <strong>Save</strong> first to create the parameter, then add options here.
                </p>
              ) : (
                <>
                  <div className="flex gap-2">
                    <input
                      type="text"
                      value={newOptCode}
                      onChange={(e) => setNewOptCode(e.target.value)}
                      placeholder="Code"
                      className="w-24 px-2 py-1.5 rounded bg-surface-container-low border border-outline-variant/50 font-mono"
                    />
                    <input
                      type="text"
                      value={newOptLabel}
                      onChange={(e) => setNewOptLabel(e.target.value)}
                      placeholder="Label"
                      className="flex-1 px-2 py-1.5 rounded bg-surface-container-low border border-outline-variant/50"
                    />
                    <button
                      type="button"
                      disabled={optBusy}
                      onClick={() => void handleAddOption()}
                      className="px-3 py-1.5 rounded bg-secondary text-on-secondary font-bold"
                    >
                      Add
                    </button>
                  </div>
                  <div className="space-y-1.5">
                    {options.map((opt, idx) => (
                      <div
                        key={opt.id}
                        className="flex items-center justify-between p-2 rounded-lg bg-surface-container-low border border-outline-variant/30"
                      >
                        <div>
                          <span className="font-mono font-bold mr-2">{opt.code}</span>
                          <span>{opt.label}</span>
                        </div>
                        <div className="flex items-center gap-1">
                          <button
                            type="button"
                            onClick={() => void handleMoveOption(idx, -1)}
                            disabled={idx === 0}
                            className="px-1.5 py-0.5 rounded bg-surface-container-high disabled:opacity-40"
                          >
                            ↑
                          </button>
                          <button
                            type="button"
                            onClick={() => void handleMoveOption(idx, 1)}
                            disabled={idx === options.length - 1}
                            className="px-1.5 py-0.5 rounded bg-surface-container-high disabled:opacity-40"
                          >
                            ↓
                          </button>
                          <button
                            type="button"
                            onClick={() => void handleToggleOption(opt)}
                            className={`px-2 py-0.5 rounded font-semibold ${
                              opt.active ? 'bg-error/10 text-error' : 'bg-secondary-container text-on-secondary-container'
                            }`}
                          >
                            {opt.active ? 'Off' : 'On'}
                          </button>
                        </div>
                      </div>
                    ))}
                  </div>
                </>
              )}
            </div>
          )}
        </>
      }
    />
  );
}
