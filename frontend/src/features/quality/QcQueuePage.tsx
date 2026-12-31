import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '@/features/iam/AuthContext';
import { EligibleQcUser, QcSummaryItem, qualityApi } from '@/lib/api/types/quality';

export function QcQueuePage() {
  const navigate = useNavigate();
  const { user } = useAuth();
  const canAssign = Boolean(
    user?.permissions?.includes('PLANNING_MANAGE') || user?.roles?.includes('ADMIN'),
  );

  const [date, setDate] = useState('');
  const [items, setItems] = useState<QcSummaryItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const [assignTarget, setAssignTarget] = useState<QcSummaryItem | null>(null);
  const [eligibleUsers, setEligibleUsers] = useState<EligibleQcUser[]>([]);
  const [selectedUserId, setSelectedUserId] = useState('');
  const [loadingUsers, setLoadingUsers] = useState(false);
  const [assigning, setAssigning] = useState(false);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await qualityApi.getQcSummary(date || undefined);
      setItems(res.items || []);
      window.dispatchEvent(new Event('velan:qc-queue-updated'));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load QC queue');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, [date]);

  const openAssignModal = async (item: QcSummaryItem) => {
    setAssignTarget(item);
    setSelectedUserId(item.assignedUserId ?? '');
    setEligibleUsers([]);
    setLoadingUsers(true);
    setError(null);
    try {
      const res = await qualityApi.getEligibleQcUsers(item.sectionId);
      setEligibleUsers(res.users || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load QC users for section');
    } finally {
      setLoadingUsers(false);
    }
  };

  const handleAssignSubmit = async (assigneeUserId: string | null) => {
    if (!assignTarget) return;
    setAssigning(true);
    setError(null);
    setMessage(null);
    try {
      const res = await qualityApi.assignQcOperations({
        scProductId: assignTarget.scProductId,
        snapshotStepId: assignTarget.snapshotStepId,
        assigneeUserId,
      });
      setMessage(
        assigneeUserId
          ? `Assigned ${res.assignedCount} piece(s) for ${assignTarget.scNumber} / ${assignTarget.operationName}. Other QC users in this section can still check them.`
          : `Cleared assignment for ${res.assignedCount} piece(s) in ${assignTarget.scNumber} / ${assignTarget.operationName}.`,
      );
      setAssignTarget(null);
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to assign QC work');
    } finally {
      setAssigning(false);
    }
  };

  const totalPending = items.reduce(
    (sum, item) => sum + (item.qcPendingCount || 0) + (item.qcInProgressCount || 0),
    0,
  );

  return (
    <div className="p-6 space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <div className="flex items-center gap-2">
            <h1 className="text-2xl font-semibold text-slate-900">QC Queue</h1>
            {totalPending > 0 && (
              <span className="px-2.5 py-0.5 rounded-full bg-rose-600 text-white text-xs font-bold">
                {totalPending} pending
              </span>
            )}
          </div>
          <p className="text-sm text-slate-500">
            In-house and vendor operations awaiting QC inspection. Any QC user in the section can check them.
          </p>
        </div>
        <div className="flex items-center gap-2">
          <input
            type="date"
            value={date}
            onChange={(e) => setDate(e.target.value)}
            title="Filter by SC date (leave empty to show all pending)"
            className="border rounded px-3 py-2 text-sm"
          />
          {date && (
            <button
              type="button"
              onClick={() => setDate('')}
              className="px-3 py-2 rounded border border-slate-300 text-slate-700 text-sm hover:bg-slate-50"
            >
              Show All
            </button>
          )}
          <button
            type="button"
            onClick={() => void load()}
            className="px-4 py-2 rounded bg-slate-800 text-white text-sm hover:bg-slate-700"
          >
            Refresh
          </button>
        </div>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading QC queue...</div>
        ) : items.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">
            {date ? `No operations pending QC for ${date}.` : 'No operations pending QC.'}
          </div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">SC</th>
                <th className="px-4 py-3 text-left">Product</th>
                <th className="px-4 py-3 text-left">Operation</th>
                <th className="px-4 py-3 text-left">Section</th>
                <th className="px-4 py-3 text-left">Kind</th>
                <th className="px-4 py-3 text-left">Pending / In Progress</th>
                <th className="px-4 py-3 text-left">Assigned To</th>
                <th className="px-4 py-3 text-left">Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {items.map((item) => {
                const isInHouseOrQc = item.operationKind !== 'VENDOR';
                const isMixed = item.operationKind === 'MIXED';
                const assignedToMe = (item.assignedToMeCount ?? 0) > 0;
                return (
                  <tr
                    key={`${item.scProductId}-${item.snapshotStepId}`}
                    className={assignedToMe ? 'bg-indigo-50/40 hover:bg-indigo-50' : 'hover:bg-slate-50'}
                  >
                    <td className="px-4 py-2 font-mono">{item.scNumber}</td>
                    <td className="px-4 py-2">{item.productName}</td>
                    <td className="px-4 py-2 font-medium">{item.operationName}</td>
                    <td className="px-4 py-2 text-xs text-slate-600">{item.sectionCode}</td>
                    <td className="px-4 py-2 text-xs">
                      {isMixed ? (
                        <span className="px-2 py-0.5 rounded-full bg-amber-100 text-amber-800 font-semibold">MIXED</span>
                      ) : (
                        item.operationKind
                      )}
                    </td>
                    <td className="px-4 py-2">
                      <span className="font-semibold">{item.qcPendingCount}</span> / {item.qcInProgressCount}
                    </td>
                    <td className="px-4 py-2">
                      {assignedToMe ? (
                        <span className="px-2 py-0.5 rounded-full bg-indigo-100 text-indigo-800 text-xs font-semibold">
                          Assigned to me
                        </span>
                      ) : item.assignedUserName ? (
                        <span className="text-xs font-medium text-slate-700">{item.assignedUserName}</span>
                      ) : (
                        <span className="text-xs text-slate-400">Unassigned (section pool)</span>
                      )}
                    </td>
                    <td className="px-4 py-2">
                      <div className="flex items-center gap-2">
                        <button
                          type="button"
                          onClick={() =>
                            navigate(
                              `/quality/qc-queue/operation?scProductId=${item.scProductId}&snapshotStepId=${item.snapshotStepId}`,
                            )
                          }
                          className="px-3 py-1 rounded bg-indigo-600 text-white text-xs font-semibold hover:bg-indigo-500"
                        >
                          {isMixed ? 'Inspect (Mixed)' : isInHouseOrQc ? 'Inspect' : 'Inspect (Vendor)'}
                        </button>
                        {canAssign && isInHouseOrQc && (
                          <button
                            type="button"
                            onClick={() => void openAssignModal(item)}
                            className="px-3 py-1 rounded border border-slate-300 bg-white text-slate-700 text-xs font-semibold hover:bg-slate-50"
                          >
                            {item.assignedUserName ? 'Change' : 'Assign'}
                          </button>
                        )}
                      </div>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </div>

      {assignTarget && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4">
          <div className="bg-white rounded-lg shadow-xl max-w-md w-full p-6 space-y-4">
            <div>
              <h2 className="text-lg font-semibold text-slate-900">Assign QC Work</h2>
              <p className="text-xs text-slate-600 mt-1">
                {assignTarget.scNumber} · {assignTarget.productName} · {assignTarget.operationName} ({assignTarget.sectionCode})
              </p>
              <p className="text-xs text-slate-500 mt-1">
                Assigns all QC-pending pieces for this SC + product + operation. Other QC users in this section can still check them.
              </p>
            </div>

            {loadingUsers ? (
              <div className="text-sm text-slate-500">Loading active QC users...</div>
            ) : eligibleUsers.length === 0 ? (
              <div className="p-3 rounded bg-amber-50 border border-amber-200 text-amber-800 text-xs">
                No active QC users are assigned to section {assignTarget.sectionCode}.
              </div>
            ) : (
              <div>
                <label className="block text-xs font-semibold text-slate-700 mb-1">QC User</label>
                <select
                  value={selectedUserId}
                  onChange={(e) => setSelectedUserId(e.target.value)}
                  className="w-full border border-slate-300 rounded px-3 py-2 text-sm bg-white"
                >
                  <option value="">-- Select QC user --</option>
                  {eligibleUsers.map((u) => (
                    <option key={u.id} value={u.id}>
                      {u.name} {u.employeeId ? `(${u.employeeId})` : ''}
                    </option>
                  ))}
                </select>
              </div>
            )}

            <div className="flex items-center justify-between pt-2 border-t">
              <div>
                {(assignTarget.assignedPieceCount ?? 0) > 0 && (
                  <button
                    type="button"
                    disabled={assigning}
                    onClick={() => void handleAssignSubmit(null)}
                    className="px-3 py-2 rounded border border-rose-300 text-rose-700 text-xs font-semibold hover:bg-rose-50 disabled:opacity-50"
                  >
                    Clear Assignment
                  </button>
                )}
              </div>
              <div className="flex gap-2">
                <button
                  type="button"
                  disabled={assigning}
                  onClick={() => setAssignTarget(null)}
                  className="px-4 py-2 rounded border text-sm text-slate-700 hover:bg-slate-50"
                >
                  Cancel
                </button>
                <button
                  type="button"
                  disabled={assigning || !selectedUserId}
                  onClick={() => void handleAssignSubmit(selectedUserId)}
                  className="px-4 py-2 rounded bg-indigo-600 text-white text-sm font-semibold hover:bg-indigo-500 disabled:opacity-50"
                >
                  {assigning ? 'Saving...' : 'Assign All Pending'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
