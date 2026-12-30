import { useEffect, useState } from 'react';
import { apiRequest } from '@/lib/api/client';

export function IntegrationsAdminPage() {
  const [rmStatus, setRmStatus] = useState<Record<string, unknown> | null>(null);
  const [ecrOutbox, setEcrOutbox] = useState<Array<{ id: string; status: string; attempts: number }>>([]);
  const [deadLetters, setDeadLetters] = useState<Array<{ id: string; storageKey?: string; status: string }>>([]);
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = async () => {
    setError(null);
    try {
      const [rm, ecr, dl] = await Promise.all([
        apiRequest<Record<string, unknown>>('/api/v1/admin/integrations/rm/status'),
        apiRequest<{ content: Array<{ id: string; status: string; attempts: number }> }>('/api/v1/admin/integrations/ecr/outbox?page=0&size=20'),
        apiRequest<Array<{ id: string; storageKey?: string; status: string }>>('/api/v1/admin/storage/cleanup/dead-letters'),
      ]);
      setRmStatus(rm);
      setEcrOutbox(ecr.content || []);
      setDeadLetters(dl || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load integrations');
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const handleRmRefresh = async () => {
    setError(null);
    setMessage(null);
    try {
      await apiRequest<void>('/api/v1/admin/integrations/rm/refresh', { method: 'POST' });
      setMessage('RM sync triggered.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'RM refresh failed');
    }
  };

  const handleEcrRetry = async (id: string) => {
    if (reason.trim().length < 10) {
      setError('Reason (>= 10 chars) is required.');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      await apiRequest<void>(`/api/v1/admin/integrations/ecr/outbox/${id}/retry`, {
        method: 'POST',
        body: { reason: reason.trim(), ambiguousConfirmed: true },
      });
      setMessage('ECR retry scheduled.');
      setReason('');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'ECR retry failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Integrations &amp; Cleanup</h1>
          <p className="text-sm text-slate-500">RM sync, ECR outbox, and storage cleanup dead letters.</p>
        </div>
        <button onClick={() => void handleRmRefresh()} className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
          Refresh RM Sync
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="bg-white p-4 rounded border border-slate-200">
        <input value={reason} onChange={(e) => setReason(e.target.value)} placeholder="Mandatory reason (>= 10 chars) for retry" className="w-full border rounded px-3 py-2 text-sm" />
      </div>

      <div className="bg-white p-4 rounded border border-slate-200">
        <h2 className="font-semibold text-sm mb-2">RM Sync Status</h2>
        <pre className="text-xs text-slate-700 overflow-x-auto">{JSON.stringify(rmStatus, null, 2)}</pre>
      </div>

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        <div className="px-4 py-3 font-semibold text-sm border-b bg-slate-50">ECR Outbox ({ecrOutbox.length})</div>
        <table className="min-w-full divide-y divide-slate-200 text-sm">
          <thead className="bg-slate-50">
            <tr>
              <th className="px-4 py-2 text-left">ID</th>
              <th className="px-4 py-2 text-left">Status</th>
              <th className="px-4 py-2 text-left">Attempts</th>
              <th className="px-4 py-2 text-left">Action</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-200">
            {ecrOutbox.map((e) => (
              <tr key={e.id}>
                <td className="px-4 py-2 font-mono">{e.id}</td>
                <td className="px-4 py-2">{e.status}</td>
                <td className="px-4 py-2">{e.attempts}</td>
                <td className="px-4 py-2">
                  <button onClick={() => void handleEcrRetry(e.id)} className="px-2 py-1 rounded bg-amber-600 text-white text-xs">
                    Retry
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <div className="bg-white p-4 rounded border border-slate-200">
        <h2 className="font-semibold text-sm mb-2">
          Storage Cleanup Dead Letters ({Array.isArray(deadLetters) ? deadLetters.length : 0})
        </h2>
        <div className="text-xs text-slate-500">
          {!Array.isArray(deadLetters) || deadLetters.length === 0 ? 'No dead letters.' : JSON.stringify(deadLetters)}
        </div>
      </div>
    </div>
  );
}
