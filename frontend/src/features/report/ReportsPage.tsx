import { useEffect, useState } from 'react';
import { apiRequest } from '@/lib/api/client';

interface DailyReportRun {
  reportDate: string;
  status: string;
  generatedAt?: string;
}

export function ReportsPage() {
  const [runs, setRuns] = useState<DailyReportRun[]>([]);
  const [fromDate, setFromDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [toDate, setToDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await apiRequest<DailyReportRun[]>('/api/v1/reports/daily?limit=30');
      setRuns(res || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load daily reports');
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
          <h1 className="text-2xl font-semibold text-slate-900">Reports</h1>
          <p className="text-sm text-slate-500">Daily 9 AM IST reports and on-demand Excel exports.</p>
        </div>
        <button onClick={() => void load()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
          Refresh
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}

      <div className="flex items-center gap-3 bg-white p-4 rounded border border-slate-200">
        <input type="date" value={fromDate} onChange={(e) => setFromDate(e.target.value)} className="border rounded px-3 py-2 text-sm" />
        <input type="date" value={toDate} onChange={(e) => setToDate(e.target.value)} className="border rounded px-3 py-2 text-sm" />
        <a
          href={`/api/v1/reports/export?fromDate=${fromDate}&toDate=${toDate}`}
          className="px-4 py-2 rounded bg-indigo-600 text-white text-sm"
        >
          Export Excel
        </a>
      </div>

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading daily reports...</div>
        ) : runs.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No daily 9 AM reports generated yet.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">Report Date</th>
                <th className="px-4 py-3 text-left">Status</th>
                <th className="px-4 py-3 text-left">Generated At</th>
                <th className="px-4 py-3 text-left">Download</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {runs.map((r) => (
                <tr key={r.reportDate}>
                  <td className="px-4 py-2 font-mono">{r.reportDate}</td>
                  <td className="px-4 py-2">{r.status}</td>
                  <td className="px-4 py-2">{r.generatedAt || '-'}</td>
                  <td className="px-4 py-2">
                    <a href={`/api/v1/reports/daily/${r.reportDate}/download`} className="text-indigo-600 hover:underline">
                      Download .xlsx
                    </a>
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
