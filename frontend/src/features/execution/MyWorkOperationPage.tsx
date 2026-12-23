import { useEffect, useMemo, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { executionApi } from '@/lib/api/types/execution';
import { apiRequest } from '@/lib/api/client';

interface DrawingItem {
  id: string;
  file_name: string;
  content_type?: string;
  download_url: string;
}

interface ParamDef {
  parameterId: string;
  parameterName: string;
  kind: string;
  dataType: string;
  minValue?: number;
  maxValue?: number;
}

interface CellVal {
  stepParameterId: string;
  valNumeric?: number;
  valBool?: boolean;
  valText?: string;
  toleranceFlag?: string;
}

interface OpRow {
  pieceOperationId: string;
  serialNumber: string;
  status: string;
  version: number;
  cells: CellVal[];
}

export function MyWorkOperationPage() {
  const [searchParams] = useSearchParams();
  const entryId = searchParams.get('entryId') || '';
  const [parameters, setParameters] = useState<ParamDef[]>([]);
  const [rows, setRows] = useState<OpRow[]>([]);
  const [drawings, setDrawings] = useState<DrawingItem[]>([]);
  const [drafts, setDrafts] = useState<Record<string, Record<string, unknown>>>({});
  const [completionChoice, setCompletionChoice] = useState<Record<string, 'COMPLETED' | 'NOT_COMPLETED'>>({});
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const openedForEntryRef = useRef<string | null>(null);
  const loadGrid = async () => {
    if (!entryId) return;
    setLoading(true);
    setError(null);
    try {
      if (openedForEntryRef.current !== entryId) {
        openedForEntryRef.current = entryId;
        await executionApi.openPieceOperations(entryId, [], crypto.randomUUID());
      }
      const [res, drRes] = await Promise.all([
        executionApi.getOperatorGrid(entryId),
        apiRequest<DrawingItem[]>(`/api/v1/piece-operations/drawings?entryId=${entryId}`).catch(() => []),
      ]);
      setDrawings(drRes || []);
      const loadedParams = res.parameters || [];
      const loadedRows = res.rows || [];
      setParameters(loadedParams);
      setRows(loadedRows);
      const initChoice: Record<string, 'COMPLETED' | 'NOT_COMPLETED'> = {};
      loadedRows.forEach((r) => {
        initChoice[r.pieceOperationId] = 'COMPLETED';
      });
      setCompletionChoice(initChoice);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load operator grid');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadGrid();
  }, [entryId]);

  const checklistParams = useMemo(
    () => parameters.filter((p) => p.dataType === 'BOOLEAN' || p.kind === 'CHECKLIST'),
    [parameters],
  );
  const toleranceParams = useMemo(
    () => parameters.filter((p) => p.dataType !== 'BOOLEAN' && p.kind !== 'CHECKLIST' && (p.minValue != null || p.maxValue != null)),
    [parameters],
  );
  const otherParams = useMemo(
    () => parameters.filter((p) => p.dataType !== 'BOOLEAN' && p.kind !== 'CHECKLIST' && p.minValue == null && p.maxValue == null),
    [parameters],
  );

  const setCellDraft = (pieceOperationId: string, paramId: string, value: unknown) => {
    setDrafts((prev) => ({
      ...prev,
      [pieceOperationId]: { ...(prev[pieceOperationId] || {}), [paramId]: value },
    }));
  };

  const getCellValue = (row: OpRow, param: ParamDef): string | boolean => {
    const draft = drafts[row.pieceOperationId]?.[param.parameterId];
    if (draft !== undefined) {
      return param.dataType === 'BOOLEAN' ? Boolean(draft) : String(draft);
    }
    const existing = row.cells.find((c) => c.stepParameterId === param.parameterId);
    if (!existing) return param.dataType === 'BOOLEAN' ? false : '';
    if (param.dataType === 'BOOLEAN') return Boolean(existing.valBool);
    if (existing.valNumeric != null) return String(existing.valNumeric);
    return existing.valText ?? '';
  };

  const handleSaveDraft = async () => {
    if (!entryId) return;
    setError(null);
    setMessage(null);
    try {
      const payloadRows = rows
        .filter((r) => drafts[r.pieceOperationId])
        .map((r) => ({
          pieceOperationId: r.pieceOperationId,
          version: r.version,
          cells: Object.entries(drafts[r.pieceOperationId] || {}).map(([stepParameterId, value]) => ({
            stepParameterId,
            value,
          })),
        }));
      if (payloadRows.length === 0) {
        setMessage('No unsaved changes.');
        return;
      }
      const res = await executionApi.saveOperatorGrid(entryId, payloadRows);
      setMessage(`Saved ${res.savedRowCount} row(s), ${res.savedCellCount} cell(s).`);
      setDrafts({});
      await loadGrid();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Save draft failed');
    }
  };

  const completedRows = useMemo(
    () => rows.filter((r) => r.status !== 'QC_PENDING' && r.status !== 'COMPLETED' && completionChoice[r.pieceOperationId] === 'COMPLETED'),
    [rows, completionChoice],
  );
  const notCompletedCount = useMemo(
    () => rows.filter((r) => r.status !== 'QC_PENDING' && r.status !== 'COMPLETED' && completionChoice[r.pieceOperationId] === 'NOT_COMPLETED').length,
    [rows, completionChoice],
  );

  const handleConfirmSubmit = async () => {
    if (!entryId) return;
    setConfirmOpen(false);
    setError(null);
    setMessage(null);
    try {
      const payloadRows = rows
        .filter((r) => drafts[r.pieceOperationId])
        .map((r) => ({
          pieceOperationId: r.pieceOperationId,
          version: r.version,
          cells: Object.entries(drafts[r.pieceOperationId] || {}).map(([stepParameterId, value]) => ({
            stepParameterId,
            value,
          })),
        }));
      if (payloadRows.length > 0) {
        await executionApi.saveOperatorGrid(entryId, payloadRows);
        setDrafts({});
      }
      if (completedRows.length > 0) {
        const res = await executionApi.submitOperatorOperations(
          entryId,
          completedRows.map((r) => ({ pieceOperationId: r.pieceOperationId, version: r.version })),
          crypto.randomUUID(),
        );
        setMessage(`Submitted ${res.submittedCount} piece(s) to QC. ${notCompletedCount} piece(s) kept pending.`);
      } else {
        setMessage(`Saved draft. ${notCompletedCount} piece(s) kept pending (Not completed).`);
      }
      await loadGrid();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Submit failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Operator Operation</h1>
          <p className="text-sm text-slate-500">
            Enter Checklist, Tolerance, and Parameter values. Out-of-tolerance values warn only and never block submit.
          </p>
        </div>
        <div className="flex gap-2">
          <button onClick={() => void handleSaveDraft()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
            Save Draft
          </button>
          <button
            disabled={rows.length === 0}
            onClick={() => setConfirmOpen(true)}
            className="px-4 py-2 rounded bg-emerald-600 text-white text-sm disabled:opacity-50"
          >
            Submit
          </button>
        </div>
      </div>

      {!entryId && <div className="p-3 rounded bg-amber-50 border border-amber-200 text-amber-800 text-sm">Open a job from My Work to load its grid.</div>}
      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      {drawings.length > 0 && (
        <div className="bg-white rounded border border-slate-200 p-4 space-y-3">
          <h2 className="text-sm font-semibold text-slate-800">Product &amp; SC Drawings ({drawings.length})</h2>
          <div className="space-y-3">
            {drawings.map((d) => {
              const isPdf = (d.content_type || '').toLowerCase().includes('pdf') || d.file_name.toLowerCase().endsWith('.pdf');
              return isPdf ? (
                <div key={d.id} className="border rounded p-2 space-y-1">
                  <div className="text-xs font-medium text-slate-600">{d.file_name}</div>
                  <iframe src={d.download_url} title={d.file_name} className="w-full h-96 border rounded" />
                </div>
              ) : (
                <a
                  key={d.id}
                  href={d.download_url}
                  target="_blank"
                  rel="noreferrer"
                  className="inline-block px-3 py-1.5 rounded border text-xs text-indigo-600 hover:bg-slate-50 mr-2"
                >
                  Download {d.file_name}
                </a>
              );
            })}
          </div>
        </div>
      )}

      {loading ? (
        <div className="p-6 text-sm text-slate-500 bg-white rounded border">Loading operation...</div>
      ) : rows.length === 0 ? (
        <div className="p-6 text-sm text-slate-500 bg-white rounded border">No opened piece operations in this job.</div>
      ) : (
        <div className="space-y-4">
          {rows.map((row) => {
            const locked = row.status === 'QC_PENDING' || row.status === 'COMPLETED';
            return (
              <div key={row.pieceOperationId} className="bg-white rounded border border-slate-200 p-4 space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-2 border-b pb-2">
                  <div className="flex items-center gap-3">
                    <span className="font-mono font-semibold text-slate-900">{row.serialNumber}</span>
                    <span className="px-2 py-0.5 text-xs rounded bg-slate-100 text-slate-700">{row.status}</span>
                  </div>
                  <div className="flex items-center gap-4 text-sm">
                    <label className="flex items-center gap-1 cursor-pointer">
                      <input
                        type="radio"
                        disabled={locked}
                        name={`choice-${row.pieceOperationId}`}
                        checked={completionChoice[row.pieceOperationId] === 'COMPLETED'}
                        onChange={() => setCompletionChoice((p) => ({ ...p, [row.pieceOperationId]: 'COMPLETED' }))}
                      />
                      <span>Completed</span>
                    </label>
                    <label className="flex items-center gap-1 cursor-pointer">
                      <input
                        type="radio"
                        disabled={locked}
                        name={`choice-${row.pieceOperationId}`}
                        checked={completionChoice[row.pieceOperationId] === 'NOT_COMPLETED'}
                        onChange={() => setCompletionChoice((p) => ({ ...p, [row.pieceOperationId]: 'NOT_COMPLETED' }))}
                      />
                      <span>Not completed</span>
                    </label>
                  </div>
                </div>

                {checklistParams.length > 0 && (
                  <div>
                    <h3 className="text-xs font-semibold uppercase text-slate-500 mb-2">Checklist Values</h3>
                    <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
                      {checklistParams.map((p) => (
                        <label key={p.parameterId} className="flex items-center gap-2 text-sm border rounded p-2">
                          <input
                            type="checkbox"
                            disabled={locked}
                            checked={Boolean(getCellValue(row, p))}
                            onChange={(e) => setCellDraft(row.pieceOperationId, p.parameterId, e.target.checked)}
                          />
                          <span>{p.parameterName}</span>
                        </label>
                      ))}
                    </div>
                  </div>
                )}

                {toleranceParams.length > 0 && (
                  <div>
                    <h3 className="text-xs font-semibold uppercase text-slate-500 mb-2">Tolerance Values</h3>
                    <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
                      {toleranceParams.map((p) => {
                        const valStr = String(getCellValue(row, p));
                        const num = valStr !== '' ? Number(valStr) : NaN;
                        const outOfTol =
                          !Number.isNaN(num) &&
                          ((p.minValue != null && num < p.minValue) || (p.maxValue != null && num > p.maxValue));
                        return (
                          <div key={p.parameterId} className="border rounded p-2 space-y-1">
                            <div className="flex justify-between text-xs text-slate-600">
                              <span className="font-medium">{p.parameterName}</span>
                              <span>Min: {p.minValue ?? '-'} | Max: {p.maxValue ?? '-'}</span>
                            </div>
                            <input
                              type="number"
                              step="any"
                              disabled={locked}
                              value={valStr}
                              onChange={(e) => setCellDraft(row.pieceOperationId, p.parameterId, e.target.value)}
                              className="w-full border rounded px-2 py-1 text-sm"
                            />
                            {outOfTol && (
                              <div className="text-xs text-amber-600 font-medium">Warning: outside tolerance</div>
                            )}
                          </div>
                        );
                      })}
                    </div>
                  </div>
                )}

                {otherParams.length > 0 && (
                  <div>
                    <h3 className="text-xs font-semibold uppercase text-slate-500 mb-2">Parameter Values</h3>
                    <div className="grid grid-cols-1 md:grid-cols-3 gap-3">
                      {otherParams.map((p) => (
                        <div key={p.parameterId} className="border rounded p-2 space-y-1">
                          <div className="text-xs font-medium text-slate-600">{p.parameterName}</div>
                          <input
                            type={p.dataType === 'NUMBER' ? 'number' : 'text'}
                            disabled={locked}
                            value={String(getCellValue(row, p))}
                            onChange={(e) => setCellDraft(row.pieceOperationId, p.parameterId, e.target.value)}
                            className="w-full border rounded px-2 py-1 text-sm"
                          />
                        </div>
                      ))}
                    </div>
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}

      {confirmOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4">
          <div className="bg-white rounded-lg shadow-xl max-w-md w-full p-6 space-y-4">
            <h2 className="text-lg font-semibold text-slate-900">Confirm Submit</h2>
            <p className="text-sm text-slate-600">
              <strong>{completedRows.length}</strong> piece(s) marked <strong>Completed</strong> will be sent to QC (no edits after submit).{' '}
              <strong>{notCompletedCount}</strong> piece(s) marked <strong>Not completed</strong> will stay pending.
            </p>
            <div className="flex justify-end gap-2">
              <button onClick={() => setConfirmOpen(false)} className="px-4 py-2 rounded border text-sm">
                Cancel
              </button>
              <button onClick={() => void handleConfirmSubmit()} className="px-4 py-2 rounded bg-emerald-600 text-white text-sm">
                Confirm Submit
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
