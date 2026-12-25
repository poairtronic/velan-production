import { useEffect, useMemo, useState } from 'react';
import { AttentionItem, qualityApi } from '@/lib/api/types/quality';

type ActionType = 'EXTRA_PROCESS' | 'RETURN' | 'CONTINUE' | 'REJECT_AND_RESTART';
type ReturnModeType = 'RANGE' | 'SINGLE_SKIP' | 'SINGLE_PLUS_FAILED';

interface ToleranceDraftRow {
  id: string;
  parameterName: string;
  min: string;
  max: string;
  target: string;
}

const makeRow = (): ToleranceDraftRow => ({
  id: crypto.randomUUID(),
  parameterName: '',
  min: '',
  max: '',
  target: '',
});

export function AttentionPage() {
  const [items, setItems] = useState<AttentionItem[]>([]);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const [action, setAction] = useState<ActionType>('EXTRA_PROCESS');
  const [reason, setReason] = useState('');

  // Options for picked SC + product + failed operation
  const [earlierOps, setEarlierOps] = useState<
    Array<{ snapshot_step_id: string; step_order: number; operation_name: string }>
  >([]);
  const [extraOps, setExtraOps] = useState<
    Array<{ operation_id: string; operation_name: string; operation_kind: string }>
  >([]);

  // A3: Extra operation
  const [extraOperationId, setExtraOperationId] = useState('');
  const [tolRows, setTolRows] = useState<ToleranceDraftRow[]>([makeRow()]);

  // A4: Return
  const [targetSnapshotStepId, setTargetSnapshotStepId] = useState('');
  const [returnMode, setReturnMode] = useState<ReturnModeType>('RANGE');

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await qualityApi.listAttention('OPEN');
      setItems(res || []);
      setSelectedIds([]);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load Attention queue');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const selectedItems = useMemo(
    () => items.filter((it) => selectedIds.includes(it.exceptionId)),
    [items, selectedIds],
  );

  const anchor = selectedItems[0] || null;
  const groupKey = (it: AttentionItem) => `${it.scId}::${it.scProductId}::${it.snapshotStepId}`;
  const anchorKey = anchor ? groupKey(anchor) : null;

  useEffect(() => {
    if (!anchor) {
      setEarlierOps([]);
      setExtraOps([]);
      setTargetSnapshotStepId('');
      setExtraOperationId('');
      return;
    }
    void qualityApi
      .getAttentionOptions(anchor.scProductId, anchor.snapshotStepId)
      .then((res) => {
        setEarlierOps(res.earlierOperations || []);
        setExtraOps(res.extraOperations || []);
        if (res.earlierOperations?.length && !targetSnapshotStepId) {
          setTargetSnapshotStepId(res.earlierOperations[0]!.snapshot_step_id);
        }
      })
      .catch(() => {});
  }, [anchor?.scProductId, anchor?.snapshotStepId]);

  const toggleSelect = (item: AttentionItem) => {
    setError(null);
    if (selectedIds.includes(item.exceptionId)) {
      setSelectedIds((prev) => prev.filter((id) => id !== item.exceptionId));
      return;
    }
    if (anchorKey && groupKey(item) !== anchorKey) {
      setError('You can only select multiple pieces from the same SC, product, and operation.');
      return;
    }
    setSelectedIds((prev) => [...prev, item.exceptionId]);
  };

  const handleSelectAllSameGroup = (item: AttentionItem) => {
    const key = groupKey(item);
    const matching = items.filter((it) => groupKey(it) === key).map((it) => it.exceptionId);
    setSelectedIds(matching);
    setError(null);
  };

  const updateTolRow = (id: string, patch: Partial<ToleranceDraftRow>) => {
    setTolRows((prev) => prev.map((r) => (r.id === id ? { ...r, ...patch } : r)));
  };

  const handleExecute = async () => {
    if (selectedItems.length === 0) {
      setError('Select at least one failed piece.');
      return;
    }
    setError(null);
    setMessage(null);

    const trimmedReason = reason.trim();
    if (action === 'CONTINUE' && trimmedReason === '') {
      setError('Reason is mandatory for Accept as is.');
      return;
    }

    let customToleranceRows:
      | Array<{ parameterName: string; minValue: number; maxValue: number; targetValue: number }>
      | undefined;

    if (action === 'EXTRA_PROCESS') {
      if (!extraOperationId) {
        setError('Please pick an extra operation.');
        return;
      }
      if (tolRows.length === 0) {
        setError('Add at least one tolerance row for the extra operation.');
        return;
      }
      const parsed = [];
      const seenNames = new Set<string>();
      for (let i = 0; i < tolRows.length; i++) {
        const r = tolRows[i]!;
        const name = r.parameterName.trim();
        if (!name) {
          setError(`Parameter name is required on row #${i + 1}.`);
          return;
        }
        if (seenNames.has(name.toLowerCase())) {
          setError(`Duplicate parameter name '${name}'.`);
          return;
        }
        seenNames.add(name.toLowerCase());
        if (r.min.trim() === '' || r.max.trim() === '' || r.target.trim() === '') {
          setError(`Min, Max, and Target are all required for '${name}'.`);
          return;
        }
        const minV = Number(r.min);
        const maxV = Number(r.max);
        const tgtV = Number(r.target);
        if (Number.isNaN(minV) || Number.isNaN(maxV) || Number.isNaN(tgtV)) {
          setError(`Invalid number in tolerance row '${name}'.`);
          return;
        }
        if (minV > tgtV || tgtV > maxV) {
          setError(`Row '${name}' must satisfy Min <= Target <= Max.`);
          return;
        }
        parsed.push({ parameterName: name, minValue: minV, maxValue: maxV, targetValue: tgtV });
      }
      customToleranceRows = parsed;
    }

    if (action === 'RETURN') {
      if (!targetSnapshotStepId) {
        setError('Please select an earlier operation to return to.');
        return;
      }
    }

    setSubmitting(true);
    try {
      const res = await qualityApi.decideAndExecute(
        {
          exceptions: selectedItems.map((it) => ({
            exceptionId: it.exceptionId,
            expectedVersion: it.version,
          })),
          action,
          ...(trimmedReason ? { reason: trimmedReason } : {}),
          ...(action === 'EXTRA_PROCESS'
            ? {
                extraOperationId,
                ...(customToleranceRows ? { customToleranceRows } : {}),
              }
            : {}),
          ...(action === 'RETURN' ? { targetSnapshotStepId, returnMode } : {}),
        },
        crypto.randomUUID(),
      );
      setMessage(
        `Executed ${res.action} for ${res.processedCount} piece(s). Items moved out of Attention.`,
      );
      setReason('');
      setTolRows([makeRow()]);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to execute disposition');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Attention</h1>
          <p className="text-sm text-slate-500">
            QC failed pieces awaiting PM / Admin decision. Select one or many pieces of the same SC, product, and operation.
          </p>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          className="px-4 py-2 rounded bg-slate-800 text-white text-sm hover:bg-slate-700"
        >
          Refresh
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading failed QC pieces...</div>
        ) : items.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No open failed QC items need attention.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50 text-xs">
              <tr>
                <th className="px-3 py-3 text-left">Select</th>
                <th className="px-3 py-3 text-left">SC / Product</th>
                <th className="px-3 py-3 text-left">Piece</th>
                <th className="px-3 py-3 text-left">Failed Operation</th>
                <th className="px-3 py-3 text-left">Values (Op / QC)</th>
                <th className="px-3 py-3 text-left">Fail Description</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {items.map((item) => {
                const isSelected = selectedIds.includes(item.exceptionId);
                const incompatible = Boolean(anchorKey && groupKey(item) !== anchorKey && !isSelected);
                return (
                  <tr
                    key={item.exceptionId}
                    className={isSelected ? 'bg-indigo-50/50' : incompatible ? 'opacity-50' : 'hover:bg-slate-50'}
                  >
                    <td className="px-3 py-2 align-top">
                      <div className="flex flex-col gap-1 items-start">
                        <input
                          type="checkbox"
                          checked={isSelected}
                          disabled={incompatible}
                          title={incompatible ? 'Select pieces from the same SC, product, and operation' : ''}
                          onChange={() => toggleSelect(item)}
                        />
                        {!incompatible && (
                          <button
                            type="button"
                            onClick={() => handleSelectAllSameGroup(item)}
                            className="text-[10px] text-indigo-600 hover:underline whitespace-nowrap"
                          >
                            All in group
                          </button>
                        )}
                      </div>
                    </td>
                    <td className="px-3 py-2 align-top">
                      <div className="font-mono font-semibold">{item.scNumber}</div>
                      <div className="text-xs text-slate-600">{item.productName}</div>
                    </td>
                    <td className="px-3 py-2 align-top font-mono font-semibold">
                      {item.serialNumber}
                      {item.attemptNo > 1 && (
                        <div className="text-[10px] text-slate-500 font-sans">Attempt #{item.attemptNo}</div>
                      )}
                    </td>
                    <td className="px-3 py-2 align-top">
                      <div className="font-medium">{item.operationName}</div>
                      <div className="text-[11px] text-slate-500">Step {item.stepOrder}</div>
                    </td>
                    <td className="px-3 py-2 align-top">
                      {item.values.length === 0 ? (
                        <span className="text-xs text-slate-400">No values</span>
                      ) : (
                        <div className="space-y-1">
                          {item.values.map((v) => {
                            const qcFail = v.qcResult === 'FAIL';
                            const opFail = v.operatorResult === 'FAIL';
                            return (
                              <div
                                key={v.stepParameterId}
                                className={`text-[11px] rounded px-2 py-0.5 border ${
                                  qcFail
                                    ? 'bg-rose-50 border-rose-200 text-rose-800'
                                    : opFail
                                      ? 'bg-amber-50 border-amber-200 text-amber-800'
                                      : 'bg-slate-50 border-slate-200 text-slate-700'
                                }`}
                              >
                                <span className="font-semibold">{v.parameterName}</span>
                                {v.kind === 'DYNAMIC' && (v.minValue != null || v.maxValue != null) && (
                                  <span className="text-slate-500">
                                    {' '}
                                    [{v.minValue ?? '-'} / {v.targetValue ?? '-'} / {v.maxValue ?? '-'}]
                                  </span>
                                )}
                                : Op <strong>{v.operatorValue ?? '-'}</strong> | QC{' '}
                                <strong>{v.qcValue ?? '-'}</strong>
                              </div>
                            );
                          })}
                        </div>
                      )}
                    </td>
                    <td className="px-3 py-2 align-top text-xs text-slate-700 max-w-xs">
                      {item.failDescription || '-'}
                      {item.raisedAt && (
                        <div className="text-[10px] text-slate-400 mt-1">
                          {new Date(item.raisedAt).toLocaleString()}
                          {item.raisedByName ? ` · ${item.raisedByName}` : ''}
                        </div>
                      )}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </div>

      {selectedItems.length > 0 && anchor && (
        <div className="bg-white rounded-lg border border-indigo-200 shadow-sm p-5 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2 border-b pb-3">
            <div>
              <h2 className="text-base font-semibold text-slate-900">
                Decide &amp; Execute ({selectedItems.length} piece{selectedItems.length > 1 ? 's' : ''})
              </h2>
              <p className="text-xs text-slate-600">
                {anchor.scNumber} · {anchor.productName} · {anchor.operationName}
              </p>
            </div>
            <button
              type="button"
              onClick={() => setSelectedIds([])}
              className="text-xs text-slate-500 hover:underline"
            >
              Clear selection
            </button>
          </div>

          <div className="grid grid-cols-2 md:grid-cols-4 gap-2">
            {(
              [
                ['EXTRA_PROCESS', '1. Extra Operation'],
                ['RETURN', '2. Return to Earlier Op'],
                ['CONTINUE', '3. Accept As Is'],
                ['REJECT_AND_RESTART', '4. Reject & Remake'],
              ] as const
            ).map(([key, label]) => (
              <button
                key={key}
                type="button"
                onClick={() => {
                  setAction(key);
                  setError(null);
                }}
                className={`px-3 py-2 rounded text-sm font-semibold border ${
                  action === key
                    ? 'bg-indigo-600 text-white border-indigo-600'
                    : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                }`}
              >
                {label}
              </button>
            ))}
          </div>

          {action === 'EXTRA_PROCESS' && (
            <div className="space-y-3 bg-slate-50 border rounded p-4">
              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">
                  Pick Extra Operation *
                </label>
                <select
                  value={extraOperationId}
                  onChange={(e) => setExtraOperationId(e.target.value)}
                  className="w-full md:w-96 border rounded px-3 py-2 text-sm bg-white"
                >
                  <option value="">-- Select operation --</option>
                  {extraOps.map((op) => (
                    <option key={op.operation_id} value={op.operation_id}>
                      {op.operation_name} ({op.operation_kind})
                    </option>
                  ))}
                </select>
                <p className="text-[11px] text-slate-500 mt-1">
                  Static parameters &amp; checklists come from this operation. Enter the tolerance rows below — they apply only to these selected pieces&apos; extra operation.
                </p>
              </div>

              <div className="space-y-2">
                <div className="text-xs font-semibold text-slate-700">
                  Tolerance Rows (all 4 fields required, Min &lt;= Target &lt;= Max) *
                </div>
                {tolRows.map((row, idx) => (
                  <div key={row.id} className="grid grid-cols-1 md:grid-cols-12 gap-2 items-center">
                    <input
                      className="md:col-span-5 border rounded px-2.5 py-1.5 text-sm bg-white"
                      placeholder={`Parameter Name #${idx + 1}`}
                      value={row.parameterName}
                      onChange={(e) => updateTolRow(row.id, { parameterName: e.target.value })}
                    />
                    <input
                      type="number"
                      step="any"
                      className="md:col-span-2 border rounded px-2.5 py-1.5 text-sm bg-white"
                      placeholder="Min"
                      value={row.min}
                      onChange={(e) => updateTolRow(row.id, { min: e.target.value })}
                    />
                    <input
                      type="number"
                      step="any"
                      className="md:col-span-2 border rounded px-2.5 py-1.5 text-sm bg-white"
                      placeholder="Target"
                      value={row.target}
                      onChange={(e) => updateTolRow(row.id, { target: e.target.value })}
                    />
                    <input
                      type="number"
                      step="any"
                      className="md:col-span-2 border rounded px-2.5 py-1.5 text-sm bg-white"
                      placeholder="Max"
                      value={row.max}
                      onChange={(e) => updateTolRow(row.id, { max: e.target.value })}
                    />
                    <div className="md:col-span-1 flex justify-end">
                      {tolRows.length > 1 && (
                        <button
                          type="button"
                          onClick={() => setTolRows((prev) => prev.filter((r) => r.id !== row.id))}
                          className="text-xs text-rose-600 hover:underline"
                        >
                          Remove
                        </button>
                      )}
                    </div>
                  </div>
                ))}
                <button
                  type="button"
                  onClick={() => setTolRows((prev) => [...prev, makeRow()])}
                  className="text-xs font-semibold text-indigo-600 hover:underline"
                >
                  + Add tolerance row
                </button>
              </div>
            </div>
          )}

          {action === 'RETURN' && (
            <div className="space-y-3 bg-slate-50 border rounded p-4">
              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">
                  Earlier Operation *
                </label>
                {earlierOps.length === 0 ? (
                  <div className="text-xs text-amber-800 bg-amber-50 border border-amber-200 rounded p-2">
                    No earlier IN_HOUSE/QC operations exist before Step {anchor.stepOrder}.
                  </div>
                ) : (
                  <select
                    value={targetSnapshotStepId}
                    onChange={(e) => setTargetSnapshotStepId(e.target.value)}
                    className="w-full md:w-96 border rounded px-3 py-2 text-sm bg-white"
                  >
                    <option value="">-- Select earlier operation --</option>
                    {earlierOps.map((op) => (
                      <option key={op.snapshot_step_id} value={op.snapshot_step_id}>
                        Step {op.step_order}: {op.operation_name}
                      </option>
                    ))}
                  </select>
                )}
              </div>

              <div className="space-y-1.5 text-xs">
                <div className="font-semibold text-slate-700">Return Mode *</div>
                <label className="flex items-start gap-2 cursor-pointer">
                  <input
                    type="radio"
                    name="returnMode"
                    checked={returnMode === 'RANGE'}
                    onChange={() => setReturnMode('RANGE')}
                  />
                  <span>
                    <strong>(a) Redo range:</strong> redo from selected operation through the failed one, then continue.
                  </span>
                </label>
                <label className="flex items-start gap-2 cursor-pointer">
                  <input
                    type="radio"
                    name="returnMode"
                    checked={returnMode === 'SINGLE_SKIP'}
                    onChange={() => setReturnMode('SINGLE_SKIP')}
                  />
                  <span>
                    <strong>(b) Redo target only:</strong> after it passes, mark failed op resolved by return and go to the operation after the failed one.
                  </span>
                </label>
                <label className="flex items-start gap-2 cursor-pointer">
                  <input
                    type="radio"
                    name="returnMode"
                    checked={returnMode === 'SINGLE_PLUS_FAILED'}
                    onChange={() => setReturnMode('SINGLE_PLUS_FAILED')}
                  />
                  <span>
                    <strong>(c) Redo target + failed op:</strong> redo only the selected op and the failed op (intermediate PASSED ops stay untouched), then continue.
                  </span>
                </label>
              </div>
            </div>
          )}

          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1">
              Reason / Note {action === 'CONTINUE' ? '*' : '(optional)'}
            </label>
            <textarea
              rows={2}
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              placeholder={
                action === 'CONTINUE'
                  ? 'Mandatory reason to Accept as is...'
                  : 'Optional note...'
              }
              className="w-full border rounded px-3 py-2 text-sm bg-white"
            />
          </div>

          <div className="flex justify-end">
            <button
              type="button"
              disabled={submitting || (action === 'RETURN' && earlierOps.length === 0)}
              onClick={() => void handleExecute()}
              className="px-5 py-2 rounded bg-indigo-600 text-white text-sm font-semibold hover:bg-indigo-500 disabled:opacity-50"
            >
              {submitting ? 'Executing...' : `Confirm & Execute (${selectedItems.length})`}
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
