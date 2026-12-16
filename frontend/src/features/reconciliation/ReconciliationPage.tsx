import { useEffect, useState } from 'react';
import { apiRequest } from '@/lib/api/client';

interface ReconciliationRun {
  runId: string;
  triggerType: string;
  status: string;
  startedAt?: string;
  completedAt?: string;
}

export function ReconciliationPage() {
  const [runs, setRuns] = useState<ReconciliationRun[]>([]);
  const [fingerprint, setFingerprint] = useState('');
  const [note, setNote] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await apiRequest<{ content: ReconciliationRun[] }>('/api/v1/reconciliation/runs?page=0&size=20');
      setRuns(res.content || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load reconciliation runs');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const handleRun = async () => {
    setError(null);
    setMessage(null);
    try {
      const res = await apiRequest<{ runId: string }>('/api/v1/reconciliation/runs', { method: 'POST' });
      setMessage(`Started reconciliation run ${res.runId}.`);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to start reconciliation run');
    }
  };

  const handleAcknowledge = async () => {
    if (!fingerprint.trim() || note.trim().length < 10) {
      setError('Fingerprint and note (>= 10 characters) are required.');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      await apiRequest<void>(`/api/v1/reconciliation/items/${fingerprint.trim()}/acknowledge`, {
        method: 'POST',
        body: { note: note.trim() },
      });
      setMessage('Mismatch item acknowledged.');
      setFingerprint('');
      setNote('');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Acknowledge failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Reconciliation</h1>
          <p className="text-sm text-slate-500">Run reconciliation checks and acknowledge mismatch items (Admin/PM only).</p>
        </div>
        <button onClick={() => void handleRun()} className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
          Run On Demand
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="grid grid-cols-1 md:grid-cols-3 gap-3 bg-white p-4 rounded border border-slate-200">
        <input value={fingerprint} onChange={(e) => setFingerprint(e.target.value)} placeholder="Item Fingerprint" className="border rounded px-3 py-2 text-sm" />
        <input value={note} onChange={(e) => setNote(e.target.value)} placeholder="Acknowledge note (>= 10 chars)" className="border rounded px-3 py-2 text-sm" />
        <button onClick={() => void handleAcknowledge()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
          Acknowledge Item
        </button>
      </div>

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading runs...</div>
        ) : runs.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No reconciliation runs found.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">Run ID</th>
                <th className="px-4 py-3 text-left">Trigger</th>
                <th className="px-4 py-3 text-left">Status</th>
                <th className="px-4 py-3 text-left">Started</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {runs.map((r) => (
                <tr key={r.runId}>
                  <td className="px-4 py-2 font-mono">{r.runId}</td>
                  <td className="px-4 py-2">{r.triggerType}</td>
                  <td className="px-4 py-2">{r.status}</td>
                  <td className="px-4 py-2">{r.startedAt || '-'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
