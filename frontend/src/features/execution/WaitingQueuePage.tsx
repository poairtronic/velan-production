import { useEffect, useState } from 'react';
import { executionApi, WaitingQueueItem } from '@/lib/api/types/execution';

export function WaitingQueuePage() {
  const [items, setItems] = useState<WaitingQueueItem[]>([]);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [sectionId, setSectionId] = useState('');
  const [operationId, setOperationId] = useState('');
  const [productId, setProductId] = useState('');
  const [operatorId, setOperatorId] = useState('');
  const [machineId, setMachineId] = useState('');
  const [reason, setReason] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const loadQueue = async () => {
    setLoading(true);
    setError(null);
    try {
      const data = await executionApi.listWaitingQueue({
        sectionId: sectionId || undefined,
        operationId: operationId || undefined,
        productId: productId || undefined,
      });
      setItems(data);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load waiting queue');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadQueue();
  }, []);

  const toggleSelect = (id: string) => {
    setSelectedIds((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  };

  const handleSchedule = async () => {
    if (selectedIds.length === 0 || !operatorId.trim()) {
      setError('Select at least one item and enter an Operator ID.');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      const res = await executionApi.scheduleToPending(
        selectedIds,
        machineId.trim() || null,
        operatorId.trim(),
      );
      setMessage(`Scheduled ${res.scheduledCount} operation(s) to READY.`);
      setSelectedIds([]);
      await loadQueue();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Schedule failed');
    }
  };

  const handleUnschedule = async () => {
    if (selectedIds.length === 0 || reason.trim().length < 10) {
      setError('Select items and enter a reason (>= 10 characters).');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      const res = await executionApi.unschedule(selectedIds, reason.trim());
      setMessage(`Unscheduled ${res.unscheduledCount} operation(s).`);
      setSelectedIds([]);
      setReason('');
      await loadQueue();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Unschedule failed');
    }
  };

  const handleReassign = async () => {
    if (selectedIds.length === 0 || !operatorId.trim() || reason.trim().length < 10) {
      setError('Select items, enter Operator ID, and provide reason (>= 10 characters).');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      const res = await executionApi.reassign(
        selectedIds,
        operatorId.trim(),
        machineId.trim() || null,
        reason.trim(),
      );
      setMessage(`Reassigned ${res.reassignedCount} operation(s).`);
      setSelectedIds([]);
      setReason('');
      await loadQueue();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Reassign failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Waiting Hall</h1>
          <p className="text-sm text-slate-500">
            Calculated waiting piece operations ready for PM routing and operator scheduling.
          </p>
        </div>
        <button
          onClick={() => void loadQueue()}
          className="px-4 py-2 rounded bg-slate-800 text-white text-sm hover:bg-slate-700"
        >
          Refresh
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="grid grid-cols-1 md:grid-cols-4 gap-3 bg-white p-4 rounded border border-slate-200">
        <input
          value={sectionId}
          onChange={(e) => setSectionId(e.target.value)}
          placeholder="Filter Section UUID"
          className="border rounded px-3 py-2 text-sm"
        />
        <input
          value={operationId}
          onChange={(e) => setOperationId(e.target.value)}
          placeholder="Filter Operation UUID"
          className="border rounded px-3 py-2 text-sm"
        />
        <input
          value={productId}
          onChange={(e) => setProductId(e.target.value)}
          placeholder="Filter Product UUID"
          className="border rounded px-3 py-2 text-sm"
        />
        <button
          onClick={() => void loadQueue()}
          className="px-4 py-2 rounded bg-indigo-600 text-white text-sm hover:bg-indigo-500"
        >
          Apply Filters
        </button>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-4 gap-3 bg-white p-4 rounded border border-slate-200">
        <input
          value={operatorId}
          onChange={(e) => setOperatorId(e.target.value)}
          placeholder="Operator UUID"
          className="border rounded px-3 py-2 text-sm"
        />
        <input
          value={machineId}
          onChange={(e) => setMachineId(e.target.value)}
          placeholder="Machine UUID (optional)"
          className="border rounded px-3 py-2 text-sm"
        />
        <input
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          placeholder="Reason (>= 10 chars for unschedule/reassign)"
          className="border rounded px-3 py-2 text-sm"
        />
        <div className="flex gap-2">
          <button
            onClick={() => void handleSchedule()}
            className="px-3 py-2 rounded bg-emerald-600 text-white text-sm hover:bg-emerald-500"
          >
            Schedule ({selectedIds.length})
          </button>
          <button
            onClick={() => void handleReassign()}
            className="px-3 py-2 rounded bg-amber-600 text-white text-sm hover:bg-amber-500"
          >
            Reassign
          </button>
          <button
            onClick={() => void handleUnschedule()}
            className="px-3 py-2 rounded bg-rose-600 text-white text-sm hover:bg-rose-500"
          >
            Unschedule
          </button>
        </div>
      </div>

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading waiting queue...</div>
        ) : items.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No waiting operations found.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">Select</th>
                <th className="px-4 py-3 text-left">Serial</th>
                <th className="px-4 py-3 text-left">Product</th>
                <th className="px-4 py-3 text-left">Operation</th>
                <th className="px-4 py-3 text-left">Status</th>
                <th className="px-4 py-3 text-left">Route</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {items.map((item) => (
                <tr key={item.pieceOperationId} className="hover:bg-slate-50">
                  <td className="px-4 py-2">
                    <input
                      type="checkbox"
                      checked={selectedIds.includes(item.pieceOperationId)}
                      onChange={() => toggleSelect(item.pieceOperationId)}
                    />
                  </td>
                  <td className="px-4 py-2 font-mono">{item.serialNumber}</td>
                  <td className="px-4 py-2">{item.productName}</td>
                  <td className="px-4 py-2">{item.operationName}</td>
                  <td className="px-4 py-2">{item.status}</td>
                  <td className="px-4 py-2">{item.effectiveRoute}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
