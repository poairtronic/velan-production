import { useState } from 'react';
import { executionApi } from '@/lib/api/types/execution';

export function PmOpControlsPage() {
  const [pieceIdsText, setPieceIdsText] = useState('');
  const [snapshotStepId, setSnapshotStepId] = useState('');
  const [scProductId, setScProductId] = useState('');
  const [operationId, setOperationId] = useState('');
  const [stepIdsText, setStepIdsText] = useState('');
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const parseIds = (raw: string) =>
    raw
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean);

  const ensureReason = () => {
    if (reason.trim().length < 10) {
      setError('Reason must be at least 10 characters.');
      return false;
    }
    return true;
  };

  const handleBypass = async () => {
    if (!ensureReason()) return;
    setError(null);
    setMessage(null);
    try {
      await executionApi.bypassOperations(parseIds(pieceIdsText), snapshotStepId.trim(), reason.trim(), crypto.randomUUID());
      setMessage('Bypassed selected operations.');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Bypass failed');
    }
  };

  const handleReopen = async () => {
    if (!ensureReason()) return;
    setError(null);
    setMessage(null);
    try {
      await executionApi.reopenOperations(parseIds(pieceIdsText), snapshotStepId.trim(), reason.trim(), crypto.randomUUID());
      setMessage('Reopened selected operations.');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Reopen failed');
    }
  };

  const handleAddAdhoc = async () => {
    if (!ensureReason()) return;
    setError(null);
    setMessage(null);
    try {
      await executionApi.addAdhocOperation(
        { scProductId: scProductId.trim(), operationId: operationId.trim(), reason: reason.trim() },
        crypto.randomUUID(),
      );
      setMessage('Added ad-hoc operation.');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Add ad-hoc operation failed');
    }
  };

  const handleResequence = async () => {
    if (!ensureReason()) return;
    setError(null);
    setMessage(null);
    try {
      await executionApi.resequenceOperations(scProductId.trim(), parseIds(stepIdsText), reason.trim(), crypto.randomUUID());
      setMessage('Resequenced operations.');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Resequence failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div>
        <h1 className="text-2xl font-semibold text-slate-900">PM Operation Controls</h1>
        <p className="text-sm text-slate-500">Bypass, reopen, add ad-hoc operation, or resequence with mandatory reason.</p>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="bg-white p-4 rounded border border-slate-200 space-y-3">
        <label className="block text-sm font-medium text-slate-700">Mandatory Reason (&gt;= 10 chars)</label>
        <input
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          placeholder="Enter reason for operation control action"
          className="w-full border rounded px-3 py-2 text-sm"
        />
      </div>

      <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
        <div className="bg-white p-4 rounded border border-slate-200 space-y-3">
          <h2 className="font-semibold text-slate-900">Bypass / Reopen Operations</h2>
          <input
            value={pieceIdsText}
            onChange={(e) => setPieceIdsText(e.target.value)}
            placeholder="Piece UUIDs (comma-separated)"
            className="w-full border rounded px-3 py-2 text-sm"
          />
          <input
            value={snapshotStepId}
            onChange={(e) => setSnapshotStepId(e.target.value)}
            placeholder="Snapshot Step UUID"
            className="w-full border rounded px-3 py-2 text-sm"
          />
          <div className="flex gap-2">
            <button onClick={() => void handleBypass()} className="px-4 py-2 rounded bg-amber-600 text-white text-sm">
              Bypass
            </button>
            <button onClick={() => void handleReopen()} className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
              Reopen
            </button>
          </div>
        </div>

        <div className="bg-white p-4 rounded border border-slate-200 space-y-3">
          <h2 className="font-semibold text-slate-900">Add Ad-Hoc / Resequence</h2>
          <input
            value={scProductId}
            onChange={(e) => setScProductId(e.target.value)}
            placeholder="SC Product UUID"
            className="w-full border rounded px-3 py-2 text-sm"
          />
          <input
            value={operationId}
            onChange={(e) => setOperationId(e.target.value)}
            placeholder="Operation UUID (for Add Ad-Hoc)"
            className="w-full border rounded px-3 py-2 text-sm"
          />
          <input
            value={stepIdsText}
            onChange={(e) => setStepIdsText(e.target.value)}
            placeholder="Ordered Step UUIDs (comma-separated, for Resequence)"
            className="w-full border rounded px-3 py-2 text-sm"
          />
          <div className="flex gap-2">
            <button onClick={() => void handleAddAdhoc()} className="px-4 py-2 rounded bg-emerald-600 text-white text-sm">
              Add Ad-Hoc
            </button>
            <button onClick={() => void handleResequence()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
              Resequence
            </button>
          </div>
        </div>
      </div>
    </div>
  );
}
