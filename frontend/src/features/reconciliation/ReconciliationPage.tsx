import { useEffect, useMemo, useState } from 'react';
import { useAuth } from '@/features/iam/AuthContext';
import {
  reconciliationApi,
  ReconciliationDashboardCounts,
  ReconciliationResolutionCategory,
  ReconciliationRunItem,
  ReconciliationRunSummary,
  RESOLUTION_CATEGORY_LABELS,
} from '@/lib/api/types/reconciliation';

function formatDateTime(value?: string | null): string {
  if (!value) return '-';
  const d = new Date(value);
  return Number.isNaN(d.getTime()) ? value : d.toLocaleString();
}

function severityBadge(severity: string): string {
  switch (severity) {
    case 'HIGH':
      return 'bg-rose-100 text-rose-800 border-rose-200';
    case 'MEDIUM':
      return 'bg-amber-100 text-amber-800 border-amber-200';
    default:
      return 'bg-slate-100 text-slate-700 border-slate-200';
  }
}

function ackBadge(status: string): string {
  switch (status) {
    case 'ACKNOWLEDGED':
      return 'bg-emerald-100 text-emerald-800 border-emerald-200';
    case 'REOPENED':
      return 'bg-orange-100 text-orange-800 border-orange-200';
    default:
      return 'bg-slate-100 text-slate-700 border-slate-200';
  }
}

export function ReconciliationPage() {
  const { user } = useAuth();
  const canManage = useMemo(() => {
    const roles = user?.roles || [];
    const perms = user?.permissions || [];
    return (
      perms.includes('RECONCILIATION_MANAGE') ||
      roles.includes('ADMIN') ||
      roles.includes('PM')
    );
  }, [user]);

  const [runs, setRuns] = useState<ReconciliationRunSummary[]>([]);
  const [counts, setCounts] = useState<ReconciliationDashboardCounts>({ high: 0, medium: 0, low: 0 });
  const [selectedRunId, setSelectedRunId] = useState<string | null>(null);
  const [items, setItems] = useState<ReconciliationRunItem[]>([]);
  const [itemsTotal, setItemsTotal] = useState(0);

  const [severityFilter, setSeverityFilter] = useState('');
  const [ackFilter, setAckFilter] = useState('');
  const [searchFilter, setSearchFilter] = useState('');
  const [typeFilter, setTypeFilter] = useState('');

  const [loadingRuns, setLoadingRuns] = useState(true);
  const [loadingItems, setLoadingItems] = useState(false);
  const [runningDemand, setRunningDemand] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  // Detail Drawer
  const [detailItem, setDetailItem] = useState<ReconciliationRunItem | null>(null);

  // Guided Acknowledge Modal
  const [ackItem, setAckItem] = useState<ReconciliationRunItem | null>(null);
  const [ackCategory, setAckCategory] = useState<ReconciliationResolutionCategory>('UNDER_INVESTIGATION');
  const [ackNote, setAckNote] = useState('');
  const [ackRefId, setAckRefId] = useState('');
  const [submittingAck, setSubmittingAck] = useState(false);

  const loadRunsAndCounts = async (preferredRunId?: string | null) => {
    setLoadingRuns(true);
    setError(null);
    try {
      const [runsRes, countsRes] = await Promise.all([
        reconciliationApi.listRuns(0, 15),
        reconciliationApi.dashboardCounts(),
      ]);
      const runList = runsRes.items || runsRes.content || [];
      setRuns(runList);
      setCounts(countsRes || { high: 0, medium: 0, low: 0 });

      const targetId =
        preferredRunId && runList.some((r) => r.id === preferredRunId)
          ? preferredRunId
          : selectedRunId && runList.some((r) => r.id === selectedRunId)
            ? selectedRunId
            : runList.find((r) => r.status === 'COMPLETED')?.id || runList[0]?.id || null;
      setSelectedRunId(targetId);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load reconciliation runs');
    } finally {
      setLoadingRuns(false);
    }
  };

  const loadItems = async (runId: string) => {
    setLoadingItems(true);
    setError(null);
    try {
      const res = await reconciliationApi.listRunItems(runId, {
        severity: severityFilter || undefined,
        ackStatus: ackFilter || undefined,
        mismatchType: typeFilter || undefined,
        search: searchFilter.trim() || undefined,
        page: 0,
        size: 100,
      });
      setItems(res.items || res.content || []);
      setItemsTotal(res.totalElements || 0);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load reconciliation items');
    } finally {
      setLoadingItems(false);
    }
  };

  useEffect(() => {
    void loadRunsAndCounts();
  }, []);

  useEffect(() => {
    if (selectedRunId) {
      void loadItems(selectedRunId);
    } else {
      setItems([]);
      setItemsTotal(0);
    }
  }, [selectedRunId, severityFilter, ackFilter, typeFilter]);

  const handleRunOnDemand = async () => {
    if (!canManage) return;
    setRunningDemand(true);
    setError(null);
    setMessage(null);
    try {
      const res = await reconciliationApi.startRun();
      setMessage(`Completed reconciliation run ${res.runId.slice(0, 8)}…`);
      await loadRunsAndCounts(res.runId);
      await loadItems(res.runId);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to start reconciliation run');
    } finally {
      setRunningDemand(false);
    }
  };

  const openAckModal = (item: ReconciliationRunItem) => {
    setAckItem(item);
    const existingCat = item.resolutionCategory as ReconciliationResolutionCategory | undefined;
    setAckCategory(
      existingCat && existingCat in RESOLUTION_CATEGORY_LABELS ? existingCat : 'UNDER_INVESTIGATION',
    );
    setAckNote(item.ackNote || '');
    setAckRefId(item.linkedReferenceId || '');
    setError(null);
  };

  const handleSubmitAck = async () => {
    if (!ackItem) return;
    const trimmedNote = ackNote.trim();
    if (trimmedNote.length < 10) {
      setError('Acknowledgement note must be at least 10 characters.');
      return;
    }
    if (ackRefId.trim().length > 100) {
      setError('Linked reference ID must be at most 100 characters.');
      return;
    }
    setSubmittingAck(true);
    setError(null);
    setMessage(null);
    try {
      await reconciliationApi.acknowledgeItem(ackItem.fingerprint, {
        resolutionCategory: ackCategory,
        note: trimmedNote,
        ...(ackRefId.trim() ? { linkedReferenceId: ackRefId.trim() } : {}),
      });
      setMessage(
        `Acknowledged mismatch on ${ackItem.entityRef} as ${RESOLUTION_CATEGORY_LABELS[ackCategory]}.`,
      );
      setAckItem(null);
      if (selectedRunId) {
        await Promise.all([loadItems(selectedRunId), loadRunsAndCounts(selectedRunId)]);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Acknowledge failed');
    } finally {
      setSubmittingAck(false);
    }
  };

  const distinctTypes = useMemo(
    () => Array.from(new Set(items.map((i) => i.mismatchType))).sort(),
    [items],
  );

  const selectedRun = runs.find((r) => r.id === selectedRunId) || null;
  const reopenedCount = useMemo(
    () => items.filter((i) => i.ackStatus === 'REOPENED').length,
    [items],
  );
  const newHighCount = useMemo(
    () => items.filter((i) => i.isNewHigh).length,
    [items],
  );

  const prettyDetailJson = (raw: string): string => {
    try {
      return JSON.stringify(JSON.parse(raw), null, 2);
    } catch {
      return raw || '{}';
    }
  };

  return (
    <div className="p-6 space-y-6">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Reconciliation</h1>
          <p className="text-sm text-slate-500">
            Read-only mismatch workbench across SC, Vendor DC, and ECR checks.
            {!canManage && ' Viewing in read-only mode (Management).'}
          </p>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => {
              void loadRunsAndCounts(selectedRunId);
              if (selectedRunId) void loadItems(selectedRunId);
            }}
            className="px-3.5 py-2 rounded border border-slate-300 bg-white text-slate-700 text-sm hover:bg-slate-50"
          >
            Refresh
          </button>
          {canManage && (
            <button
              type="button"
              disabled={runningDemand}
              onClick={() => void handleRunOnDemand()}
              className="px-4 py-2 rounded bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
            >
              {runningDemand ? 'Running…' : 'Run On Demand'}
            </button>
          )}
        </div>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      {/* KPI Strip */}
      <div className="grid grid-cols-2 md:grid-cols-5 gap-3">
        <div className="bg-white rounded border border-rose-200 p-4">
          <div className="text-xs font-medium text-rose-700 uppercase">Unack High</div>
          <div className="text-2xl font-semibold text-rose-900 mt-1">{counts.high}</div>
        </div>
        <div className="bg-white rounded border border-amber-200 p-4">
          <div className="text-xs font-medium text-amber-700 uppercase">Unack Medium</div>
          <div className="text-2xl font-semibold text-amber-900 mt-1">{counts.medium}</div>
        </div>
        <div className="bg-white rounded border border-slate-200 p-4">
          <div className="text-xs font-medium text-slate-600 uppercase">Unack Low</div>
          <div className="text-2xl font-semibold text-slate-900 mt-1">{counts.low}</div>
        </div>
        <div className="bg-white rounded border border-orange-200 p-4">
          <div className="text-xs font-medium text-orange-700 uppercase">Reopened (Run)</div>
          <div className="text-2xl font-semibold text-orange-900 mt-1">{reopenedCount}</div>
        </div>
        <div className="bg-white rounded border border-indigo-200 p-4">
          <div className="text-xs font-medium text-indigo-700 uppercase">New High (Run)</div>
          <div className="text-2xl font-semibold text-indigo-900 mt-1">{newHighCount}</div>
        </div>
      </div>

      {/* Run History */}
      <div className="bg-white rounded border border-slate-200 overflow-hidden">
        <div className="px-4 py-3 border-b border-slate-200 flex items-center justify-between">
          <h2 className="text-sm font-semibold text-slate-900">Run History</h2>
          <span className="text-xs text-slate-500">Click any run to inspect its mismatch items</span>
        </div>
        <div className="overflow-x-auto max-h-64">
          {loadingRuns ? (
            <div className="p-6 text-sm text-slate-500">Loading runs...</div>
          ) : runs.length === 0 ? (
            <div className="p-6 text-sm text-slate-500">No reconciliation runs found.</div>
          ) : (
            <table className="min-w-full divide-y divide-slate-200 text-sm">
              <thead className="bg-slate-50 sticky top-0">
                <tr>
                  <th className="px-4 py-2 text-left text-xs font-medium text-slate-600">Run ID</th>
                  <th className="px-4 py-2 text-left text-xs font-medium text-slate-600">Trigger</th>
                  <th className="px-4 py-2 text-left text-xs font-medium text-slate-600">Status</th>
                  <th className="px-4 py-2 text-left text-xs font-medium text-slate-600">Started</th>
                  <th className="px-4 py-2 text-right text-xs font-medium text-slate-600">Total</th>
                  <th className="px-4 py-2 text-right text-xs font-medium text-slate-600">H / M / L</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200">
                {runs.map((r) => {
                  const isSelected = r.id === selectedRunId;
                  return (
                    <tr
                      key={r.id}
                      onClick={() => setSelectedRunId(r.id)}
                      className={`cursor-pointer ${isSelected ? 'bg-indigo-50' : 'hover:bg-slate-50'}`}
                    >
                      <td className="px-4 py-2 font-mono text-xs">{r.id.slice(0, 8)}…</td>
                      <td className="px-4 py-2 text-xs">{r.triggerType}</td>
                      <td className="px-4 py-2 text-xs">
                        <span className="px-2 py-0.5 rounded border text-[11px] font-medium bg-slate-50 border-slate-200">
                          {r.status}
                        </span>
                      </td>
                      <td className="px-4 py-2 text-xs text-slate-600">{formatDateTime(r.startedAt)}</td>
                      <td className="px-4 py-2 text-right text-xs font-medium">{r.totalItems}</td>
                      <td className="px-4 py-2 text-right text-xs font-mono">
                        <span className="text-rose-700">{r.highCount}</span> /{' '}
                        <span className="text-amber-700">{r.mediumCount}</span> /{' '}
                        <span className="text-slate-600">{r.lowCount}</span>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          )}
        </div>
      </div>

      {/* Mismatch Items Workbench */}
      <div className="bg-white rounded border border-slate-200 overflow-hidden">
        <div className="px-4 py-3 border-b border-slate-200 flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 className="text-sm font-semibold text-slate-900">
              Mismatch Items {selectedRun ? `— Run ${selectedRun.id.slice(0, 8)}…` : ''}
            </h2>
            <p className="text-xs text-slate-500">
              Showing {items.length} of {itemsTotal} item(s).
            </p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <select
              value={severityFilter}
              onChange={(e) => setSeverityFilter(e.target.value)}
              className="border rounded px-2.5 py-1.5 text-xs"
            >
              <option value="">All Severities</option>
              <option value="HIGH">HIGH</option>
              <option value="MEDIUM">MEDIUM</option>
              <option value="LOW">LOW</option>
            </select>
            <select
              value={ackFilter}
              onChange={(e) => setAckFilter(e.target.value)}
              className="border rounded px-2.5 py-1.5 text-xs"
            >
              <option value="">All Ack Statuses</option>
              <option value="UNACKNOWLEDGED">Unacknowledged</option>
              <option value="ACKNOWLEDGED">Acknowledged</option>
              <option value="REOPENED">Reopened</option>
            </select>
            <select
              value={typeFilter}
              onChange={(e) => setTypeFilter(e.target.value)}
              className="border rounded px-2.5 py-1.5 text-xs"
            >
              <option value="">All Types</option>
              {distinctTypes.map((t) => (
                <option key={t} value={t}>
                  {t}
                </option>
              ))}
            </select>
            <input
              value={searchFilter}
              onChange={(e) => setSearchFilter(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && selectedRunId) void loadItems(selectedRunId);
              }}
              placeholder="Search entity / summary"
              className="border rounded px-2.5 py-1.5 text-xs w-48"
            />
            <button
              type="button"
              onClick={() => selectedRunId && void loadItems(selectedRunId)}
              className="px-2.5 py-1.5 rounded bg-slate-800 text-white text-xs"
            >
              Apply
            </button>
          </div>
        </div>

        <div className="overflow-x-auto">
          {loadingItems ? (
            <div className="p-6 text-sm text-slate-500">Loading mismatch items...</div>
          ) : !selectedRunId ? (
            <div className="p-6 text-sm text-slate-500">Select a run above to inspect mismatch items.</div>
          ) : items.length === 0 ? (
            <div className="p-6 text-sm text-slate-500">No mismatch items match the current filters.</div>
          ) : (
            <table className="min-w-full divide-y divide-slate-200 text-sm">
              <thead className="bg-slate-50">
                <tr>
                  <th className="px-4 py-2.5 text-left text-xs font-medium text-slate-600">Severity</th>
                  <th className="px-4 py-2.5 text-left text-xs font-medium text-slate-600">Type</th>
                  <th className="px-4 py-2.5 text-left text-xs font-medium text-slate-600">Entity Ref</th>
                  <th className="px-4 py-2.5 text-left text-xs font-medium text-slate-600">Summary</th>
                  <th className="px-4 py-2.5 text-left text-xs font-medium text-slate-600">Ack Status</th>
                  <th className="px-4 py-2.5 text-right text-xs font-medium text-slate-600">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200">
                {items.map((item) => (
                  <tr key={item.id} className="hover:bg-slate-50">
                    <td className="px-4 py-2.5 whitespace-nowrap">
                      <span className={`px-2 py-0.5 rounded border text-xs font-medium ${severityBadge(item.severity)}`}>
                        {item.severity}
                      </span>
                      {item.isNewHigh && (
                        <span className="ml-1.5 px-1.5 py-0.5 rounded bg-rose-600 text-white text-[10px] font-semibold">
                          NEW
                        </span>
                      )}
                    </td>
                    <td className="px-4 py-2.5 font-mono text-xs text-slate-700">{item.mismatchType}</td>
                    <td className="px-4 py-2.5 font-mono text-xs text-slate-900">{item.entityRef}</td>
                    <td className="px-4 py-2.5 text-xs text-slate-700 max-w-md">{item.summary}</td>
                    <td className="px-4 py-2.5 whitespace-nowrap">
                      <span className={`px-2 py-0.5 rounded border text-xs font-medium ${ackBadge(item.ackStatus)}`}>
                        {item.ackStatus}
                      </span>
                      {item.resolutionCategory && item.ackStatus === 'ACKNOWLEDGED' && (
                        <div className="text-[11px] text-slate-500 mt-0.5">
                          {RESOLUTION_CATEGORY_LABELS[item.resolutionCategory as ReconciliationResolutionCategory] ||
                            item.resolutionCategory}
                        </div>
                      )}
                    </td>
                    <td className="px-4 py-2.5 whitespace-nowrap text-right space-x-2">
                      <button
                        type="button"
                        onClick={() => setDetailItem(item)}
                        className="px-2.5 py-1 rounded border border-slate-300 text-xs text-slate-700 hover:bg-slate-100"
                      >
                        Detail
                      </button>
                      {canManage && (
                        <button
                          type="button"
                          onClick={() => openAckModal(item)}
                          className="px-2.5 py-1 rounded bg-slate-800 text-white text-xs hover:bg-slate-700"
                        >
                          {item.ackStatus === 'ACKNOWLEDGED' ? 'Update Ack' : 'Acknowledge'}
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

      {/* Detail Drawer / Modal */}
      {detailItem && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4">
          <div className="bg-white rounded-lg shadow-xl w-full max-w-2xl max-h-[85vh] overflow-y-auto p-6 space-y-4">
            <div className="flex items-start justify-between">
              <div>
                <h3 className="text-lg font-semibold text-slate-900">Mismatch Detail</h3>
                <p className="text-xs font-mono text-slate-500 mt-0.5">{detailItem.fingerprint}</p>
              </div>
              <button
                type="button"
                onClick={() => setDetailItem(null)}
                className="text-slate-500 hover:text-slate-800 text-sm"
              >
                Close
              </button>
            </div>
            <div className="grid grid-cols-2 gap-3 text-sm">
              <div>
                <div className="text-xs text-slate-500">Entity Reference</div>
                <div className="font-mono">{detailItem.entityRef}</div>
              </div>
              <div>
                <div className="text-xs text-slate-500">Mismatch Type</div>
                <div className="font-mono">{detailItem.mismatchType}</div>
              </div>
              <div>
                <div className="text-xs text-slate-500">Severity</div>
                <div>{detailItem.severity}</div>
              </div>
              <div>
                <div className="text-xs text-slate-500">Ack Status</div>
                <div>{detailItem.ackStatus}</div>
              </div>
            </div>
            <div className="text-sm">
              <div className="text-xs text-slate-500 mb-1">Summary</div>
              <div className="p-2.5 rounded bg-slate-50 border border-slate-200">{detailItem.summary}</div>
            </div>
            {detailItem.ackNote && (
              <div className="text-sm space-y-1">
                <div className="text-xs text-slate-500">Acknowledgement Note</div>
                <div className="p-2.5 rounded bg-emerald-50 border border-emerald-200">
                  <div className="font-medium text-emerald-900 text-xs mb-1">
                    {detailItem.resolutionCategory}
                    {detailItem.linkedReferenceId ? ` • Ref: ${detailItem.linkedReferenceId}` : ''}
                  </div>
                  <div>{detailItem.ackNote}</div>
                  <div className="text-[11px] text-emerald-700 mt-1">
                    By {detailItem.acknowledgedByName || detailItem.acknowledgedBy || 'Unknown'} on{' '}
                    {formatDateTime(detailItem.acknowledgedAt)}
                  </div>
                </div>
              </div>
            )}
            <div>
              <div className="text-xs text-slate-500 mb-1">Raw Evidence (JSON)</div>
              <pre className="p-3 rounded bg-slate-900 text-slate-100 text-xs overflow-x-auto max-h-60">
                {prettyDetailJson(detailItem.detailJson)}
              </pre>
            </div>
          </div>
        </div>
      )}

      {/* Guided Acknowledge Modal */}
      {ackItem && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4">
          <div className="bg-white rounded-lg shadow-xl w-full max-w-lg p-6 space-y-4">
            <div>
              <h3 className="text-lg font-semibold text-slate-900">Acknowledge Mismatch</h3>
              <p className="text-xs text-slate-500 mt-0.5">
                {ackItem.mismatchType} • <span className="font-mono">{ackItem.entityRef}</span>
              </p>
            </div>
            <div className="space-y-3">
              <div>
                <label className="block text-xs font-medium text-slate-700 mb-1">
                  Resolution Category <span className="text-rose-600">*</span>
                </label>
                <select
                  value={ackCategory}
                  onChange={(e) => setAckCategory(e.target.value as ReconciliationResolutionCategory)}
                  className="w-full border rounded px-3 py-2 text-sm"
                >
                  {(Object.keys(RESOLUTION_CATEGORY_LABELS) as ReconciliationResolutionCategory[]).map((key) => (
                    <option key={key} value={key}>
                      {RESOLUTION_CATEGORY_LABELS[key]}
                    </option>
                  ))}
                </select>
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-700 mb-1">
                  Acknowledgement Note (min 10 chars) <span className="text-rose-600">*</span>
                </label>
                <textarea
                  rows={3}
                  value={ackNote}
                  onChange={(e) => setAckNote(e.target.value)}
                  placeholder="Describe what was verified or why this variance is accepted..."
                  className="w-full border rounded px-3 py-2 text-sm"
                />
                <div className="text-[11px] text-slate-500 mt-0.5">{ackNote.trim().length} / 10 min chars</div>
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-700 mb-1">
                  Linked Reference ID (optional)
                </label>
                <input
                  value={ackRefId}
                  onChange={(e) => setAckRefId(e.target.value)}
                  placeholder="Ticket / DC # / SC # / ECR #"
                  maxLength={100}
                  className="w-full border rounded px-3 py-2 text-sm"
                />
              </div>
            </div>
            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setAckItem(null)}
                className="px-4 py-2 rounded border border-slate-300 text-sm text-slate-700"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={submittingAck || ackNote.trim().length < 10}
                onClick={() => void handleSubmitAck()}
                className="px-4 py-2 rounded bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
              >
                {submittingAck ? 'Saving…' : 'Confirm Acknowledge'}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
