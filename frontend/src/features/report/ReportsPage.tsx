import { useEffect, useState } from 'react';
import { apiRequest } from '@/lib/api/client';

interface DailyReportRun {
  reportDate: string;
  status: string;
  generatedAt?: string;
}

interface ReportCatalogItem {
  key: string;
  name: string;
  description: string;
  module: string;
  requiredPermission: string;
}

interface UserReportPreferenceItem {
  reportKey: string;
  name: string;
  enabled: boolean;
}

interface DeliveryLogRow {
  id: string;
  reportDate: string;
  reportKeys: string;
  status: string;
  attempts: number;
  lastError: string | null;
  sentAt: string | null;
}

export function ReportsPage() {
  const [runs, setRuns] = useState<DailyReportRun[]>([]);
  const [catalog, setCatalog] = useState<ReportCatalogItem[]>([]);
  const [prefs, setPrefs] = useState<UserReportPreferenceItem[]>([]);
  const [deliveries, setDeliveries] = useState<DeliveryLogRow[]>([]);
  const [sendNowMsg, setSendNowMsg] = useState<string | null>(null);
  const [fromDate, setFromDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [toDate, setToDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [scNumber, setScNumber] = useState('');
  const [poNumber, setPoNumber] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const [runsRes, catRes, prefRes, delRes] = await Promise.all([
        apiRequest<DailyReportRun[]>('/api/v1/reports/daily?limit=30'),
        apiRequest<ReportCatalogItem[]>('/api/v1/reports/catalog'),
        apiRequest<UserReportPreferenceItem[]>('/api/v1/reports/catalog/preferences'),
        apiRequest<DeliveryLogRow[]>('/api/v1/reports/catalog/deliveries'),
      ]);
      setRuns(runsRes || []);
      setCatalog(catRes || []);
      setPrefs(prefRes || []);
      setDeliveries(delRes || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load reports');
    } finally {
      setLoading(false);
    }
  };

  const togglePref = async (reportKey: string, enabled: boolean) => {
    try {
      const updated = await apiRequest<UserReportPreferenceItem>(`/api/v1/reports/catalog/preferences/${reportKey}`, {
        method: 'PUT',
        body: JSON.stringify({ enabled }),
      });
      setPrefs((prev) => prev.map((p) => (p.reportKey === reportKey ? updated : p)));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to update preference');
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const sendNow = async () => {
    setSendNowMsg(null);
    try {
      const res = await apiRequest<{ status: string; reportKeys: string }>('/api/v1/reports/catalog/send-now', { method: 'POST' });
      setSendNowMsg(`Status: ${res.status} (${res.reportKeys})`);
      void load();
    } catch (err) {
      setSendNowMsg(err instanceof Error ? err.message : 'Failed to send reports');
    }
  };

  const exportReport = async (reportKey: string, qs: string) => {
    setError(null);
    try {
      const rawBase = import.meta.env.VITE_API_BASE_URL || 'http://localhost:8080';
      const baseUrl = rawBase.replace(/\/api\/v1\/?$/, '');
      const token = localStorage.getItem('velan_access_token') || sessionStorage.getItem('velan_access_token') || '';
      const res = await fetch(`${baseUrl}/api/v1/reports/catalog/${reportKey}/export?${qs}`, {
        headers: token ? { Authorization: `Bearer ${token}` } : {},
        credentials: 'include',
      });
      if (!res.ok) {
        throw new Error(`Export failed (${res.status})`);
      }
      const blob = await res.blob();
      const url = window.URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = `${reportKey.toLowerCase()}.xlsx`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      window.URL.revokeObjectURL(url);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Export failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Reports</h1>
          <p className="text-sm text-slate-500">Daily 9 AM IST reports and on-demand Excel exports.</p>
        </div>
        <div className="flex items-center gap-2">
          <button onClick={() => void sendNow()} className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
            Send me my reports now
          </button>
          <button onClick={() => void load()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
            Refresh
          </button>
        </div>
      </div>
      {sendNowMsg && <div className="p-3 rounded bg-slate-50 border border-slate-200 text-slate-700 text-sm">{sendNowMsg}</div>}

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}

      <div className="flex flex-wrap items-center gap-3 bg-white p-4 rounded border border-slate-200">
        <input type="date" value={fromDate} onChange={(e) => setFromDate(e.target.value)} className="border rounded px-3 py-2 text-sm" />
        <input type="date" value={toDate} onChange={(e) => setToDate(e.target.value)} className="border rounded px-3 py-2 text-sm" />
        <input type="text" placeholder="SC No (optional)" value={scNumber} onChange={(e) => setScNumber(e.target.value)} className="border rounded px-3 py-2 text-sm" />
        <input type="text" placeholder="PO No (optional)" value={poNumber} onChange={(e) => setPoNumber(e.target.value)} className="border rounded px-3 py-2 text-sm" />
      </div>

      {catalog.length > 0 && (
        <div className="bg-white rounded border border-slate-200 p-4 space-y-3">
          <h2 className="text-base font-semibold text-slate-900">Reports Catalog</h2>
          <p className="text-xs text-amber-700 bg-amber-50 border border-amber-200 rounded px-3 py-1.5">
            Note: Users without an email address on their account will not receive scheduled 9 AM emails.
          </p>
          <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
            {catalog.map((c) => {
              const pref = prefs.find((p) => p.reportKey === c.key);
              const qs = new URLSearchParams({ fromDate, toDate, ...(scNumber ? { scNumber } : {}), ...(poNumber ? { poNumber } : {}) }).toString();
              return (
                <div key={c.key} className="rounded border p-3 space-y-2">
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <div className="text-sm font-semibold text-slate-900">{c.name}</div>
                      <div className="text-xs text-slate-500">{c.description}</div>
                    </div>
                  </div>
                  <div className="flex items-center justify-between pt-2">
                    <label className="flex items-center gap-1.5 text-xs text-slate-700">
                      <input
                        type="checkbox"
                        checked={Boolean(pref?.enabled)}
                        onChange={(e) => void togglePref(c.key, e.target.checked)}
                      />
                      My reports
                    </label>
                    <button
                      type="button"
                      onClick={() => void exportReport(c.key, qs)}
                      className="px-3 py-1 rounded bg-indigo-600 text-white text-xs"
                    >
                      Export Excel
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      )}

      {deliveries.length > 0 && (
        <div className="bg-white rounded border border-slate-200 p-4 space-y-2">
          <h2 className="text-base font-semibold text-slate-900">My Deliveries</h2>
          <table className="w-full text-xs">
            <thead>
              <tr className="border-b text-left">
                <th className="px-2 py-1.5">Date</th>
                <th className="px-2 py-1.5">Reports</th>
                <th className="px-2 py-1.5">Status</th>
                <th className="px-2 py-1.5">Attempts</th>
                <th className="px-2 py-1.5">Error</th>
              </tr>
            </thead>
            <tbody>
              {deliveries.map((d) => (
                <tr key={d.id} className="border-b">
                  <td className="px-2 py-1.5">{d.reportDate}</td>
                  <td className="px-2 py-1.5 font-mono">{d.reportKeys}</td>
                  <td className="px-2 py-1.5 font-semibold">{d.status}</td>
                  <td className="px-2 py-1.5">{d.attempts}</td>
                  <td className={`px-2 py-1.5 ${d.lastError ? 'text-red-600' : 'text-slate-400'}`}>{d.lastError || '-'}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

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
