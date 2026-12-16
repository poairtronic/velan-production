import { useEffect, useState } from 'react';
import { DailyPriorityEntry, executionApi } from '@/lib/api/types/execution';

export function DailyPrioritiesPage() {
  const [priorityDate, setPriorityDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [operatorId, setOperatorId] = useState('');
  const [newOperatorId, setNewOperatorId] = useState('');
  const [reason, setReason] = useState('');
  const [entries, setEntries] = useState<DailyPriorityEntry[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await executionApi.listDailyPriorities(priorityDate, operatorId.trim() || undefined);
      setEntries(res.entries || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load daily priorities');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, [priorityDate]);

  const handleRemove = async (entryId: string) => {
    if (reason.trim().length < 10) {
      setError('Reason must be at least 10 characters to remove an entry.');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      await executionApi.removeDailyPriority(entryId, reason.trim());
      setMessage('Entry removed (unscheduled).');
      setReason('');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Remove failed');
    }
  };

  const handleReassign = async (entryId: string) => {
    if (!newOperatorId.trim() || reason.trim().length < 10) {
      setError('Enter New Operator UUID and a reason (>= 10 characters).');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      await executionApi.reassignDailyPriority(entryId, newOperatorId.trim(), reason.trim());
      setMessage('Entry reassigned.');
      setReason('');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Reassign failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Daily Priorities</h1>
          <p className="text-sm text-slate-500">
            C3 Option A: Work enters via Waiting Hall scheduling. Reorder, reassign, or remove with reason.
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

      <div className="grid grid-cols-1 md:grid-cols-4 gap-3 bg-white p-4 rounded border border-slate-200">
        <input
          type="date"
          value={priorityDate}
          onChange={(e) => setPriorityDate(e.target.value)}
          className="border rounded px-3 py-2 text-sm"
        />
        <input
          value={operatorId}
          onChange={(e) => setOperatorId(e.target.value)}
          placeholder="Filter Operator UUID"
          className="border rounded px-3 py-2 text-sm"
        />
        <input
          value={newOperatorId}
          onChange={(e) => setNewOperatorId(e.target.value)}
          placeholder="Target Operator UUID (for reassign)"
          className="border rounded px-3 py-2 text-sm"
        />
        <input
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          placeholder="Reason (>= 10 chars)"
          className="border rounded px-3 py-2 text-sm"
        />
      </div>

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading daily priorities...</div>
        ) : entries.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No daily priority entries for {priorityDate}.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">Rank</th>
                <th className="px-4 py-3 text-left">Operator</th>
                <th className="px-4 py-3 text-left">Product</th>
                <th className="px-4 py-3 text-left">Operation</th>
                <th className="px-4 py-3 text-left">Target</th>
                <th className="px-4 py-3 text-left">Status</th>
                <th className="px-4 py-3 text-left">Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {entries.map((entry) => (
                <tr key={entry.entryId} className="hover:bg-slate-50">
                  <td className="px-4 py-2 font-semibold">P{entry.priorityRank}</td>
                  <td className="px-4 py-2">
                    {entry.operatorName || entry.operatorId}
                    {entry.assigneeInactive && (
                      <span className="ml-2 px-2 py-0.5 text-xs rounded bg-rose-100 text-rose-700">Inactive</span>
                    )}
                  </td>
                  <td className="px-4 py-2">{entry.productName || entry.scProductId}</td>
                  <td className="px-4 py-2">{entry.operationName || entry.operationId}</td>
                  <td className="px-4 py-2">{entry.completedQuantity ?? 0} / {entry.targetQuantity}</td>
                  <td className="px-4 py-2">{entry.status}</td>
                  <td className="px-4 py-2 flex gap-2">
                    <button
                      onClick={() => void handleReassign(entry.entryId)}
                      className="px-2 py-1 rounded bg-amber-600 text-white text-xs hover:bg-amber-500"
                    >
                      Reassign
                    </button>
                    <button
                      onClick={() => void handleRemove(entry.entryId)}
                      className="px-2 py-1 rounded bg-rose-600 text-white text-xs hover:bg-rose-500"
                    >
                      Remove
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
