import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { executionApi } from '@/lib/api/types/execution';

export function MyWorkOperationPage() {
  const [searchParams] = useSearchParams();
  const entryId = searchParams.get('entryId') || '';
  const [parameters, setParameters] = useState<Array<{ parameterId: string; parameterName: string; kind: string; dataType: string; minValue?: number; maxValue?: number }>>([]);
  const [rows, setRows] = useState<Array<{ pieceOperationId: string; serialNumber: string; status: string; version: number; cells: Array<{ stepParameterId: string; valNumeric?: number; valBool?: boolean; valText?: string; toleranceFlag?: string }> }>>([]);
  const [drafts, setDrafts] = useState<Record<string, Record<string, unknown>>>({});
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const loadGrid = async () => {
    if (!entryId) return;
    setLoading(true);
    setError(null);
    try {
      const res = await executionApi.getOperatorGrid(entryId);
      setParameters(res.parameters || []);
      setRows(res.rows || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load operator grid');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadGrid();
  }, [entryId]);

  const setCellDraft = (pieceOperationId: string, paramId: string, value: unknown) => {
    setDrafts((prev) => ({
      ...prev,
      [pieceOperationId]: { ...(prev[pieceOperationId] || {}), [paramId]: value },
    }));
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
      const res = await executionApi.saveOperatorGrid(entryId, payloadRows);
      setMessage(`Saved ${res.savedRowCount} row(s), ${res.savedCellCount} cell(s).`);
      await loadGrid();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Save draft failed');
    }
  };

  const handleSubmit = async () => {
    if (!entryId || rows.length === 0) return;
    setError(null);
    setMessage(null);
    try {
      const res = await executionApi.submitOperatorOperations(
        entryId,
        rows.map((r) => ({ pieceOperationId: r.pieceOperationId, version: r.version })),
        crypto.randomUUID(),
      );
      setMessage(`Submitted ${res.submittedCount} piece(s) to QC.`);
      await loadGrid();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Submit failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Operator Operation Grid</h1>
          <p className="text-sm text-slate-500">Enter static & dynamic measurements. Static mismatches warn only and never block submit.</p>
        </div>
        <div className="flex gap-2">
          <button onClick={() => void handleSaveDraft()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
            Save Draft
          </button>
          <button onClick={() => void handleSubmit()} className="px-4 py-2 rounded bg-emerald-600 text-white text-sm">
            Submit to QC
          </button>
        </div>
      </div>

      {!entryId && <div className="p-3 rounded bg-amber-50 border border-amber-200 text-amber-800 text-sm">Open a job from My Work to load its grid.</div>}
      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading grid...</div>
        ) : rows.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No opened piece operations in this job.</div>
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
                    const existing = row.cells.find((c) => c.stepParameterId === p.parameterId);
                    const defaultVal = existing?.valNumeric ?? existing?.valText ?? (existing?.valBool !== undefined ? String(existing.valBool) : '');
                    return (
                      <td key={p.parameterId} className="px-4 py-2">
                        <input
                          defaultValue={String(defaultVal)}
                          disabled={row.status !== 'OPENED'}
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
