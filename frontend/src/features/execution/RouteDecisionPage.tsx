import { useEffect, useState } from 'react';
import { executionApi } from '@/lib/api/types/execution';

interface FlatRouteItem {
  pieceOperationId: string;
  serialNumber: string;
  productName: string;
  operationName: string;
  effectiveRoute: string;
}

export function RouteDecisionPage() {
  const [items, setItems] = useState<FlatRouteItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await executionApi.listWaitingQueue();
      setItems(
        (data.items || []).flatMap((g) =>
          g.pieces.map((p) => ({
            pieceOperationId: p.pieceOperationId,
            serialNumber: p.serialNumber,
            productName: g.productName,
            operationName: g.operationName,
            effectiveRoute: 'IN_HOUSE',
          })),
        ),
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load waiting operations');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, []);

  const handleRoute = async (pieceOperationId: string, routeType: 'IN_HOUSE' | 'VENDOR') => {
    setError(null);
    setMessage(null);
    try {
      await executionApi.setPieceOperationRoute(pieceOperationId, routeType);
      setMessage(`Updated route to ${routeType}.`);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to update route');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Route Decision</h1>
          <p className="text-sm text-slate-500">
            Decide per piece operation whether work runs In-House or goes to a Vendor.
          </p>
        </div>
        <button
          onClick={() => void load()}
          className="px-4 py-2 rounded bg-slate-800 text-white text-sm hover:bg-slate-700"
        >
          Refresh
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading piece operations...</div>
        ) : items.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No waiting piece operations to route.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">Serial</th>
                <th className="px-4 py-3 text-left">Product</th>
                <th className="px-4 py-3 text-left">Operation</th>
                <th className="px-4 py-3 text-left">Current Route</th>
                <th className="px-4 py-3 text-left">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {items.map((item) => (
                <tr key={item.pieceOperationId} className="hover:bg-slate-50">
                  <td className="px-4 py-2 font-mono">{item.serialNumber}</td>
                  <td className="px-4 py-2">{item.productName}</td>
                  <td className="px-4 py-2">{item.operationName}</td>
                  <td className="px-4 py-2">{item.effectiveRoute}</td>
                  <td className="px-4 py-2 flex gap-2">
                    <button
                      onClick={() => void handleRoute(item.pieceOperationId, 'IN_HOUSE')}
                      className="px-3 py-1 rounded bg-indigo-600 text-white text-xs hover:bg-indigo-500"
                    >
                      Set In-House
                    </button>
                    <button
                      onClick={() => void handleRoute(item.pieceOperationId, 'VENDOR')}
                      className="px-3 py-1 rounded bg-amber-600 text-white text-xs hover:bg-amber-500"
                    >
                      Set Vendor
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
