import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { QcGridRow, QcParameterSpec, qualityApi } from '@/lib/api/types/quality';

export function QcOperationPage() {
  const [searchParams] = useSearchParams();
  const scProductId = searchParams.get('scProductId') || '';
  const snapshotStepId = searchParams.get('snapshotStepId') || '';
  const [parameters, setParameters] = useState<QcParameterSpec[]>([]);
  const [rows, setRows] = useState<QcGridRow[]>([]);
  const [drafts, setDrafts] = useState<Record<string, Record<string, unknown>>>({});
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const loadGrid = async () => {
    if (!scProductId || !snapshotStepId) return;
    setLoading(true);
    setError(null);
    try {
      const res = await qualityApi.getQcGrid(scProductId, snapshotStepId);
      setParameters(res.parameters || []);
      setRows(res.rows || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load blind QC grid');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadGrid();
  }, [scProductId, snapshotStepId]);

  const setCellDraft = (pieceOperationId: string, paramId: string, value: unknown) => {
    setDrafts((prev) => ({
      ...prev,
      [pieceOperationId]: { ...(prev[pieceOperationId] || {}), [paramId]: value },
    }));
  };

  const handleSave = async () => {
    if (!scProductId || !snapshotStepId) return;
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
      const res = await qualityApi.saveQcGrid(scProductId, snapshotStepId, payloadRows);
      setMessage(`Saved ${res.savedRowCount} row(s), ${res.savedCellCount} cell(s).`);
      await loadGrid();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Save failed');
    }
  };

  const handleSubmit = async () => {
    if (!scProductId || !snapshotStepId || rows.length === 0) return;
    setError(null);
    setMessage(null);
    try {
      const res = await qualityApi.submitQcOperations(
        scProductId,
        snapshotStepId,
        rows.map((r) => ({ pieceOperationId: r.pieceOperationId, version: r.version })),
        crypto.randomUUID(),
      );
      setMessage(`QC submitted for ${res.submittedCount} piece(s).`);
      await loadGrid();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'QC submit failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Blind QC Inspection Grid</h1>
          <p className="text-sm text-slate-500">Operator numbers are hidden. Dynamic out-of-range values quarantine the piece.</p>
        </div>
        <div className="flex gap-2">
          <button onClick={() => void handleSave()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
            Save Draft
          </button>
          <button onClick={() => void handleSubmit()} className="px-4 py-2 rounded bg-emerald-600 text-white text-sm">
            Submit QC
          </button>
        </div>
      </div>

      {(!scProductId || !snapshotStepId) && (
        <div className="p-3 rounded bg-amber-50 border border-amber-200 text-amber-800 text-sm">
          Select an operation from QC Queue to inspect.
        </div>
      )}
      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading blind QC grid...</div>
        ) : rows.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No claimed QC pieces in this step.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">Serial</th>
                <th className="px-4 py-3 text-left">Status</th>
                {parameters.map((p) => (
                  <th key={p.parameterId} className="px-4 py-3 text-left">
                    {p.parameterName} ({p.kind})
                  </th>
                ))}
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {rows.map((row) => (
                <tr key={row.pieceOperationId}>
                  <td className="px-4 py-2 font-mono">{row.serialNumber}</td>
                  <td className="px-4 py-2">{row.status}</td>
                  {parameters.map((p) => {
                    const existing = row.cells.find((c) => c.stepParameterId === p.parameterId)?.qcValue;
                    const defaultVal = existing?.valNumeric ?? existing?.valText ?? (existing?.valBool !== undefined ? String(existing.valBool) : '');
                    return (
                      <td key={p.parameterId} className="px-4 py-2">
                        <input
                          defaultValue={String(defaultVal)}
                          disabled={row.status !== 'QC_IN_PROGRESS'}
                          onChange={(e) => setCellDraft(row.pieceOperationId, p.parameterId, p.dataType === 'NUMERIC' ? Number(e.target.value) : e.target.value)}
                          className="border rounded px-2 py-1 text-sm w-28"
                        />
                      </td>
                    );
                  })}
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
