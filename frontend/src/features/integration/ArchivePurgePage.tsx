import { useEffect, useState } from 'react';
import { apiRequest } from '@/lib/api/client';

interface ArchivedScItem {
  scId: string;
  scNumber: string;
  status: string;
  archivedAt: string;
  archiveReason?: string;
}

export function ArchivePurgePage() {
  const [archiveDays, setArchiveDays] = useState(90);
  const [purgeDays, setPurgeDays] = useState(365);
  const [reason, setReason] = useState('');
  const [preview, setPreview] = useState<{ archivableScCount: number; purgeableScCount: number } | null>(null);
  const [archived, setArchived] = useState<ArchivedScItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const [p, a] = await Promise.all([
        apiRequest<{ archivableScCount: number; purgeableScCount: number }>(
          `/api/v1/admin/archive/preview?archiveOlderThanDays=${archiveDays}&purgeOlderThanDays=${purgeDays}`,
        ),
        apiRequest<ArchivedScItem[]>('/api/v1/admin/archive/archived'),
      ]);
      setPreview(p);
      setArchived(a || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'NetworkError: Failed to load archive preview');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, [archiveDays, purgeDays]);

  const handleArchive = async () => {
    if (reason.trim().length < 10) {
      setError('Reason must be at least 10 characters.');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      const res = await apiRequest<{ archivedCount: number }>('/api/v1/admin/archive/run', {
        method: 'POST',
        body: { olderThanDays: archiveDays, reason: reason.trim() },
      });
      setMessage(`Archived ${res.archivedCount} Size Card(s).`);
      setReason('');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Archive failed');
    }
  };

  const handleRestore = async (scId: string) => {
    if (reason.trim().length < 10) {
      setError('Reason (>= 10 chars) is required to restore.');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      await apiRequest<{ restoredCount: number }>(`/api/v1/admin/archive/${scId}/restore`, {
        method: 'POST',
        body: { reason: reason.trim() },
      });
      setMessage('Restored Size Card.');
      setReason('');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Restore failed');
    }
  };

  const handlePurge = async () => {
    if (reason.trim().length < 10) {
      setError('Reason (>= 10 chars) is required to purge.');
      return;
    }
    if (!window.confirm(`Permanently purge ${preview?.purgeableScCount ?? 0} archived Size Card(s)?`)) {
      return;
    }
    setError(null);
    setMessage(null);
    try {
      const res = await apiRequest<{ purgedCount: number }>('/api/v1/admin/archive/purge', {
        method: 'POST',
        body: { olderThanDays: purgeDays, reason: reason.trim() },
      });
      setMessage(`Purged ${res.purgedCount} archived Size Card(s).`);
      setReason('');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Purge failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Archive &amp; Purge</h1>
          <p className="text-sm text-slate-500">Dry-run preview, archive Delivered/Cancelled SCs, restore, or purge old archived SCs (ADMIN only).</p>
        </div>
        <button onClick={() => void load()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
          Refresh Preview
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="grid grid-cols-1 md:grid-cols-3 gap-3 bg-white p-4 rounded border border-slate-200">
        <div>
          <label className="block text-xs text-slate-500 mb-1">Archive older than (days)</label>
          <input type="number" min={1} value={archiveDays} onChange={(e) => setArchiveDays(Math.max(1, Number(e.target.value)))} className="border rounded px-3 py-2 text-sm w-full" />
        </div>
        <div>
          <label className="block text-xs text-slate-500 mb-1">Purge archived older than (days)</label>
          <input type="number" min={1} value={purgeDays} onChange={(e) => setPurgeDays(Math.max(1, Number(e.target.value)))} className="border rounded px-3 py-2 text-sm w-full" />
        </div>
        <div>
          <label className="block text-xs text-slate-500 mb-1">Mandatory Reason (&gt;= 10 chars)</label>
          <input value={reason} onChange={(e) => setReason(e.target.value)} placeholder="Enter reason" className="border rounded px-3 py-2 text-sm w-full" />
        </div>
      </div>

      {preview && (
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          <div className="bg-white p-4 rounded border border-slate-200 flex items-center justify-between">
            <div>
              <div className="text-xs text-slate-500">Dry-Run: Archivable SCs</div>
              <div className="text-2xl font-semibold">{preview.archivableScCount}</div>
            </div>
            <button onClick={() => void handleArchive()} className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
              Archive Now
            </button>
          </div>
          <div className="bg-white p-4 rounded border border-slate-200 flex items-center justify-between">
            <div>
              <div className="text-xs text-slate-500">Dry-Run: Purgeable SCs</div>
              <div className="text-2xl font-semibold text-rose-700">{preview.purgeableScCount}</div>
            </div>
            <button onClick={() => void handlePurge()} className="px-4 py-2 rounded bg-rose-600 text-white text-sm">
              Purge Now
            </button>
          </div>
        </div>
      )}

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        <div className="px-4 py-3 font-semibold text-sm border-b bg-slate-50">Archived Size Cards ({archived.length})</div>
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading archived SCs...</div>
        ) : archived.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No archived Size Cards.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-2 text-left">SC Number</th>
                <th className="px-4 py-2 text-left">Status</th>
                <th className="px-4 py-2 text-left">Archived At</th>
                <th className="px-4 py-2 text-left">Reason</th>
                <th className="px-4 py-2 text-left">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {archived.map((item) => (
                <tr key={item.scId}>
                  <td className="px-4 py-2 font-mono">{item.scNumber}</td>
                  <td className="px-4 py-2">{item.status}</td>
                  <td className="px-4 py-2">{item.archivedAt}</td>
                  <td className="px-4 py-2">{item.archiveReason || '-'}</td>
                  <td className="px-4 py-2">
                    <button onClick={() => void handleRestore(item.scId)} className="px-2 py-1 rounded bg-emerald-600 text-white text-xs">
                      Restore
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
