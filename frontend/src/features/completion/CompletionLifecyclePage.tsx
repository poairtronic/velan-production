import React, { useCallback, useState } from 'react';
import {
  completionApi,
  DeliveryRecord,
  DispatchRecord,
  PackingRecord,
  PieceWorklistItem,
  ScOverviewResponse,
  SetWorklistRow,
} from './completionApi';

type TabKey = 'overview' | 'worklists' | 'final-qc' | 'packing' | 'dispatch' | 'delivery';

interface Props {
  permissions?: string[];
}

export function CompletionLifecyclePage({ permissions = ['SC_STATUS_VIEW', 'QC_EXECUTE', 'PLANNING_MANAGE'] }: Props): React.JSX.Element {
  const [scId, setScId] = useState('');
  const [activeTab, setActiveTab] = useState<TabKey>('overview');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);

  const [overview, setOverview] = useState<ScOverviewResponse | null>(null);
  const [sets, setSets] = useState<SetWorklistRow[]>([]);
  const [pieces, setPieces] = useState<PieceWorklistItem[]>([]);
  const [blockedFilter, setBlockedFilter] = useState('');
  const [qcNotes, setQcNotes] = useState('');
  const [packingList, setPackingList] = useState<PackingRecord[]>([]);
  const [dispatchList, setDispatchList] = useState<DispatchRecord[]>([]);
  const [deliveryList, setDeliveryList] = useState<DeliveryRecord[]>([]);

  const canView = permissions.includes('SC_STATUS_VIEW');
  const canFinalQc = permissions.includes('QC_EXECUTE');
  const canManage = permissions.includes('PLANNING_MANAGE');

  const loadAll = useCallback(async () => {
    if (!scId.trim() || !canView) return;
    setLoading(true);
    setError(null);
    try {
      const [ov, st, pc, pk, dp, dl] = await Promise.all([
        completionApi.getScOverview(scId.trim()),
        completionApi.getSetWorklist(scId.trim()),
        completionApi.getPieceWorklist(scId.trim(), blockedFilter || undefined),
        completionApi.listPacking(scId.trim()),
        completionApi.listDispatch(scId.trim()),
        completionApi.listDelivery(scId.trim()),
      ]);
      setOverview(ov);
      setSets(st);
      setPieces(pc);
      setPackingList(pk);
      setDispatchList(dp);
      setDeliveryList(dl);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Failed to load SC completion data');
    } finally {
      setLoading(false);
    }
  }, [scId, canView, blockedFilter]);

  const runAction = async (label: string, fn: () => Promise<unknown>) => {
    setLoading(true);
    setError(null);
    setSuccess(null);
    try {
      await fn();
      setSuccess(`${label} succeeded`);
      await loadAll();
    } catch (e) {
      setError(e instanceof Error ? e.message : `${label} failed`);
    } finally {
      setLoading(false);
    }
  };

  if (!canView) {
    return (
      <div className="p-6 text-sm text-rose-700 bg-rose-50 border border-rose-200 rounded-lg">
        You do not have permission (SC_STATUS_VIEW) to view completion & lifecycle data.
      </div>
    );
  }

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900 p-6 space-y-6">
      <header className="flex flex-wrap items-center justify-between gap-4 bg-white border border-slate-200 rounded-xl p-4 shadow-sm">
        <div>
          <h1 className="text-xl font-bold tracking-tight">Velan Production — Completion & Delivery Lifecycle</h1>
          <p className="text-xs text-slate-500">Phase 36: Piece, Set, SC, Final QC, Packing, Dispatch & Delivery</p>
        </div>
        <div className="flex items-center gap-2">
          <input
            value={scId}
            onChange={(e) => setScId(e.target.value)}
            placeholder="Enter SC UUID..."
            className="px-3 py-1.5 text-sm border border-slate-300 rounded-lg w-72 focus:outline-none focus:ring-2 focus:ring-emerald-500"
          />
          <button
            onClick={loadAll}
            disabled={!scId.trim() || loading}
            className="px-4 py-1.5 text-sm font-medium bg-emerald-600 text-white rounded-lg hover:bg-emerald-700 disabled:opacity-50"
          >
            {loading ? 'Loading...' : 'Load SC'}
          </button>
        </div>
      </header>

      {error && <div className="p-3 text-sm text-rose-800 bg-rose-50 border border-rose-200 rounded-lg">{error}</div>}
      {success && <div className="p-3 text-sm text-emerald-800 bg-emerald-50 border border-emerald-200 rounded-lg">{success}</div>}

      <nav className="flex flex-wrap gap-2">
        {(['overview', 'worklists', 'final-qc', 'packing', 'dispatch', 'delivery'] as TabKey[]).map((tab) => (
          <button
            key={tab}
            onClick={() => setActiveTab(tab)}
            className={`px-3 py-1.5 text-sm font-medium rounded-lg border ${
              activeTab === tab
                ? 'bg-slate-900 text-white border-slate-900'
                : 'bg-white text-slate-700 border-slate-200 hover:bg-slate-100'
            }`}
          >
            {tab.toUpperCase()}
          </button>
        ))}
      </nav>

      {activeTab === 'overview' && overview && (
        <section className="space-y-4">
          <div className="grid grid-cols-2 md:grid-cols-5 gap-4">
            <StatCard label="SC Number" value={overview.overview.scNumber} />
            <StatCard label="Lifecycle Stage" value={overview.overview.lifecycleStage} />
            <StatCard label="Total Sets" value={String(overview.overview.totalSets)} />
            <StatCard label="Completed Sets" value={String(overview.overview.completedSets)} />
            <StatCard label="Pending Sets" value={String(overview.overview.pendingSets)} />
          </div>
          <div className="bg-white border border-slate-200 rounded-xl p-4">
            <h2 className="text-sm font-semibold mb-3">Product-wise Breakdown</h2>
            <table className="w-full text-sm text-left">
              <thead className="text-xs text-slate-500 border-b">
                <tr>
                  <th className="py-2">Product</th>
                  <th className="py-2">Ordered</th>
                  <th className="py-2">Completed</th>
                  <th className="py-2">Pending</th>
                </tr>
              </thead>
              <tbody>
                {overview.products.map((p) => (
                  <tr key={p.scProductId} className="border-b last:border-0">
                    <td className="py-2 font-medium">{p.productName}</td>
                    <td className="py-2">{p.orderedQty}</td>
                    <td className="py-2 text-emerald-700">{p.completedPieces}</td>
                    <td className="py-2 text-amber-700">{p.pendingPieces}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      )}

      {activeTab === 'worklists' && (
        <section className="space-y-4">
          <div className="bg-white border border-slate-200 rounded-xl p-4">
            <h2 className="text-sm font-semibold mb-3">Set Worklist ({sets.length})</h2>
            <table className="w-full text-sm text-left">
              <thead className="text-xs text-slate-500 border-b">
                <tr>
                  <th className="py-2">Code</th>
                  <th className="py-2">Name</th>
                  <th className="py-2">Ordered</th>
                  <th className="py-2">Completed</th>
                  <th className="py-2">Pending</th>
                  <th className="py-2">Status</th>
                </tr>
              </thead>
              <tbody>
                {sets.map((s) => (
                  <tr key={s.setDefinitionId} className="border-b last:border-0">
                    <td className="py-2 font-mono">{s.setCode}</td>
                    <td className="py-2">{s.setName}</td>
                    <td className="py-2">{s.orderedSetQty}</td>
                    <td className="py-2">{s.completedSetQty}</td>
                    <td className="py-2">{s.pendingSetQty}</td>
                    <td className="py-2">{s.complete ? 'COMPLETE' : 'INCOMPLETE'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          <div className="bg-white border border-slate-200 rounded-xl p-4 space-y-3">
            <div className="flex items-center justify-between">
              <h2 className="text-sm font-semibold">Piece Worklist ({pieces.length})</h2>
              <select
                value={blockedFilter}
                onChange={(e) => setBlockedFilter(e.target.value)}
                className="px-2 py-1 text-xs border border-slate-300 rounded"
              >
                <option value="">All Blocked Reasons</option>
                <option value="PENDING_OPERATIONS">PENDING_OPERATIONS</option>
                <option value="OPEN_QC_EXCEPTIONS">OPEN_QC_EXCEPTIONS</option>
                <option value="OPEN_VENDOR_PROCESSING">OPEN_VENDOR_PROCESSING</option>
                <option value="INELIGIBLE_STATUS">INELIGIBLE_STATUS</option>
              </select>
            </div>
            <table className="w-full text-sm text-left">
              <thead className="text-xs text-slate-500 border-b">
                <tr>
                  <th className="py-2">Serial</th>
                  <th className="py-2">Product</th>
                  <th className="py-2">Status</th>
                  <th className="py-2">Ops</th>
                  <th className="py-2">Blocked Reason</th>
                </tr>
              </thead>
              <tbody>
                {pieces.map((p) => (
                  <tr key={p.pieceId} className="border-b last:border-0">
                    <td className="py-2 font-mono">{p.serialNumber}</td>
                    <td className="py-2">{p.productName}</td>
                    <td className="py-2">{p.status}</td>
                    <td className="py-2">{p.acceptedTerminalOps}/{p.totalRequiredOps}</td>
                    <td className="py-2 text-xs font-medium">{p.blockedReason}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </section>
      )}

      {activeTab === 'final-qc' && (
        <section className="bg-white border border-slate-200 rounded-xl p-4 space-y-3 max-w-xl">
          <h2 className="text-sm font-semibold">SC Final QC Gate</h2>
          <textarea
            value={qcNotes}
            onChange={(e) => setQcNotes(e.target.value)}
            placeholder="Inspection notes..."
            className="w-full p-2 text-sm border border-slate-300 rounded-lg"
            rows={3}
          />
          <div className="flex gap-2">
            <button
              disabled={!canFinalQc || !scId.trim() || loading}
              onClick={() => runAction('Final QC Pass', () => completionApi.submitFinalQc(scId.trim(), 'PASSED', qcNotes))}
              className="px-4 py-1.5 text-sm font-medium bg-emerald-600 text-white rounded-lg disabled:opacity-50"
            >
              Approve (PASSED)
            </button>
            <button
              disabled={!canFinalQc || !scId.trim() || loading}
              onClick={() => runAction('Final QC Fail', () => completionApi.submitFinalQc(scId.trim(), 'FAILED', qcNotes))}
              className="px-4 py-1.5 text-sm font-medium bg-rose-600 text-white rounded-lg disabled:opacity-50"
            >
              Reject (FAILED)
            </button>
          </div>
        </section>
      )}

      {activeTab === 'packing' && (
        <RecordListSection
          title="Packing Records"
          rows={packingList.map((r) => ({ id: r.id, number: r.packingNumber, status: r.status }))}
          canManage={canManage}
          onConfirm={(id) => runAction('Confirm Packing', () => completionApi.confirmPacking(id))}
        />
      )}

      {activeTab === 'dispatch' && (
        <RecordListSection
          title="Dispatch Records"
          rows={dispatchList.map((r) => ({ id: r.id, number: r.dispatchNumber, status: r.status }))}
          canManage={canManage}
          onConfirm={(id) => runAction('Confirm Dispatch', () => completionApi.confirmDispatch(id))}
        />
      )}

      {activeTab === 'delivery' && (
        <RecordListSection
          title="Delivery Records"
          rows={deliveryList.map((r) => ({ id: r.id, number: r.deliveryNumber, status: r.status }))}
          canManage={canManage}
          onConfirm={(id) => runAction('Confirm Delivery', () => completionApi.confirmDelivery(id))}
          onCancel={(id) => runAction('Cancel Delivery', () => completionApi.cancelDelivery(id))}
        />
      )}
    </div>
  );
}

function StatCard({ label, value }: { label: string; value: string }) {
  return (
    <div className="bg-white border border-slate-200 rounded-xl p-3">
      <div className="text-xs text-slate-500">{label}</div>
      <div className="text-base font-bold mt-1">{value}</div>
    </div>
  );
}

function RecordListSection({
  title,
  rows,
  canManage,
  onConfirm,
  onCancel,
}: {
  title: string;
  rows: { id: string; number: string; status: string }[];
  canManage: boolean;
  onConfirm: (id: string) => void;
  onCancel?: (id: string) => void;
}) {
  return (
    <section className="bg-white border border-slate-200 rounded-xl p-4">
      <h2 className="text-sm font-semibold mb-3">{title} ({rows.length})</h2>
      <table className="w-full text-sm text-left">
        <thead className="text-xs text-slate-500 border-b">
          <tr>
            <th className="py-2">Number</th>
            <th className="py-2">Status</th>
            <th className="py-2">Actions</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => (
            <tr key={r.id} className="border-b last:border-0">
              <td className="py-2 font-mono">{r.number}</td>
              <td className="py-2">{r.status}</td>
              <td className="py-2 flex gap-2">
                {r.status === 'DRAFT' && (
                  <button
                    disabled={!canManage}
                    onClick={() => onConfirm(r.id)}
                    className="px-2.5 py-1 text-xs font-medium bg-emerald-600 text-white rounded disabled:opacity-50"
                  >
                    Confirm
                  </button>
                )}
                {r.status === 'DRAFT' && onCancel && (
                  <button
                    disabled={!canManage}
                    onClick={() => onCancel(r.id)}
                    className="px-2.5 py-1 text-xs font-medium bg-slate-200 text-slate-800 rounded disabled:opacity-50"
                  >
                    Cancel
                  </button>
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  );
}
