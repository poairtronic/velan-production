import { useEffect, useState } from 'react';
import { qualityApi } from '@/lib/api/types/quality';

interface ExceptionRow {
  exceptionId: string;
  pieceId: string;
  serialNumber: string;
  scNumber: string;
  productName: string;
  operationName: string;
  status: string;
  disposition?: string;
  ecrStatus?: string;
  version: number;
}

interface ReplacementRow {
  pieceId: string;
  serialNumber: string;
  scNumber: string;
  productName: string;
  status: string;
}

export function ExceptionsNcrPage() {
  const [exceptions, setExceptions] = useState<ExceptionRow[]>([]);
  const [replacements, setReplacements] = useState<ReplacementRow[]>([]);
  const [statusFilter, setStatusFilter] = useState('');
  const [reason, setReason] = useState('');
  const [extraOperationId, setExtraOperationId] = useState('');
  const [targetSnapshotStepId, setTargetSnapshotStepId] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const [excRes, repRes] = await Promise.all([
        qualityApi.listExceptions({ status: statusFilter || undefined, page: 0, size: 50 }),
        qualityApi.listAwaitingReplacementRelease(),
      ]);
      setExceptions(excRes.items || []);
      const repItems = Array.isArray(repRes)
        ? repRes
        : ((repRes.items || repRes.content || []).map((r) => ({
            pieceId: r.replacementPieceId,
            serialNumber: r.replacementSerialNumber,
            scNumber: r.scNumber,
            productName: r.productName,
            status: 'AWAITING_REPLACEMENT_RELEASE',
          })));
      setReplacements(repItems);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load exceptions');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, [statusFilter]);

  const handleDecideAndExecute = async (
    row: ExceptionRow,
    disposition: 'CONTINUE' | 'EXTRA_PROCESS' | 'RETURN' | 'REJECT_AND_RESTART',
  ) => {
    if (reason.trim().length < 10) {
      setError('Reason must be at least 10 characters.');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      await qualityApi.decideDisposition(
        row.exceptionId,
        { disposition, reason: reason.trim(), expectedVersion: row.version },
        crypto.randomUUID(),
      );
      await qualityApi.executeDisposition(
        row.exceptionId,
        {
          executionType: disposition,
          reason: reason.trim(),
          extraOperationId: disposition === 'EXTRA_PROCESS' ? extraOperationId.trim() || undefined : undefined,
          targetSnapshotStepId: disposition === 'RETURN' ? targetSnapshotStepId.trim() || undefined : undefined,
          expectedVersion: row.version + 1,
        },
        crypto.randomUUID(),
      );
      setMessage(`Executed ${disposition} for ${row.serialNumber}.`);
      setReason('');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : `Failed to execute ${disposition}`);
    }
  };

  const handleReleaseReplacement = async (pieceId: string) => {
    setError(null);
    setMessage(null);
    try {
      await qualityApi.releaseReplacement(pieceId, crypto.randomUUID());
      setMessage('Replacement piece released to IN_PRODUCTION.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Replacement release failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Exceptions &amp; NCR</h1>
          <p className="text-sm text-slate-500">Quarantined pieces, ECR outbox status, PM dispositions, and replacement release.</p>
        </div>
        <button onClick={() => void load()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
          Refresh
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="grid grid-cols-1 md:grid-cols-4 gap-3 bg-white p-4 rounded border border-slate-200">
        <select value={statusFilter} onChange={(e) => setStatusFilter(e.target.value)} className="border rounded px-3 py-2 text-sm">
          <option value="">All Statuses</option>
          <option value="OPEN">OPEN</option>
          <option value="DECIDED">DECIDED</option>
          <option value="EXECUTED">EXECUTED</option>
          <option value="RESOLVED">RESOLVED</option>
        </select>
        <input
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          placeholder="Mandatory reason (>= 10 chars)"
          className="border rounded px-3 py-2 text-sm"
        />
        <input
          value={extraOperationId}
          onChange={(e) => setExtraOperationId(e.target.value)}
          placeholder="Extra Operation UUID (for Rework)"
          className="border rounded px-3 py-2 text-sm"
        />
        <input
          value={targetSnapshotStepId}
          onChange={(e) => setTargetSnapshotStepId(e.target.value)}
          placeholder="Target Step UUID (for Send Back)"
          className="border rounded px-3 py-2 text-sm"
        />
      </div>

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading exceptions...</div>
        ) : exceptions.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No quarantined exceptions found.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">Serial</th>
                <th className="px-4 py-3 text-left">SC / Product</th>
                <th className="px-4 py-3 text-left">Operation</th>
                <th className="px-4 py-3 text-left">Status</th>
                <th className="px-4 py-3 text-left">ECR Status</th>
                <th className="px-4 py-3 text-left">PM Dispositions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {exceptions.map((row) => (
                <tr key={row.exceptionId} className="hover:bg-slate-50">
                  <td className="px-4 py-2 font-mono">{row.serialNumber}</td>
                  <td className="px-4 py-2">{row.scNumber} / {row.productName}</td>
                  <td className="px-4 py-2">{row.operationName}</td>
                  <td className="px-4 py-2">{row.status}</td>
                  <td className="px-4 py-2">{row.ecrStatus || 'NOT_SENT'}</td>
                  <td className="px-4 py-2 flex flex-wrap gap-1.5">
                    <button onClick={() => void handleDecideAndExecute(row, 'CONTINUE')} className="px-2 py-1 rounded bg-emerald-600 text-white text-xs">
                      Accept As-Is
                    </button>
                    <button onClick={() => void handleDecideAndExecute(row, 'EXTRA_PROCESS')} className="px-2 py-1 rounded bg-indigo-600 text-white text-xs">
                      Extra Rework
                    </button>
                    <button onClick={() => void handleDecideAndExecute(row, 'RETURN')} className="px-2 py-1 rounded bg-amber-600 text-white text-xs">
                      Send Back
                    </button>
                    <button onClick={() => void handleDecideAndExecute(row, 'REJECT_AND_RESTART')} className="px-2 py-1 rounded bg-rose-600 text-white text-xs">
                      Scrap &amp; Replace
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {replacements.length > 0 && (
        <div className="bg-white rounded border border-slate-200 p-4 space-y-3">
          <h2 className="font-semibold text-slate-900">Awaiting Replacement Release (PM Only)</h2>
          <div className="space-y-2">
            {replacements.map((rep) => (
              <div key={rep.pieceId} className="flex items-center justify-between p-2 border rounded text-sm">
                <span>
                  <span className="font-mono font-semibold">{rep.serialNumber}</span> — {rep.scNumber} / {rep.productName} ({rep.status})
                </span>
                <button
                  onClick={() => void handleReleaseReplacement(rep.pieceId)}
                  className="px-3 py-1 rounded bg-indigo-600 text-white text-xs"
                >
                  Release Replacement
                </button>
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}
