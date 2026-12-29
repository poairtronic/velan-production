import { useEffect, useState } from 'react';
import { qualityApi } from '@/lib/api/types/quality';

interface PendingReplacementItem {
  exceptionId: string;
  scId: string;
  scNumber: string;
  poNumber?: string;
  scProductId: string;
  productName: string;
  rejectedPieceId: string;
  rejectedSerialNumber: string;
  replacementPieceId: string;
  replacementSerialNumber: string;
  lineageDepth: number;
  executedAt?: string;
}

interface PreviewRow {
  rowNumber: number;
  productCode: string;
  operationCode: string;
  parameterName: string;
  minValue: number | null;
  maxValue: number | null;
  targetValue: number | null;
  matched: boolean;
  errors: string[];
}

export function RmForRejectionPage() {
  const [items, setItems] = useState<PendingReplacementItem[]>([]);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [mode, setMode] = useState<'SAME' | 'UPLOAD_NEW'>('SAME');
  const [note, setNote] = useState('');
  const [file, setFile] = useState<File | null>(null);
  const [preview, setPreview] = useState<{
    valid: boolean;
    rowCount: number;
    errorCount: number;
    rows: PreviewRow[];
    operationsWithoutTolerance?: Array<{ stepOrder: number; operationCode: string; operationName: string }>;
  } | null>(null);
  const [previewing, setPreviewing] = useState(false);
  const [releasing, setReleasing] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await qualityApi.listAwaitingReplacementRelease();
      const list = Array.isArray(res)
        ? []
        : (res.items || res.content || []);
      setItems(list as PendingReplacementItem[]);
      setSelectedIds([]);
      setPreview(null);
      setFile(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load pending RM replacements');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const toggle = (pieceId: string) => {
    setSelectedIds((prev) =>
      prev.includes(pieceId) ? prev.filter((id) => id !== pieceId) : [...prev, pieceId],
    );
    setPreview(null);
  };

  const toggleAll = () => {
    if (selectedIds.length === items.length) {
      setSelectedIds([]);
    } else {
      setSelectedIds(items.map((i) => i.replacementPieceId));
    }
    setPreview(null);
  };

  const handlePreview = async () => {
    if (selectedIds.length === 0) {
      setError('Select at least one replacement piece first.');
      return;
    }
    if (!file) {
      setError('Choose an .xlsx tolerance sheet file first.');
      return;
    }
    setPreviewing(true);
    setError(null);
    try {
      const res = await qualityApi.previewReplacementTolerance(selectedIds, file);
      setPreview(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Preview failed');
    } finally {
      setPreviewing(false);
    }
  };

  const handleRelease = async () => {
    if (selectedIds.length === 0) {
      setError('Select at least one replacement piece.');
      return;
    }
    if (mode === 'UPLOAD_NEW') {
      if (!file) {
        setError('Please upload a new .xlsx tolerance sheet.');
        return;
      }
      if (!preview || !preview.valid) {
        setError('Please preview and fix any errors in the tolerance sheet before releasing.');
        return;
      }
    }
    setReleasing(true);
    setError(null);
    setMessage(null);
    try {
      const res = await qualityApi.releaseReplacementsWithTolerance(
        selectedIds,
        mode,
        note,
        file,
        crypto.randomUUID(),
      );
      setMessage(
        `Marked RM received and released ${res.releasedCount} remade piece(s) (${res.mode === 'UPLOAD_NEW' ? 'new tolerance sheet applied to remade pieces only' : 'same tolerance sheet'}). They are now in Waiting Hall at operation 1.`,
      );
      setNote('');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Release failed');
    } finally {
      setReleasing(false);
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">RM for Rejection</h1>
          <p className="text-sm text-slate-500">
            Remade pieces pending raw material. Mark RM received, choose same or new tolerance sheet, and send them to Waiting Hall at operation 1.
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
          <div className="p-6 text-sm text-slate-500">Loading pending remakes...</div>
        ) : items.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No rejected pieces awaiting RM.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50 text-xs">
              <tr>
                <th className="px-4 py-3 text-left">
                  <input
                    type="checkbox"
                    checked={items.length > 0 && selectedIds.length === items.length}
                    onChange={toggleAll}
                  />
                </th>
                <th className="px-4 py-3 text-left">PO</th>
                <th className="px-4 py-3 text-left">SC</th>
                <th className="px-4 py-3 text-left">Product</th>
                <th className="px-4 py-3 text-left">Remake Piece</th>
                <th className="px-4 py-3 text-left">Replaces</th>
                <th className="px-4 py-3 text-left">Status</th>
                <th className="px-4 py-3 text-left">Created</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {items.map((item) => (
                <tr
                  key={item.replacementPieceId}
                  className={selectedIds.includes(item.replacementPieceId) ? 'bg-indigo-50/50' : 'hover:bg-slate-50'}
                >
                  <td className="px-4 py-2">
                    <input
                      type="checkbox"
                      checked={selectedIds.includes(item.replacementPieceId)}
                      onChange={() => toggle(item.replacementPieceId)}
                    />
                  </td>
                  <td className="px-4 py-2 font-mono">{item.poNumber || '-'}</td>
                  <td className="px-4 py-2 font-mono font-semibold">{item.scNumber}</td>
                  <td className="px-4 py-2">{item.productName}</td>
                  <td className="px-4 py-2 font-mono font-semibold text-indigo-700">
                    {item.replacementSerialNumber}
                  </td>
                  <td className="px-4 py-2 font-mono text-slate-600">{item.rejectedSerialNumber}</td>
                  <td className="px-4 py-2 text-xs">
                    <div className="flex flex-wrap gap-1">
                      <span className="px-2 py-0.5 rounded bg-rose-100 text-rose-800 font-semibold">Rejected</span>
                      <span className="px-2 py-0.5 rounded bg-amber-100 text-amber-900 font-semibold">RM yet to be received</span>
                    </div>
                  </td>
                  <td className="px-4 py-2 text-xs text-slate-500">
                    {item.executedAt ? new Date(item.executedAt).toLocaleString() : '-'}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {selectedIds.length > 0 && (
        <div className="bg-white rounded-lg border border-indigo-200 p-5 space-y-4">
          <h2 className="text-base font-semibold text-slate-900">
            Mark RM Received ({selectedIds.length} piece{selectedIds.length > 1 ? 's' : ''})
          </h2>

          <div className="space-y-2 text-sm">
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="radio"
                name="tolMode"
                checked={mode === 'SAME'}
                onChange={() => {
                  setMode('SAME');
                  setPreview(null);
                }}
              />
              <span>Use <strong>same tolerance sheet</strong> as the product</span>
            </label>
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="radio"
                name="tolMode"
                checked={mode === 'UPLOAD_NEW'}
                onChange={() => setMode('UPLOAD_NEW')}
              />
              <span><strong>Upload new tolerance sheet (.xlsx)</strong> — applies to selected remade pieces only</span>
            </label>
          </div>

          {mode === 'UPLOAD_NEW' && (
            <div className="space-y-3 bg-slate-50 border rounded p-4">
              <div className="flex flex-wrap items-center gap-3">
                <input
                  type="file"
                  accept=".xlsx"
                  onChange={(e) => {
                    setFile(e.target.files?.[0] || null);
                    setPreview(null);
                  }}
                  className="text-sm"
                />
                <button
                  type="button"
                  disabled={!file || previewing}
                  onClick={() => void handlePreview()}
                  className="px-3 py-1.5 rounded bg-slate-800 text-white text-xs font-semibold hover:bg-slate-700 disabled:opacity-50"
                >
                  {previewing ? 'Checking...' : 'Preview Sheet'}
                </button>
              </div>
              {preview && (
                <div className="space-y-2">
                  <div
                    className={`text-xs font-semibold ${
                      preview.valid ? 'text-emerald-700' : 'text-rose-700'
                    }`}
                  >
                    Rows: {preview.rowCount} | Errors: {preview.errorCount} —{' '}
                    {preview.valid ? 'Ready to apply to selected remade pieces' : 'Fix errors before releasing'}
                  </div>
                  {preview.operationsWithoutTolerance && preview.operationsWithoutTolerance.length > 0 && (
                    <div className="p-2.5 rounded bg-amber-50 border border-amber-300 text-amber-800 text-xs">
                      <strong>Warning — operations with no tolerance fields:</strong>{' '}
                      {preview.operationsWithoutTolerance
                        .map((op) => `#${op.stepOrder} ${op.operationName} (${op.operationCode})`)
                        .join(', ')}
                    </div>
                  )}
                  <div className="overflow-x-auto bg-white border rounded">
                    <table className="min-w-full divide-y divide-slate-200 text-xs">
                      <thead className="bg-slate-50">
                        <tr>
                          <th className="px-2 py-1.5 text-left">Row</th>
                          <th className="px-2 py-1.5 text-left">Operation</th>
                          <th className="px-2 py-1.5 text-left">Parameter</th>
                          <th className="px-2 py-1.5 text-left">Min / Target / Max</th>
                          <th className="px-2 py-1.5 text-left">Status</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-200">
                        {preview.rows.map((r) => (
                          <tr key={r.rowNumber} className={r.errors.length > 0 ? 'bg-rose-50' : ''}>
                            <td className="px-2 py-1">{r.rowNumber}</td>
                            <td className="px-2 py-1 font-mono">{r.operationCode}</td>
                            <td className="px-2 py-1">{r.parameterName}</td>
                            <td className="px-2 py-1 font-mono">
                              {r.minValue ?? '-'} / {r.targetValue ?? '-'} / {r.maxValue ?? '-'}
                            </td>
                            <td className="px-2 py-1">
                              {r.errors.length === 0 ? (
                                <span className="text-emerald-700 font-semibold">OK</span>
                              ) : (
                                <span className="text-rose-700">{r.errors.join('; ')}</span>
                              )}
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </div>
              )}
            </div>
          )}

          <div>
            <label className="block text-xs font-semibold text-slate-700 mb-1">Note (optional)</label>
            <input
              type="text"
              value={note}
              onChange={(e) => setNote(e.target.value)}
              placeholder="e.g. RM batch received"
              className="w-full md:w-96 border rounded px-3 py-2 text-sm"
            />
          </div>

          <div className="flex justify-end">
            <button
              type="button"
              disabled={releasing || (mode === 'UPLOAD_NEW' && (!preview || !preview.valid))}
              onClick={() => void handleRelease()}
              className="px-5 py-2 rounded bg-emerald-600 text-white text-sm font-semibold hover:bg-emerald-500 disabled:opacity-50"
            >
              {releasing ? 'Releasing...' : `Mark RM Received & Send to Waiting Hall (${selectedIds.length})`}
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
