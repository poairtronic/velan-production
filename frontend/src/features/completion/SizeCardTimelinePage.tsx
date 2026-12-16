import { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { orderApi } from '@/lib/api/types/order';

export function SizeCardTimelinePage() {
  const [searchParams] = useSearchParams();
  const [scId, setScId] = useState(searchParams.get('scId') || '');
  const [overview, setOverview] = useState<{
    scNumber: string;
    lifecycleStage: string;
    totalPieces: number;
    completedPieces: number;
    packedProducts: number;
    totalProducts: number;
  } | null>(null);
  const [pieces, setPieces] = useState<Array<{
    pieceId: string;
    serialNumber: string;
    productName: string;
    status: string;
    completedOperations: number;
    totalOperations: number;
  }>>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const load = async () => {
    if (!scId.trim()) return;
    setLoading(true);
    setError(null);
    try {
      const [ov, pcs] = await Promise.all([
        orderApi.getScCompletionOverview(scId.trim()),
        orderApi.getScCompletionPieces(scId.trim()),
      ]);
      setOverview(ov);
      setPieces(pcs || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load SC timeline');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    if (scId.trim()) {
      void load();
    }
  }, []);

  return (
    <div className="p-6 space-y-6">
      <div>
        <h1 className="text-2xl font-semibold text-slate-900">Size Card Timeline &amp; Completion</h1>
        <p className="text-sm text-slate-500">Automatic Packed / Complete / Delivered lifecycle tracking (C-1 manual fulfilment is OFF).</p>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}

      <div className="flex gap-2 bg-white p-4 rounded border border-slate-200">
        <input
          value={scId}
          onChange={(e) => setScId(e.target.value)}
          placeholder="Enter Size Card UUID"
          className="border rounded px-3 py-2 text-sm flex-1"
        />
        <button onClick={() => void load()} className="px-4 py-2 rounded bg-indigo-600 text-white text-sm">
          Load Timeline
        </button>
      </div>

      {overview && (
        <div className="grid grid-cols-1 md:grid-cols-4 gap-4">
          <div className="bg-white p-4 rounded border border-slate-200">
            <div className="text-xs text-slate-500">SC Number</div>
            <div className="text-lg font-semibold">{overview.scNumber}</div>
          </div>
          <div className="bg-white p-4 rounded border border-slate-200">
            <div className="text-xs text-slate-500">Lifecycle Stage</div>
            <div className="text-lg font-semibold text-emerald-700">{overview.lifecycleStage}</div>
          </div>
          <div className="bg-white p-4 rounded border border-slate-200">
            <div className="text-xs text-slate-500">Pieces Completed</div>
            <div className="text-lg font-semibold">{overview.completedPieces} / {overview.totalPieces}</div>
          </div>
          <div className="bg-white p-4 rounded border border-slate-200">
            <div className="text-xs text-slate-500">Products Packed</div>
            <div className="text-lg font-semibold">{overview.packedProducts} / {overview.totalProducts}</div>
          </div>
        </div>
      )}

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading timeline...</div>
        ) : pieces.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">Enter a Size Card UUID to view piece completion status.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">Serial</th>
                <th className="px-4 py-3 text-left">Product</th>
                <th className="px-4 py-3 text-left">Status</th>
                <th className="px-4 py-3 text-left">Operations</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {pieces.map((p) => (
                <tr key={p.pieceId} className="hover:bg-slate-50">
                  <td className="px-4 py-2 font-mono">{p.serialNumber}</td>
                  <td className="px-4 py-2">{p.productName}</td>
                  <td className="px-4 py-2">{p.status}</td>
                  <td className="px-4 py-2">{p.completedOperations} / {p.totalOperations}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
