import { useEffect, useState } from 'react';
import { apiRequest } from '@/lib/api/client';

export function ManagementAnalyticsPage() {
  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');
  const [scId, setScId] = useState('');
  const [sectionId, setSectionId] = useState('');
  const [data, setData] = useState<Record<string, unknown> | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = async (refresh = false) => {
    setLoading(true);
    setError(null);
    try {
      const qs = new URLSearchParams();
      if (fromDate) qs.set('fromDate', fromDate);
      if (toDate) qs.set('toDate', toDate);
      if (scId.trim()) qs.set('scId', scId.trim());
      if (sectionId.trim()) qs.set('sectionId', sectionId.trim());
      if (refresh) qs.set('refresh', 'true');
      const res = await apiRequest<Record<string, unknown>>(`/api/v1/dashboard/summary?${qs.toString()}`);
      setData(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load analytics');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load(false);
  }, []);

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Management Analytics</h1>
          <p className="text-sm text-slate-500">Live dashboard summary across Shop Floor, Vendor, Quality, and SC Progress.</p>
        </div>
        <button onClick={() => void load(true)} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
          Refresh
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}

      <div className="grid grid-cols-1 md:grid-cols-5 gap-3 bg-white p-4 rounded border border-slate-200">
        <input type="date" value={fromDate} onChange={(e) => setFromDate(e.target.value)} className="border rounded px-3 py-2 text-sm" />
        <input type="date" value={toDate} onChange={(e) => setToDate(e.target.value)} className="border rounded px-3 py-2 text-sm" />
        <input value={scId} onChange={(e) => setScId(e.target.value)} placeholder="SC UUID" className="border rounded px-3 py-2 text-sm" />
        <input value={sectionId} onChange={(e) => setSectionId(e.target.value)} placeholder="Section UUID" className="border rounded px-3 py-2 text-sm" />
        <button onClick={() => void load(false)} className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
          Apply Filters
        </button>
      </div>

      <div className="bg-white rounded border border-slate-200 p-4">
        {loading ? (
          <div className="text-sm text-slate-500">Loading analytics...</div>
        ) : (
          <pre className="text-xs text-slate-700 overflow-x-auto">{JSON.stringify(data, null, 2)}</pre>
        )}
      </div>
    </div>
  );
}
