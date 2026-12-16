import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { QcSummaryItem, qualityApi } from '@/lib/api/types/quality';

export function QcQueuePage() {
  const navigate = useNavigate();
  const [date, setDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [items, setItems] = useState<QcSummaryItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await qualityApi.getQcSummary(date);
      setItems(res.items || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load QC queue');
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
          <h1 className="text-2xl font-semibold text-slate-900">QC Queue</h1>
          <p className="text-sm text-slate-500">Submitted in-house and vendor inward operations awaiting blind QC inspection.</p>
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
          <div className="p-6 text-sm text-slate-500">Loading QC queue...</div>
        ) : items.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No operations pending QC for {date}.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">SC</th>
                <th className="px-4 py-3 text-left">Product</th>
                <th className="px-4 py-3 text-left">Operation</th>
                <th className="px-4 py-3 text-left">Kind</th>
                <th className="px-4 py-3 text-left">Pending / In Progress</th>
                <th className="px-4 py-3 text-left">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {items.map((item) => (
                <tr key={`${item.scProductId}-${item.snapshotStepId}`} className="hover:bg-slate-50">
                  <td className="px-4 py-2 font-mono">{item.scNumber}</td>
                  <td className="px-4 py-2">{item.productName}</td>
                  <td className="px-4 py-2">{item.operationName}</td>
                  <td className="px-4 py-2">{item.operationKind}</td>
                  <td className="px-4 py-2">{item.qcPendingCount} / {item.qcInProgressCount}</td>
                  <td className="px-4 py-2">
                    <button
                      onClick={() =>
                        navigate(`/quality/qc-queue/operation?scProductId=${item.scProductId}&snapshotStepId=${item.snapshotStepId}`)
                      }
                      className="px-3 py-1 rounded bg-indigo-600 text-white text-xs hover:bg-indigo-500"
                    >
                      Inspect (Blind)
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
