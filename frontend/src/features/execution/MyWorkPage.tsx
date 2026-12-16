import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { executionApi } from '@/lib/api/types/execution';

interface WorkEntry {
  entryId: string;
  priorityRank: number;
  scNumber: string;
  productName: string;
  operationName: string;
  targetQuantity?: number;
  pmNote?: string;
  readyCount: number;
  openedCount: number;
}

export function MyWorkPage() {
  const navigate = useNavigate();
  const [date, setDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [entries, setEntries] = useState<WorkEntry[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await executionApi.getOperatorWorklist({ date, page: 0, size: 50 });
      setEntries(res.entries || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load operator worklist');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, [date]);

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">My Work</h1>
          <p className="text-sm text-slate-500">Scheduled jobs assigned to you. No start/stop timers—open a job to enter measurements.</p>
        </div>
        <div className="flex items-center gap-2">
          <input type="date" value={date} onChange={(e) => setDate(e.target.value)} className="border rounded px-3 py-2 text-sm" />
          <button onClick={() => void load()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
            Refresh
          </button>
        </div>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading scheduled jobs...</div>
        ) : entries.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No scheduled jobs for {date}.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">Priority</th>
                <th className="px-4 py-3 text-left">SC</th>
                <th className="px-4 py-3 text-left">Product</th>
                <th className="px-4 py-3 text-left">Operation</th>
                <th className="px-4 py-3 text-left">Ready / Opened</th>
                <th className="px-4 py-3 text-left">PM Note</th>
                <th className="px-4 py-3 text-left">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {entries.map((entry) => (
                <tr key={entry.entryId} className="hover:bg-slate-50">
                  <td className="px-4 py-2 font-semibold">P{entry.priorityRank}</td>
                  <td className="px-4 py-2 font-mono">{entry.scNumber}</td>
                  <td className="px-4 py-2">{entry.productName}</td>
                  <td className="px-4 py-2">{entry.operationName}</td>
                  <td className="px-4 py-2">{entry.readyCount} / {entry.openedCount}</td>
                  <td className="px-4 py-2 text-slate-500">{entry.pmNote || '-'}</td>
                  <td className="px-4 py-2">
                    <button
                      onClick={() => navigate(`/execution/my-work/operation?entryId=${entry.entryId}`)}
                      className="px-3 py-1 rounded bg-indigo-600 text-white text-xs hover:bg-indigo-500"
                    >
                      Open Job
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
