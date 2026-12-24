import { Fragment, useEffect, useState } from 'react';
import { DailyPriorityCandidate, DailyPriorityEntry, executionApi } from '@/lib/api/types/execution';
import { iamApi } from '@/lib/api/types/iam';
import { apiRequest } from '@/lib/api/client';
import { SearchableSelect, SelectOption } from '@/components/ui/SearchableSelect';

interface VendorMarkItem {
  id: string;
  scNumber: string;
  poNumber: string;
  productName: string;
  operationName: string;
  vendorId: string;
  vendorName: string;
  quantity: number;
  waitingForDcQty: number;
  atVendorQty: number;
  returnedQty: number;
  cancelledQty: number;
  status: string;
  dcNumbers: string;
  createdAt: string;
  daysSince: number;
  pieceSerials: string[];
}

export function DailyPrioritiesPage() {
  const [activeTab, setActiveTab] = useState<'people' | 'vendor'>('people');

  // People tab state
  const [priorityDate, setPriorityDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [operatorId, setOperatorId] = useState('');
  const [newOperatorId, setNewOperatorId] = useState('');
  const [userOptions, setUserOptions] = useState<SelectOption[]>([]);
  const [reason, setReason] = useState('');
  const [entries, setEntries] = useState<DailyPriorityEntry[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  // Add Entry (Candidates) state
  const [candidates, setCandidates] = useState<DailyPriorityCandidate[]>([]);
  const [candidatesLoading, setCandidatesLoading] = useState(false);
  const [selectedCandidateKey, setSelectedCandidateKey] = useState('');
  const [addQuantity, setAddQuantity] = useState('');
  const [adding, setAdding] = useState(false);

  // With Vendor tab state
  const [marks, setMarks] = useState<VendorMarkItem[]>([]);
  const [vendorFilterId, setVendorFilterId] = useState('');
  const [scFilter, setScFilter] = useState('');
  const [poFilter, setPoFilter] = useState('');
  const [statusFilter, setStatusFilter] = useState('');
  const [vendorOptions, setVendorOptions] = useState<SelectOption[]>([]);
  const [expandedMarks, setExpandedMarks] = useState<string[]>([]);
  const [vendorPage, setVendorPage] = useState(0);
  const [vendorTotalPages, setVendorTotalPages] = useState(0);
  const [vendorLoading, setVendorLoading] = useState(false);

  const loadPeople = async () => {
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

  const loadVendorMarks = async (targetPage = vendorPage) => {
    setVendorLoading(true);
    setError(null);
    try {
      const qs = new URLSearchParams({ page: String(targetPage), size: '50' });
      if (vendorFilterId) qs.set('vendorId', vendorFilterId);
      if (scFilter.trim()) qs.set('scNumber', scFilter.trim());
      if (poFilter.trim()) qs.set('poNumber', poFilter.trim());
      if (statusFilter) qs.set('status', statusFilter);
      const res = await apiRequest<{ items: VendorMarkItem[]; page: number; totalPages: number }>(
        `/api/v1/vendor-marks?${qs.toString()}`,
      );
      setMarks(res.items || []);
      setVendorPage(res.page);
      setVendorTotalPages(res.totalPages);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load vendor marks');
    } finally {
      setVendorLoading(false);
    }
  };

  useEffect(() => {
    void loadPeople();
  }, [priorityDate, operatorId]);

  useEffect(() => {
    if (!operatorId.trim()) {
      setCandidates([]);
      setSelectedCandidateKey('');
      return;
    }
    setCandidatesLoading(true);
    executionApi
      .getDailyPriorityCandidates(priorityDate, operatorId.trim())
      .then((res) => {
        setCandidates(res || []);
        setSelectedCandidateKey('');
        setAddQuantity('');
      })
      .catch((err) => {
        setError(err instanceof Error ? err.message : 'Failed to load candidates');
        setCandidates([]);
      })
      .finally(() => setCandidatesLoading(false));
  }, [priorityDate, operatorId]);

  const selectedCandidate = candidates.find(
    (c) => `${c.scProductId}:${c.snapshotStepId}` === selectedCandidateKey,
  );
  const parsedAddQty = Number(addQuantity);
  const addQtyInvalid =
    !selectedCandidate ||
    selectedCandidate.availableCount === 0 ||
    !addQuantity.trim() ||
    !Number.isInteger(parsedAddQty) ||
    parsedAddQty < 1 ||
    parsedAddQty > selectedCandidate.availableCount;

  const handleAddEntry = async () => {
    if (!selectedCandidate || addQtyInvalid) return;
    setAdding(true);
    setError(null);
    setMessage(null);
    try {
      await executionApi.createDailyPriority({
        priorityDate,
        operatorId: operatorId.trim(),
        scId: selectedCandidate.scId,
        scProductId: selectedCandidate.scProductId,
        snapshotStepId: selectedCandidate.snapshotStepId,
        operationId: selectedCandidate.operationId,
        targetQuantity: parsedAddQty,
      });
      setMessage('Daily priority entry added.');
      setSelectedCandidateKey('');
      setAddQuantity('');
      await loadPeople();
      const updated = await executionApi.getDailyPriorityCandidates(priorityDate, operatorId.trim());
      setCandidates(updated || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to add daily priority entry');
    } finally {
      setAdding(false);
    }
  };

  useEffect(() => {
    void iamApi.listUsers(0, 100, '').then((res) =>
      setUserOptions((res.items || []).map((u) => ({ value: u.id, label: u.name }))),
    ).catch(() => {});
    void apiRequest<{ items?: Array<{ id: string; name: string }>; content?: Array<{ id: string; name: string }> }>(
      '/api/v1/vendors?page=0&size=100',
    ).then((res) => {
      const list = Array.isArray(res) ? res : (res.items || res.content || []);
      setVendorOptions(list.map((v) => ({ value: v.id, label: v.name })));
    }).catch(() => {});
  }, []);

  useEffect(() => {
    if (activeTab === 'vendor') {
      void loadVendorMarks(0);
    }
  }, [activeTab]);

  const handleRemove = async (entry: DailyPriorityEntry) => {
    if (reason.trim().length < 11) {
      setError('Reason must be at least 11 characters to remove an entry.');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      const version = (entry as unknown as { version?: number }).version ?? 0;
      await executionApi.removeDailyPriority(entry.entryId, reason.trim(), version);
      setMessage('Entry removed (unscheduled back to Waiting Queue).');
      setReason('');
      await loadPeople();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Remove failed');
    }
  };

  const handleReassign = async (entry: DailyPriorityEntry) => {
    if (!newOperatorId.trim() || reason.trim().length < 11) {
      setError('Select Target Operator and enter a reason (>= 11 characters).');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      const version = (entry as unknown as { version?: number }).version ?? 0;
      await executionApi.reassignDailyPriority(entry.entryId, newOperatorId.trim(), reason.trim(), version);
      setMessage('Entry reassigned.');
      setReason('');
      await loadPeople();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Reassign failed');
    }
  };

  const handleCancelVendorMark = async (markId: string) => {
    setError(null);
    setMessage(null);
    try {
      await apiRequest(`/api/v1/vendor-marks/${markId}/cancel`, { method: 'POST' });
      setMessage('Vendor mark cancelled; unlinked pieces returned to Waiting Queue.');
      await loadVendorMarks(vendorPage);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Cancel mark failed');
    }
  };

  const handleMove = async (index: number, delta: -1 | 1) => {
    const targetIdx = index + delta;
    const curr = entries[index];
    const target = entries[targetIdx];
    if (!curr || !target) return;
    const opId = operatorId || curr.operatorId;
    const opEntries = entries.filter((e) => e.operatorId === opId);
    const ids = opEntries.map((e) => e.entryId);
    const i1 = ids.indexOf(curr.entryId);
    const i2 = ids.indexOf(target.entryId);
    if (i1 < 0 || i2 < 0) return;
    const tmp = ids[i1]!;
    ids[i1] = ids[i2]!;
    ids[i2] = tmp;
    setError(null);
    setMessage(null);
    try {
      const versionById = new Map(opEntries.map((e) => [e.entryId, (e as unknown as { version?: number }).version ?? 0]));
      await executionApi.reorderDailyPriorities(
        curr.priorityDate,
        opId,
        ids.map((id) => ({ id, version: versionById.get(id) ?? 0 })),
      );
      setMessage('Reordered.');
      await loadPeople();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Reorder failed');
    }
  };

  const toggleExpandMark = (id: string) => {
    setExpandedMarks((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Daily Priorities</h1>
          <p className="text-sm text-slate-500">
            Manage in-house operator priority lists and track work marked for vendors.
          </p>
        </div>
        <button
          onClick={() => (activeTab === 'people' ? void loadPeople() : void loadVendorMarks(vendorPage))}
          className="px-4 py-2 rounded bg-slate-800 text-white text-sm hover:bg-slate-700"
        >
          Refresh
        </button>
      </div>

      <div className="flex gap-2 border-b border-slate-200 pb-2">
        <button
          onClick={() => setActiveTab('people')}
          className={`px-4 py-2 rounded text-sm font-medium ${
            activeTab === 'people' ? 'bg-indigo-600 text-white' : 'bg-white border text-slate-700 hover:bg-slate-50'
          }`}
        >
          People
        </button>
        <button
          onClick={() => setActiveTab('vendor')}
          className={`px-4 py-2 rounded text-sm font-medium ${
            activeTab === 'vendor' ? 'bg-indigo-600 text-white' : 'bg-white border text-slate-700 hover:bg-slate-50'
          }`}
        >
          With Vendor
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      {activeTab === 'people' ? (
        <>
          <div className="grid grid-cols-1 md:grid-cols-4 gap-3 bg-white p-4 rounded border border-slate-200">
            <input
              type="date"
              value={priorityDate}
              onChange={(e) => setPriorityDate(e.target.value)}
              className="border rounded px-3 py-2 text-sm"
            />
            <SearchableSelect
              value={operatorId}
              onChange={setOperatorId}
              options={userOptions}
              placeholder="Filter Operator"
            />
            <SearchableSelect
              value={newOperatorId}
              onChange={setNewOperatorId}
              options={userOptions}
              placeholder="Target Operator (for reassign)"
            />
            <input
              value={reason}
              onChange={(e) => setReason(e.target.value)}
              placeholder="Reason (>= 10 chars)"
              className="border rounded px-3 py-2 text-sm"
            />
          </div>

          {operatorId.trim() && (
            <div className="bg-white p-4 rounded border border-slate-200 space-y-3">
              <div className="text-sm font-semibold text-slate-800">Add Entry for Selected Operator</div>
              {candidatesLoading ? (
                <div className="text-xs text-slate-500">Loading candidates...</div>
              ) : candidates.length === 0 ? (
                <div className="text-xs text-slate-500">No candidates available for this operator on {priorityDate}.</div>
              ) : (
                <div className="grid grid-cols-1 md:grid-cols-4 gap-3 items-end">
                  <div className="md:col-span-2">
                    <label className="block text-xs text-slate-600 mb-1">Operation Step</label>
                    <select
                      value={selectedCandidateKey}
                      onChange={(e) => {
                        setSelectedCandidateKey(e.target.value);
                        setAddQuantity('');
                      }}
                      className="w-full border rounded px-3 py-2 text-sm bg-white"
                    >
                      <option value="">Select candidate...</option>
                      {candidates.map((c) => {
                        const key = `${c.scProductId}:${c.snapshotStepId}`;
                        return (
                          <option key={key} value={key} disabled={!c.addable}>
                            {c.scNumber} · {c.productName} · Step {c.stepOrder} {c.operationName} (Available: {c.availableCount})
                            {c.blockedReason ? ` [${c.blockedReason}]` : ''}
                          </option>
                        );
                      })}
                    </select>
                  </div>
                  <div>
                    <label className="block text-xs text-slate-600 mb-1">
                      Quantity {selectedCandidate ? `(Available: ${selectedCandidate.availableCount})` : ''}
                    </label>
                    <input
                      type="number"
                      min={1}
                      max={selectedCandidate?.availableCount ?? 0}
                      required
                      disabled={!selectedCandidate || selectedCandidate.availableCount === 0}
                      value={addQuantity}
                      onChange={(e) => setAddQuantity(e.target.value)}
                      placeholder="1"
                      className="w-full border rounded px-3 py-2 text-sm disabled:bg-slate-100"
                    />
                  </div>
                  <div>
                    <button
                      type="button"
                      disabled={adding || addQtyInvalid}
                      onClick={() => void handleAddEntry()}
                      className="w-full px-4 py-2 rounded bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-500 disabled:opacity-50 disabled:cursor-not-allowed"
                    >
                      {adding ? 'Adding...' : 'Add Entry'}
                    </button>
                  </div>
                </div>
              )}
            </div>
          )}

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
                    <th className="px-4 py-3 text-left">SC</th>
                    <th className="px-4 py-3 text-left">Product</th>
                    <th className="px-4 py-3 text-left">Operation</th>
                    <th className="px-4 py-3 text-left">Assigned / Done / Pending</th>
                    <th className="px-4 py-3 text-left">Status</th>
                    <th className="px-4 py-3 text-left">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200">
                  {entries.map((entry, idx) => {
                    const assigned = entry.targetQuantity ?? 0;
                    const done = entry.completedQuantity ?? 0;
                    const pending = Math.max(0, assigned - done);
                    return (
                      <tr key={entry.entryId || `${entry.scId ?? ''}-${entry.snapshotStepId ?? ''}-${idx}`} className="hover:bg-slate-50">
                        <td className="px-4 py-2 font-semibold">
                          <div className="flex items-center gap-1">
                            <span>P{entry.priorityRank}</span>
                            <button
                              type="button"
                              disabled={idx === 0}
                              onClick={() => void handleMove(idx, -1)}
                              className="px-1 text-xs border rounded disabled:opacity-30"
                              title="Move Up"
                            >
                              ↑
                            </button>
                            <button
                              type="button"
                              disabled={idx === entries.length - 1}
                              onClick={() => void handleMove(idx, 1)}
                              className="px-1 text-xs border rounded disabled:opacity-30"
                              title="Move Down"
                            >
                              ↓
                            </button>
                          </div>
                        </td>
                        <td className="px-4 py-2">
                          {entry.operatorName || entry.operatorId}
                          {entry.assigneeInactive && (
                            <span className="ml-2 px-2 py-0.5 text-xs rounded bg-rose-100 text-rose-700">Inactive</span>
                          )}
                        </td>
                        <td className="px-4 py-2 font-mono">{entry.scCode || '-'}</td>
                        <td className="px-4 py-2">{entry.productName || entry.scProductId}</td>
                        <td className="px-4 py-2">{entry.operationName || entry.operationId}</td>
                        <td className="px-4 py-2">{assigned} / {done} / {pending}</td>
                        <td className="px-4 py-2">
                          <span>{entry.status}</span>
                          {entry.priorityDate && entry.priorityDate < priorityDate && (
                            <span className="ml-2 px-2 py-0.5 text-xs rounded bg-amber-100 text-amber-800 border border-amber-200">
                              Carried from {entry.priorityDate}
                            </span>
                          )}
                        </td>
                        <td className="px-4 py-2 flex gap-2">
                          <button
                            onClick={() => void handleReassign(entry)}
                            className="px-2 py-1 rounded bg-amber-600 text-white text-xs hover:bg-amber-500"
                          >
                            Reassign
                          </button>
                          <button
                            onClick={() => void handleRemove(entry)}
                            className="px-2 py-1 rounded bg-rose-600 text-white text-xs hover:bg-rose-500"
                          >
                            Remove
                          </button>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            )}
          </div>
        </>
      ) : (
        <>
          <div className="grid grid-cols-1 md:grid-cols-5 gap-3 bg-white p-4 rounded border border-slate-200">
            <SearchableSelect
              value={vendorFilterId}
              onChange={setVendorFilterId}
              options={vendorOptions}
              placeholder="All Vendors"
            />
            <input
              value={scFilter}
              onChange={(e) => setScFilter(e.target.value)}
              placeholder="SC Number"
              className="border rounded px-3 py-2 text-sm"
            />
            <input
              value={poFilter}
              onChange={(e) => setPoFilter(e.target.value)}
              placeholder="PO Number"
              className="border rounded px-3 py-2 text-sm"
            />
            <select
              value={statusFilter}
              onChange={(e) => setStatusFilter(e.target.value)}
              className="border rounded px-3 py-2 text-sm bg-white"
            >
              <option value="">All Statuses</option>
              <option value="WAITING_FOR_DC">WAITING_FOR_DC</option>
              <option value="AT_VENDOR">AT_VENDOR</option>
              <option value="PARTIALLY_RETURNED">PARTIALLY_RETURNED</option>
              <option value="RETURNED">RETURNED</option>
              <option value="CANCELLED">CANCELLED</option>
            </select>
            <div className="flex gap-2">
              <button
                onClick={() => void loadVendorMarks(0)}
                className="px-4 py-2 rounded bg-indigo-600 text-white text-sm hover:bg-indigo-500"
              >
                Apply
              </button>
              <button
                onClick={() => {
                  setVendorFilterId('');
                  setScFilter('');
                  setPoFilter('');
                  setStatusFilter('');
                  void loadVendorMarks(0);
                }}
                className="px-4 py-2 rounded border text-sm text-slate-700 hover:bg-slate-50"
              >
                Clear
              </button>
            </div>
          </div>

          <div className="bg-white rounded border border-slate-200 overflow-x-auto">
            {vendorLoading ? (
              <div className="p-6 text-sm text-slate-500">Loading vendor marks...</div>
            ) : marks.length === 0 ? (
              <div className="p-6 text-sm text-slate-500">No vendor marks found.</div>
            ) : (
              <table className="min-w-full divide-y divide-slate-200 text-xs">
                <thead className="bg-slate-50">
                  <tr>
                    <th className="px-3 py-2 text-left"></th>
                    <th className="px-3 py-2 text-left">SC</th>
                    <th className="px-3 py-2 text-left">PO</th>
                    <th className="px-3 py-2 text-left">Product</th>
                    <th className="px-3 py-2 text-left">Operation</th>
                    <th className="px-3 py-2 text-left">Vendor</th>
                    <th className="px-3 py-2 text-right">Marked</th>
                    <th className="px-3 py-2 text-right">Waiting DC</th>
                    <th className="px-3 py-2 text-right">At Vendor</th>
                    <th className="px-3 py-2 text-right">Returned</th>
                    <th className="px-3 py-2 text-right">Cancelled</th>
                    <th className="px-3 py-2 text-left">DCs</th>
                    <th className="px-3 py-2 text-right">Days</th>
                    <th className="px-3 py-2 text-left">Action</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200">
                  {marks.map((m) => {
                    const isExpanded = expandedMarks.includes(m.id);
                    return (
                      <Fragment key={m.id}>
                        <tr className="hover:bg-slate-50">
                          <td className="px-3 py-2">
                            <button
                              type="button"
                              onClick={() => toggleExpandMark(m.id)}
                              className="text-slate-500 hover:text-slate-900 font-mono"
                            >
                              {isExpanded ? '▾' : '▸'}
                            </button>
                          </td>
                          <td className="px-3 py-2 font-mono">{m.scNumber}</td>
                          <td className="px-3 py-2 font-mono">{m.poNumber || '-'}</td>
                          <td className="px-3 py-2">{m.productName}</td>
                          <td className="px-3 py-2">{m.operationName}</td>
                          <td className="px-3 py-2 font-medium">{m.vendorName}</td>
                          <td className="px-3 py-2 text-right font-semibold">{m.quantity}</td>
                          <td className="px-3 py-2 text-right">{m.waitingForDcQty}</td>
                          <td className="px-3 py-2 text-right">{m.atVendorQty}</td>
                          <td className="px-3 py-2 text-right">{m.returnedQty}</td>
                          <td className="px-3 py-2 text-right">{m.cancelledQty}</td>
                          <td className="px-3 py-2 font-mono">{m.dcNumbers || '-'}</td>
                          <td className="px-3 py-2 text-right">{m.daysSince}d</td>
                          <td className="px-3 py-2">
                            {m.waitingForDcQty > 0 && (
                              <button
                                onClick={() => void handleCancelVendorMark(m.id)}
                                className="px-2 py-1 rounded bg-rose-600 text-white text-xs hover:bg-rose-500"
                              >
                                Cancel
                              </button>
                            )}
                          </td>
                        </tr>
                        {isExpanded && (
                          <tr className="bg-slate-50">
                            <td colSpan={14} className="px-6 py-3">
                              <div className="text-xs font-semibold text-slate-600 mb-1">
                                Piece Serials ({m.pieceSerials.length}):
                              </div>
                              <div className="flex flex-wrap gap-2">
                                {m.pieceSerials.map((s) => (
                                  <span key={`${m.id}-${s}`} className="px-2 py-1 rounded bg-white border font-mono text-xs">
                                    {s}
                                  </span>
                                ))}
                              </div>
                            </td>
                          </tr>
                        )}
                      </Fragment>
                    );
                  })}
                </tbody>
              </table>
            )}
          </div>
          {vendorTotalPages > 1 && (
            <div className="flex justify-end gap-2 text-sm">
              <button
                disabled={vendorPage <= 0}
                onClick={() => void loadVendorMarks(vendorPage - 1)}
                className="px-3 py-1 rounded border disabled:opacity-50"
              >
                Previous
              </button>
              <span className="py-1">Page {vendorPage + 1} of {vendorTotalPages}</span>
              <button
                disabled={vendorPage + 1 >= vendorTotalPages}
                onClick={() => void loadVendorMarks(vendorPage + 1)}
                className="px-3 py-1 rounded border disabled:opacity-50"
              >
                Next
              </button>
            </div>
          )}
        </>
      )}
    </div>
  );
}
