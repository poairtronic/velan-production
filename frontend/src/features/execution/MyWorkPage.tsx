import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { executionApi } from '@/lib/api/types/execution';
import { useAuth } from '@/features/iam/AuthContext';
import { apiRequest } from '@/lib/api/client';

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

interface QcSummaryItem {
  scId: string;
  scNumber: string;
  scProductId: string;
  productName: string;
  snapshotStepId: string;
  operationName: string;
  qcPendingCount?: number;
  qcInProgressCount?: number;
  pendingCount?: number;
  assignedToMeCount?: number;
  assignedUserName?: string | null;
}

export function MyWorkPage() {
  const navigate = useNavigate();
  const { user } = useAuth();
  const isQc = Boolean(user?.roles?.includes('QC'));
  const isOperator = Boolean(user?.roles?.includes('OPERATOR'));

  const todayIst = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Kolkata',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(new Date());

  const [date, setDate] = useState(todayIst);
  const isFutureDate = date > todayIst;
  const [entries, setEntries] = useState<WorkEntry[]>([]);
  const [qcItems, setQcItems] = useState<QcSummaryItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const [opRes, qcRes] = await Promise.all([
        isOperator || !isQc
          ? executionApi.getOperatorWorklist({ date, page: 0, size: 50 }).catch(() => ({ entries: [] }))
          : Promise.resolve({ entries: [] }),
        isQc
          ? apiRequest<{ items?: QcSummaryItem[] }>('/api/v1/worklists/qc/summary').catch(() => ({ items: [] }))
          : Promise.resolve({ items: [] }),
      ]);
      setEntries(opRes.entries || []);
      setQcItems(qcRes.items || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load worklist');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, [date, isQc]);

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">My Work</h1>
          <p className="text-sm text-slate-500">
            {isQc
              ? 'QC Pending items in your sections and scheduled jobs assigned to you.'
              : 'Scheduled jobs assigned to you. Open a job to enter measurements.'}
          </p>
        </div>
        <div className="flex items-center gap-2">
          <input type="date" value={date} onChange={(e) => setDate(e.target.value)} className="border rounded px-3 py-2 text-sm" />
          <button onClick={() => void load()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
            Refresh
          </button>
        </div>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}

      {isQc && (
        <div className="bg-white rounded border border-slate-200 overflow-x-auto">
          <div className="px-4 py-3 border-b bg-slate-50 font-semibold text-sm text-slate-800">
            QC Queue (My Sections)
          </div>
          {loading ? (
            <div className="p-6 text-sm text-slate-500">Loading QC queue...</div>
          ) : qcItems.length === 0 ? (
            <div className="p-6 text-sm text-slate-500">No QC_PENDING items in your sections.</div>
          ) : (
            <table className="min-w-full divide-y divide-slate-200 text-sm">
              <thead className="bg-slate-50">
                <tr>
                  <th className="px-4 py-3 text-left">SC</th>
                  <th className="px-4 py-3 text-left">Product</th>
                  <th className="px-4 py-3 text-left">Operation</th>
                  <th className="px-4 py-3 text-left">Assigned</th>
                  <th className="px-4 py-3 text-right">Pending Qty</th>
                  <th className="px-4 py-3 text-left">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200">
                {qcItems.map((q) => {
                  const pendingQty = (q.qcPendingCount ?? q.pendingCount ?? 0) + (q.qcInProgressCount ?? 0);
                  const assignedToMe = (q.assignedToMeCount ?? 0) > 0;
                  return (
                  <tr key={`${q.scProductId}-${q.snapshotStepId}`} className={assignedToMe ? 'bg-indigo-50/50 hover:bg-indigo-50' : 'hover:bg-slate-50'}>
                    <td className="px-4 py-2 font-mono">{q.scNumber}</td>
                    <td className="px-4 py-2">{q.productName}</td>
                    <td className="px-4 py-2">{q.operationName}</td>
                    <td className="px-4 py-2">
                      {assignedToMe ? (
                        <span className="px-2 py-0.5 rounded-full text-[11px] font-semibold bg-indigo-100 text-indigo-800">
                          Assigned to me
                        </span>
                      ) : q.assignedUserName ? (
                        <span className="text-xs text-slate-600">{q.assignedUserName}</span>
                      ) : (
                        <span className="text-xs text-slate-400">Section pool</span>
                      )}
                    </td>
                    <td className="px-4 py-2 text-right font-semibold">{pendingQty}</td>
                    <td className="px-4 py-2">
                      <button
                        onClick={() => navigate(`/quality/qc-queue/operation?scProductId=${q.scProductId}&snapshotStepId=${q.snapshotStepId}`)}
                        className="px-3 py-1 rounded bg-indigo-600 text-white text-xs hover:bg-indigo-500"
                      >
                        Inspect
                      </button>
                    </td>
                  </tr>
                  );
                })}
              </tbody>
            </table>
          )}
        </div>
      )}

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
                  <td className="px-4 py-2">
                    {isFutureDate ? (
                      <span className="inline-flex items-center px-2.5 py-1 rounded-full text-xs font-medium bg-amber-50 text-amber-800 border border-amber-200">
                        Upcoming – opens on {date}
                      </span>
                    ) : (
                      <button
                        onClick={() => navigate(`/execution/my-work/operation?entryId=${entry.entryId}`)}
                        className="px-3 py-1 rounded bg-indigo-600 text-white text-xs hover:bg-indigo-500"
                      >
                        Open Job
                      </button>
                    )}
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
