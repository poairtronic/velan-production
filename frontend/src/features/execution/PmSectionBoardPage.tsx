import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { apiRequest } from '@/lib/api/client';

interface BoardTotals {
  assigned: number;
  pending: number;
  atQc: number;
  completed: number;
  failed: number;
  withVendor: number;
}

interface UserBoardRow {
  user_id: string;
  user_name: string;
  assigned: number;
  pending: number;
  at_qc: number;
  completed: number;
  failed: number;
}

export function PmSectionBoardPage() {
  const [fromDate, setFromDate] = useState(() => {
    const d = new Date();
    d.setDate(d.getDate() - 7);
    return d.toISOString().slice(0, 10);
  });
  const [toDate, setToDate] = useState(() => {
    const d = new Date();
    d.setDate(d.getDate() + 1);
    return d.toISOString().slice(0, 10);
  });
  const [scNumber, setScNumber] = useState('');
  const [poNumber, setPoNumber] = useState('');
  const [totals, setTotals] = useState<BoardTotals>({
    assigned: 0,
    pending: 0,
    atQc: 0,
    completed: 0,
    failed: 0,
    withVendor: 0,
  });
  const [byUser, setByUser] = useState<UserBoardRow[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadBoard = async () => {
    setLoading(true);
    setError(null);
    try {
      const qs = new URLSearchParams({ fromDate, toDate });
      if (scNumber.trim()) qs.set('scNumber', scNumber.trim());
      if (poNumber.trim()) qs.set('poNumber', poNumber.trim());
      const res = await apiRequest<{ totals?: BoardTotals; byUser?: UserBoardRow[] }>(
        `/api/v1/worklists/board/summary?${qs.toString()}`,
      );
      setTotals(
        res.totals || { assigned: 0, pending: 0, atQc: 0, completed: 0, failed: 0, withVendor: 0 },
      );
      setByUser(res.byUser || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load PM board');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadBoard();
  }, []);

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">PM Section Board</h1>
          <p className="text-sm text-slate-500">Assigned, pending, QC, completed, failed, and vendor counts.</p>
        </div>
        <div className="flex gap-2">
          <Link to="/execution/pm-board/controls" className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
            Operation Controls
          </Link>
          <Link to="/execution/waiting-queue" className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
            Waiting Hall
          </Link>
        </div>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}

      <div className="grid grid-cols-1 md:grid-cols-5 gap-3 bg-white p-4 rounded border border-slate-200">
        <input type="date" value={fromDate} onChange={(e) => setFromDate(e.target.value)} className="border rounded px-3 py-2 text-sm" />
        <input type="date" value={toDate} onChange={(e) => setToDate(e.target.value)} className="border rounded px-3 py-2 text-sm" />
        <input value={scNumber} onChange={(e) => setScNumber(e.target.value)} placeholder="SC Number" className="border rounded px-3 py-2 text-sm" />
        <input value={poNumber} onChange={(e) => setPoNumber(e.target.value)} placeholder="PO Number" className="border rounded px-3 py-2 text-sm" />
        <button onClick={() => void loadBoard()} className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
          Apply
        </button>
      </div>

      <div className="grid grid-cols-2 md:grid-cols-6 gap-3">
        {[
          ['Assigned', totals.assigned],
          ['Pending', totals.pending],
          ['At QC', totals.atQc],
          ['Completed', totals.completed],
          ['Failed', totals.failed],
          ['With Vendor', totals.withVendor],
        ].map(([label, val]) => (
          <div key={String(label)} className="bg-white p-4 rounded border border-slate-200">
            <div className="text-xs text-slate-500">{label}</div>
            <div className="text-2xl font-semibold text-slate-900">{val}</div>
          </div>
        ))}
      </div>

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        <div className="px-4 py-3 border-b bg-slate-50 font-semibold text-sm text-slate-800">By User</div>
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading board...</div>
        ) : byUser.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No assigned work in this date range.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">User</th>
                <th className="px-4 py-3 text-right">Assigned</th>
                <th className="px-4 py-3 text-right">Pending</th>
                <th className="px-4 py-3 text-right">At QC</th>
                <th className="px-4 py-3 text-right">Completed</th>
                <th className="px-4 py-3 text-right">Failed</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {byUser.map((u) => (
                <tr key={u.user_id} className="hover:bg-slate-50">
                  <td className="px-4 py-2 font-medium">{u.user_name}</td>
                  <td className="px-4 py-2 text-right font-semibold">{u.assigned}</td>
                  <td className="px-4 py-2 text-right">{u.pending}</td>
                  <td className="px-4 py-2 text-right">{u.at_qc}</td>
                  <td className="px-4 py-2 text-right">{u.completed}</td>
                  <td className="px-4 py-2 text-right">{u.failed}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
