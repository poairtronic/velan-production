import { useEffect, useMemo, useState } from 'react';
import { useAuth } from '@/features/iam/AuthContext';
import {
  InwardCandidate,
  InwardReceiptCondition,
  InwardReceiptResponse,
  vendorApi,
  VendorDcSummary,
} from '@/lib/api/types/vendor';

function todayIso(): string {
  const now = new Date();
  const y = now.getFullYear();
  const m = String(now.getMonth() + 1).padStart(2, '0');
  const d = String(now.getDate()).padStart(2, '0');
  return `${y}-${m}-${d}`;
}

function statusBadge(status: string): string {
  switch (status) {
    case 'RECEIVED':
      return 'bg-emerald-100 text-emerald-800 border-emerald-200';
    case 'PARTIAL':
      return 'bg-amber-100 text-amber-800 border-amber-200';
    case 'SHORT_CLOSED':
      return 'bg-slate-200 text-slate-700 border-slate-300';
    default:
      return 'bg-indigo-100 text-indigo-800 border-indigo-200';
  }
}

function conditionBadge(cond: string): string {
  switch (cond) {
    case 'GOOD':
      return 'bg-emerald-100 text-emerald-800 border-emerald-200';
    case 'DAMAGED':
      return 'bg-rose-100 text-rose-800 border-rose-200';
    case 'INCOMPLETE':
      return 'bg-amber-100 text-amber-800 border-amber-200';
    default:
      return 'bg-slate-100 text-slate-700 border-slate-200';
  }
}

export function VendorReturnsPage() {
  const { user } = useAuth();
  const roles = user?.roles || [];
  const perms = user?.permissions || [];
  const canShortClose =
    perms.includes('VENDOR_DC_MANAGE') || roles.includes('ADMIN') || roles.includes('PM');
  const canTagInward =
    perms.includes('VENDOR_RETURN_TAG') ||
    roles.includes('ADMIN') ||
    roles.includes('PM') ||
    roles.includes('QC');

  const [dcs, setDcs] = useState<VendorDcSummary[]>([]);
  const [statusFilter, setStatusFilter] = useState('');
  const [searchFilter, setSearchFilter] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  // Inward Receipt Modal
  const [inwardDc, setInwardDc] = useState<VendorDcSummary | null>(null);
  const [candidates, setCandidates] = useState<InwardCandidate[]>([]);
  const [loadingCandidates, setLoadingCandidates] = useState(false);
  const [selectedPieceIds, setSelectedPieceIds] = useState<string[]>([]);
  const [challanNumber, setChallanNumber] = useState('');
  const [receivedDate, setReceivedDate] = useState(todayIso());
  const [receiptCondition, setReceiptCondition] = useState<InwardReceiptCondition>('GOOD');
  const [conditionRemarks, setConditionRemarks] = useState('');
  const [carrierGateRef, setCarrierGateRef] = useState('');
  const [pieceConditionOverrides, setPieceConditionOverrides] = useState<
    Record<string, InwardReceiptCondition>
  >({});
  const [submittingInward, setSubmittingInward] = useState(false);

  // Short-Close Modal
  const [shortCloseDc, setShortCloseDc] = useState<VendorDcSummary | null>(null);
  const [shortCloseReason, setShortCloseReason] = useState('');
  const [submittingShortClose, setSubmittingShortClose] = useState(false);

  // Receipt History Modal
  const [historyDc, setHistoryDc] = useState<VendorDcSummary | null>(null);
  const [receiptHistory, setReceiptHistory] = useState<InwardReceiptResponse[]>([]);
  const [loadingHistory, setLoadingHistory] = useState(false);

  const loadDcs = async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await vendorApi.listDcs({
        status: statusFilter || undefined,
        page: 0,
        size: 100,
      });
      setDcs(res.items || res.content || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load vendor DCs');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadDcs();
  }, [statusFilter]);

  const filteredDcs = useMemo(() => {
    const q = searchFilter.trim().toLowerCase();
    if (!q) return dcs;
    return dcs.filter((dc) =>
      [dc.dcNumber, dc.vendorName, dc.productName, dc.scNumber || dc.scCode, dc.stepName]
        .filter(Boolean)
        .some((v) => String(v).toLowerCase().includes(q)),
    );
  }, [dcs, searchFilter]);

  const stats = useMemo(() => {
    const open = dcs.filter((d) => d.status === 'NOT_RECEIVED' || d.status === 'OPEN').length;
    const partial = dcs.filter((d) => d.status === 'PARTIAL').length;
    const received = dcs.filter((d) => d.status === 'RECEIVED').length;
    const pendingQty = dcs.reduce(
      (sum, d) =>
        d.status === 'SHORT_CLOSED' ? sum : sum + Math.max(0, d.quantitySent - d.quantityReceived),
      0,
    );
    return { open, partial, received, pendingQty };
  }, [dcs]);

  const openInwardModal = async (dc: VendorDcSummary) => {
    setInwardDc(dc);
    setSelectedPieceIds([]);
    setChallanNumber('');
    setReceivedDate(todayIso());
    setReceiptCondition('GOOD');
    setConditionRemarks('');
    setCarrierGateRef('');
    setPieceConditionOverrides({});
    setError(null);
    setLoadingCandidates(true);
    try {
      const list = await vendorApi.getInwardCandidates(dc.id);
      setCandidates(list || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load inward candidates');
      setCandidates([]);
    } finally {
      setLoadingCandidates(false);
    }
  };

  const togglePiece = (pieceId: string) => {
    setSelectedPieceIds((prev) =>
      prev.includes(pieceId) ? prev.filter((id) => id !== pieceId) : [...prev, pieceId],
    );
  };

  const hasNonGoodCondition = useMemo(() => {
    if (receiptCondition !== 'GOOD') return true;
    return selectedPieceIds.some(
      (id) => pieceConditionOverrides[id] && pieceConditionOverrides[id] !== 'GOOD',
    );
  }, [receiptCondition, selectedPieceIds, pieceConditionOverrides]);

  const handleConfirmInward = async () => {
    if (!inwardDc) return;
    if (!challanNumber.trim()) {
      setError('Vendor Challan / Return DC Number is required.');
      return;
    }
    if (!receivedDate || receivedDate > todayIso()) {
      setError('Received Date is required and cannot be in the future.');
      return;
    }
    if (selectedPieceIds.length === 0) {
      setError('Select at least one returned serial to tag at inward.');
      return;
    }
    if (hasNonGoodCondition && conditionRemarks.trim().length < 10) {
      setError('Condition remarks (>= 10 characters) are required when condition is DAMAGED or INCOMPLETE.');
      return;
    }

    const itemOverrides = selectedPieceIds
      .filter((id) => pieceConditionOverrides[id] && pieceConditionOverrides[id] !== receiptCondition)
      .map((id) => ({
        pieceId: id,
        pieceCondition: pieceConditionOverrides[id]!,
        ...(conditionRemarks.trim() ? { pieceRemarks: conditionRemarks.trim() } : {}),
      }));

    setSubmittingInward(true);
    setError(null);
    setMessage(null);
    try {
      await vendorApi.inwardTagSerials(
        inwardDc.id,
        {
          pieceIds: selectedPieceIds,
          vendorChallanNumber: challanNumber.trim(),
          receivedDate,
          receiptCondition,
          ...(conditionRemarks.trim() ? { conditionRemarks: conditionRemarks.trim() } : {}),
          ...(carrierGateRef.trim() ? { carrierOrGateEntryRef: carrierGateRef.trim() } : {}),
          ...(itemOverrides.length > 0 ? { itemOverrides } : {}),
        },
        crypto.randomUUID(),
      );
      setMessage(
        `Logged inward receipt (${challanNumber.trim()}) and moved ${selectedPieceIds.length} serial(s) to QC_PENDING.`,
      );
      setInwardDc(null);
      await loadDcs();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Inward receipt tagging failed');
    } finally {
      setSubmittingInward(false);
    }
  };

  const handleConfirmShortClose = async () => {
    if (!shortCloseDc) return;
    if (shortCloseReason.trim().length <= 10) {
      setError('Short-close reason must be longer than 10 characters (minimum 11).');
      return;
    }
    setSubmittingShortClose(true);
    setError(null);
    setMessage(null);
    try {
      await vendorApi.shortCloseDc(shortCloseDc.id, shortCloseReason.trim(), crypto.randomUUID());
      setMessage(`Short-closed DC ${shortCloseDc.dcNumber}.`);
      setShortCloseDc(null);
      setShortCloseReason('');
      await loadDcs();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Short-close failed');
    } finally {
      setSubmittingShortClose(false);
    }
  };

  const openHistoryModal = async (dc: VendorDcSummary) => {
    setHistoryDc(dc);
    setReceiptHistory([]);
    setLoadingHistory(true);
    try {
      const list = await vendorApi.getInwardReceipts(dc.id);
      setReceiptHistory(list || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load inward receipt history');
    } finally {
      setLoadingHistory(false);
    }
  };

  return (
    <div className="p-6 space-y-6">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Vendor Returns</h1>
          <p className="text-sm text-slate-500">
            Physical inward receipt tagging (moves serials to QC_PENDING with condition notes) and DC short-close.
          </p>
        </div>
        <button
          type="button"
          onClick={() => void loadDcs()}
          className="px-4 py-2 rounded bg-slate-800 text-white text-sm hover:bg-slate-700"
        >
          Refresh
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      {/* KPI Strip */}
      <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
        <div className="bg-white rounded border border-indigo-200 p-4">
          <div className="text-xs font-medium text-indigo-700 uppercase">Open / Not Received</div>
          <div className="text-2xl font-semibold text-indigo-900 mt-1">{stats.open}</div>
        </div>
        <div className="bg-white rounded border border-amber-200 p-4">
          <div className="text-xs font-medium text-amber-700 uppercase">Partial Receipts</div>
          <div className="text-2xl font-semibold text-amber-900 mt-1">{stats.partial}</div>
        </div>
        <div className="bg-white rounded border border-slate-200 p-4">
          <div className="text-xs font-medium text-slate-600 uppercase">Pending Return Qty</div>
          <div className="text-2xl font-semibold text-slate-900 mt-1">{stats.pendingQty}</div>
        </div>
        <div className="bg-white rounded border border-emerald-200 p-4">
          <div className="text-xs font-medium text-emerald-700 uppercase">Fully Received</div>
          <div className="text-2xl font-semibold text-emerald-900 mt-1">{stats.received}</div>
        </div>
      </div>

      {/* Filters */}
      <div className="bg-white rounded border border-slate-200 overflow-hidden">
        <div className="p-4 border-b border-slate-200 flex flex-wrap gap-3 items-center">
          <select
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value)}
            className="border rounded px-3 py-1.5 text-sm"
          >
            <option value="">All Statuses</option>
            <option value="NOT_RECEIVED">NOT_RECEIVED</option>
            <option value="PARTIAL">PARTIAL</option>
            <option value="RECEIVED">RECEIVED</option>
            <option value="SHORT_CLOSED">SHORT_CLOSED</option>
          </select>
          <input
            value={searchFilter}
            onChange={(e) => setSearchFilter(e.target.value)}
            placeholder="Search DC #, vendor, SC, product..."
            className="border rounded px-3 py-1.5 text-sm w-72"
          />
        </div>

        <div className="overflow-x-auto">
          {loading ? (
            <div className="p-6 text-sm text-slate-500">Loading vendor DCs...</div>
          ) : filteredDcs.length === 0 ? (
            <div className="p-6 text-sm text-slate-500">No vendor DCs found.</div>
          ) : (
            <table className="min-w-full divide-y divide-slate-200 text-sm">
              <thead className="bg-slate-50">
                <tr>
                  <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">DC Number</th>
                  <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Vendor</th>
                  <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">SC / Product</th>
                  <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Received / Sent</th>
                  <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Status</th>
                  <th className="px-4 py-3 text-right text-xs font-medium text-slate-600">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200">
                {filteredDcs.map((dc) => {
                  const pct = dc.quantitySent > 0 ? Math.min(100, Math.round((dc.quantityReceived / dc.quantitySent) * 100)) : 0;
                  const isClosed = dc.status === 'RECEIVED' || dc.status === 'SHORT_CLOSED';
                  return (
                    <tr key={dc.id} className="hover:bg-slate-50">
                      <td className="px-4 py-2.5 font-mono text-xs font-medium">{dc.dcNumber}</td>
                      <td className="px-4 py-2.5 text-xs">{dc.vendorName || dc.vendorId}</td>
                      <td className="px-4 py-2.5 text-xs">
                        <span className="font-medium">{dc.scNumber || dc.scCode || '-'}</span> /{' '}
                        {dc.productName || dc.scProductId}
                      </td>
                      <td className="px-4 py-2.5">
                        <div className="text-xs font-mono">
                          {dc.quantityReceived} / {dc.quantitySent} ({pct}%)
                        </div>
                        <div className="w-28 h-1.5 bg-slate-200 rounded mt-1 overflow-hidden">
                          <div className="h-full bg-emerald-500" style={{ width: `${pct}%` }} />
                        </div>
                      </td>
                      <td className="px-4 py-2.5">
                        <span className={`px-2 py-0.5 rounded border text-xs font-medium ${statusBadge(dc.status)}`}>
                          {dc.status}
                        </span>
                      </td>
                      <td className="px-4 py-2.5 text-right whitespace-nowrap space-x-2">
                        <button
                          type="button"
                          onClick={() => void openHistoryModal(dc)}
                          className="px-2.5 py-1 rounded border border-slate-300 text-xs text-slate-700 hover:bg-slate-100"
                        >
                          Receipts
                        </button>
                        {canTagInward && !isClosed && (
                          <button
                            type="button"
                            onClick={() => void openInwardModal(dc)}
                            className="px-2.5 py-1 rounded bg-indigo-600 text-white text-xs hover:bg-indigo-700"
                          >
                            Tag Inward
                          </button>
                        )}
                        {canShortClose && !isClosed && (
                          <button
                            type="button"
                            onClick={() => {
                              setShortCloseDc(dc);
                              setShortCloseReason('');
                              setError(null);
                            }}
                            className="px-2.5 py-1 rounded bg-rose-600 text-white text-xs hover:bg-rose-700"
                          >
                            Short-Close
                          </button>
                        )}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          )}
        </div>
      </div>

      {/* Inward Receipt Questionnaire Modal */}
      {inwardDc && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4">
          <div className="bg-white rounded-lg shadow-xl w-full max-w-3xl max-h-[90vh] overflow-y-auto p-6 space-y-5">
            <div className="flex items-start justify-between">
              <div>
                <h3 className="text-lg font-semibold text-slate-900">Tag Inward Receipt</h3>
                <p className="text-xs text-slate-500">
                  DC <span className="font-mono font-semibold">{inwardDc.dcNumber}</span> —{' '}
                  {inwardDc.quantityReceived} / {inwardDc.quantitySent} already received. All tagged serials route to{' '}
                  <span className="font-medium">QC_PENDING</span>.
                </p>
              </div>
              <button
                type="button"
                onClick={() => setInwardDc(null)}
                className="text-slate-500 hover:text-slate-800 text-sm"
              >
                Close
              </button>
            </div>

            {/* Step 1: Receipt Header Questionnaire */}
            <div className="p-4 rounded bg-slate-50 border border-slate-200 space-y-3">
              <div className="text-xs font-semibold text-slate-700 uppercase">Step 1 — Physical Receipt Details</div>
              <div className="grid grid-cols-1 md:grid-cols-2 gap-3 text-sm">
                <div>
                  <label className="block text-xs font-medium text-slate-700 mb-1">
                    Vendor Challan / Return DC # <span className="text-rose-600">*</span>
                  </label>
                  <input
                    value={challanNumber}
                    onChange={(e) => setChallanNumber(e.target.value)}
                    maxLength={64}
                    placeholder="e.g. CH-2027-0142"
                    className="w-full border rounded px-3 py-2 text-sm bg-white"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-700 mb-1">
                    Received Date <span className="text-rose-600">*</span>
                  </label>
                  <input
                    type="date"
                    value={receivedDate}
                    max={todayIso()}
                    onChange={(e) => setReceivedDate(e.target.value)}
                    className="w-full border rounded px-3 py-2 text-sm bg-white"
                  />
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-700 mb-1">
                    Receipt Condition <span className="text-rose-600">*</span>
                  </label>
                  <select
                    value={receiptCondition}
                    onChange={(e) => setReceiptCondition(e.target.value as InwardReceiptCondition)}
                    className="w-full border rounded px-3 py-2 text-sm bg-white"
                  >
                    <option value="GOOD">GOOD</option>
                    <option value="DAMAGED">DAMAGED</option>
                    <option value="INCOMPLETE">INCOMPLETE</option>
                  </select>
                </div>
                <div>
                  <label className="block text-xs font-medium text-slate-700 mb-1">
                    Carrier / Gate Entry Ref (optional)
                  </label>
                  <input
                    value={carrierGateRef}
                    onChange={(e) => setCarrierGateRef(e.target.value)}
                    maxLength={100}
                    placeholder="e.g. GE-884 / KA-01-AB-1234"
                    className="w-full border rounded px-3 py-2 text-sm bg-white"
                  />
                </div>
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-700 mb-1">
                  Condition Remarks{' '}
                  {hasNonGoodCondition ? (
                    <span className="text-rose-600">* (min 10 chars — carried to QC)</span>
                  ) : (
                    <span className="text-slate-400">(optional)</span>
                  )}
                </label>
                <textarea
                  rows={2}
                  value={conditionRemarks}
                  onChange={(e) => setConditionRemarks(e.target.value)}
                  placeholder="Note visible damage, missing parts, or packaging observations..."
                  className="w-full border rounded px-3 py-2 text-sm bg-white"
                />
              </div>
            </div>

            {/* Step 2: Candidate Serials */}
            <div className="space-y-2">
              <div className="flex items-center justify-between">
                <div className="text-xs font-semibold text-slate-700 uppercase">
                  Step 2 — Select Returned Serials ({selectedPieceIds.length} selected)
                </div>
                {candidates.length > 0 && (
                  <button
                    type="button"
                    onClick={() =>
                      setSelectedPieceIds(
                        selectedPieceIds.length === candidates.length ? [] : candidates.map((c) => c.pieceId),
                      )
                    }
                    className="text-xs text-indigo-600 hover:underline"
                  >
                    {selectedPieceIds.length === candidates.length ? 'Clear All' : 'Select All'}
                  </button>
                )}
              </div>
              {loadingCandidates ? (
                <div className="text-sm text-slate-500 p-4 border rounded">Loading candidates...</div>
              ) : candidates.length === 0 ? (
                <div className="text-sm text-slate-500 p-4 border rounded">
                  No eligible inward candidates available for this DC.
                </div>
              ) : (
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-2 max-h-60 overflow-y-auto p-1">
                  {candidates.map((c) => {
                    const checked = selectedPieceIds.includes(c.pieceId);
                    const cond = pieceConditionOverrides[c.pieceId] || receiptCondition;
                    return (
                      <div
                        key={c.pieceId}
                        className={`flex items-center justify-between gap-2 p-2.5 border rounded text-sm ${
                          checked ? 'border-indigo-400 bg-indigo-50/40' : 'border-slate-200'
                        }`}
                      >
                        <label className="flex items-center gap-2 cursor-pointer flex-1">
                          <input
                            type="checkbox"
                            checked={checked}
                            onChange={() => togglePiece(c.pieceId)}
                          />
                          <span className="font-mono text-xs">{c.serialNumber}</span>
                        </label>
                        {checked && (
                          <select
                            value={cond}
                            onChange={(e) =>
                              setPieceConditionOverrides((prev) => ({
                                ...prev,
                                [c.pieceId]: e.target.value as InwardReceiptCondition,
                              }))
                            }
                            className="border rounded px-1.5 py-0.5 text-[11px] bg-white"
                          >
                            <option value="GOOD">GOOD</option>
                            <option value="DAMAGED">DAMAGED</option>
                            <option value="INCOMPLETE">INCOMPLETE</option>
                          </select>
                        )}
                      </div>
                    );
                  })}
                </div>
              )}
            </div>

            <div className="flex justify-end gap-2 pt-2 border-t border-slate-200">
              <button
                type="button"
                onClick={() => setInwardDc(null)}
                className="px-4 py-2 rounded border border-slate-300 text-sm text-slate-700"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={submittingInward || selectedPieceIds.length === 0 || !challanNumber.trim()}
                onClick={() => void handleConfirmInward()}
                className="px-4 py-2 rounded bg-emerald-600 text-white text-sm font-medium hover:bg-emerald-700 disabled:opacity-50"
              >
                {submittingInward
                  ? 'Saving…'
                  : `Confirm Inward & Send to QC (${selectedPieceIds.length})`}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Short-Close Modal */}
      {shortCloseDc && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4">
          <div className="bg-white rounded-lg shadow-xl w-full max-w-md p-6 space-y-4">
            <div>
              <h3 className="text-lg font-semibold text-slate-900">Short-Close Vendor DC</h3>
              <p className="text-xs text-slate-500 mt-0.5">
                DC <span className="font-mono font-semibold">{shortCloseDc.dcNumber}</span> — remaining unreceived qty:{' '}
                <span className="font-semibold">
                  {Math.max(0, shortCloseDc.quantitySent - shortCloseDc.quantityReceived)}
                </span>
              </p>
            </div>
            <div>
              <label className="block text-xs font-medium text-slate-700 mb-1">
                Mandatory Reason (&gt; 10 chars) <span className="text-rose-600">*</span>
              </label>
              <textarea
                rows={3}
                value={shortCloseReason}
                onChange={(e) => setShortCloseReason(e.target.value)}
                placeholder="Explain why remaining quantity will not be returned..."
                className="w-full border rounded px-3 py-2 text-sm"
              />
              <div className="text-[11px] text-slate-500 mt-0.5">{shortCloseReason.trim().length} / 11 min chars</div>
            </div>
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setShortCloseDc(null)}
                className="px-4 py-2 rounded border border-slate-300 text-sm text-slate-700"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={submittingShortClose || shortCloseReason.trim().length <= 10}
                onClick={() => void handleConfirmShortClose()}
                className="px-4 py-2 rounded bg-rose-600 text-white text-sm font-medium hover:bg-rose-700 disabled:opacity-50"
              >
                {submittingShortClose ? 'Closing…' : 'Confirm Short-Close'}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Receipt History Modal */}
      {historyDc && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4">
          <div className="bg-white rounded-lg shadow-xl w-full max-w-2xl max-h-[85vh] overflow-y-auto p-6 space-y-4">
            <div className="flex items-start justify-between">
              <div>
                <h3 className="text-lg font-semibold text-slate-900">Inward Receipt History</h3>
                <p className="text-xs font-mono text-slate-500">{historyDc.dcNumber}</p>
              </div>
              <button
                type="button"
                onClick={() => setHistoryDc(null)}
                className="text-slate-500 hover:text-slate-800 text-sm"
              >
                Close
              </button>
            </div>
            {loadingHistory ? (
              <div className="text-sm text-slate-500 p-4">Loading receipt history...</div>
            ) : receiptHistory.length === 0 ? (
              <div className="text-sm text-slate-500 p-4 border rounded">
                No structured inward receipts logged for this DC yet.
              </div>
            ) : (
              <div className="space-y-3">
                {receiptHistory.map((r) => (
                  <div key={r.id} className="border rounded p-3.5 space-y-2 text-sm">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div>
                        <span className="font-mono font-semibold">{r.vendorChallanNumber}</span>
                        <span className="ml-2 text-xs text-slate-500">Received {r.receivedDate}</span>
                      </div>
                      <span className={`px-2 py-0.5 rounded border text-xs font-medium ${conditionBadge(r.receiptCondition)}`}>
                        {r.receiptCondition}
                      </span>
                    </div>
                    <div className="text-xs text-slate-600">
                      By {r.receivedByName || r.receivedBy} • {r.pieceCount} piece(s)
                      {r.carrierOrGateEntryRef ? ` • Gate/Carrier: ${r.carrierOrGateEntryRef}` : ''}
                    </div>
                    {r.conditionRemarks && (
                      <div className="text-xs bg-slate-50 border border-slate-200 rounded p-2">
                        {r.conditionRemarks}
                      </div>
                    )}
                    <div className="flex flex-wrap gap-1.5 pt-1">
                      {r.items.map((it) => (
                        <span
                          key={it.pieceId}
                          className={`px-2 py-0.5 rounded border font-mono text-[11px] ${conditionBadge(it.pieceCondition)}`}
                          title={it.pieceRemarks || it.pieceCondition}
                        >
                          {it.serialNumber || it.pieceId.slice(0, 8)} ({it.pieceCondition})
                        </span>
                      ))}
                    </div>
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
