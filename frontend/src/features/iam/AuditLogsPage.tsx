import { useEffect, useState } from 'react';
import { apiRequest } from '@/lib/api/client';

interface AuditRecord {
  id: string;
  actorId?: string;
  action: string;
  entityType: string;
  entityId?: string;
  createdAt: string;
  detailsJson?: string;
}

export function AuditLogsPage() {
  const [logs, setLogs] = useState<AuditRecord[]>([]);
  const [entityType, setEntityType] = useState('');
  const [action, setAction] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const qs = new URLSearchParams({ page: '0', size: '50' });
      if (entityType.trim()) qs.set('entityType', entityType.trim());
      if (action.trim()) qs.set('action', action.trim());
      const res = await apiRequest<{ content: AuditRecord[] }>(`/api/v1/admin/audit-logs?${qs.toString()}`);
      setLogs(res.content || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load audit logs');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, []);

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Audit Logs</h1>
          <p className="text-sm text-slate-500">Read-only system audit trail.</p>
        </div>
        <button onClick={() => void load()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
          Refresh
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}

      <div className="grid grid-cols-1 md:grid-cols-3 gap-3 bg-white p-4 rounded border border-slate-200">
        <input value={entityType} onChange={(e) => setEntityType(e.target.value)} placeholder="Entity Type" className="border rounded px-3 py-2 text-sm" />
        <input value={action} onChange={(e) => setAction(e.target.value)} placeholder="Action (CREATE, UPDATE, ...)" className="border rounded px-3 py-2 text-sm" />
        <button onClick={() => void load()} className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
          Apply Filters
        </button>
      </div>

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading audit logs...</div>
        ) : logs.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No audit records found.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">Timestamp</th>
                <th className="px-4 py-3 text-left">Action</th>
                <th className="px-4 py-3 text-left">Entity</th>
                <th className="px-4 py-3 text-left">Details</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {logs.map((l) => (
                <tr key={l.id}>
                  <td className="px-4 py-2 font-mono text-xs">{l.createdAt}</td>
                  <td className="px-4 py-2">{l.action}</td>
                  <td className="px-4 py-2">{l.entityType}</td>
                  <td className="px-4 py-2 font-mono text-xs max-w-md truncate">{l.detailsJson || '-'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
