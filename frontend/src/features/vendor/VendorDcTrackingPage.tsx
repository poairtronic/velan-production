import React, { useEffect, useState } from 'react';
import { vendorApi, VendorAttentionItem, VendorDcSummary } from '@/lib/api/types/vendor';
import { apiRequest } from '@/lib/api/client';

interface VendorMarkItem {
  id: string;
  scNumber: string;
  poNumber: string;
  productName: string;
  operationName: string;
  vendorName: string;
  quantity: number;
  waitingForDcQty: number;
  atVendorQty: number;
  returnedQty: number;
  cancelledQty: number;
  status: string;
  dcNumbers: string;
  requestId?: string | null;
  rmVendorId?: string | null;
  verificationMode?: string | null;
  sendStatus?: string | null;
  lastError?: string | null;
  settledPassedQty?: number;
  settledRejectedQty?: number;
  closed?: boolean;
  rmRecordPassedQty?: number | null;
  rmRecordRejectedQty?: number | null;
  rmRecordRemarks?: string | null;
  rmRecordDiffers?: boolean;
  reworkOpenCount?: number;
}

interface VendorRequestConfig {
  enabled: boolean;
  singleVerification: boolean;
  canEditSettings: boolean;
  returnQcEnabled?: boolean;
  v2Enabled?: boolean;
  qcMode?: 'RM' | 'PRODUCTION' | 'BOTH' | null;
}

interface ReworkCycleItem {
  id: string;
  vendorMarkId: string;
  requestId: string;
  parentReworkId?: string | null;
  cycleNo: number;
  reworkRef: string;
  origin: string;
  qcMode: string;
  quantity: number;
  remarks?: string | null;
  rmReworkItemId?: string | null;
  reworkDcNumber?: string | null;
  reworkVendorName?: string | null;
  returnedQty: number;
  qcPendingQty: number;
  qcPassedQty: number;
  qcRejectedQty: number;
  status: string;
  sendError?: string | null;
  scNumber: string;
  productName: string;
  operationName: string;
  originalVendorName: string;
  originalDcNumber?: string | null;
  pieceSerials: string[];
  createdAt?: string | null;
  updatedAt?: string | null;
}

interface DualMismatchItem {
  id: string;
  vendorMarkId: string;
  requestId: string;
  scNumber: string;
  productName: string;
  operationName: string;
  vendorName: string;
  dcNumber?: string | null;
  prodPassedDelta: number;
  prodRejectedDelta: number;
  rmPassedDelta: number;
  rmRejectedDelta: number;
  status: string;
  resolutionAction?: string | null;
  resolutionReason?: string | null;
  createdAt: string;
  resolvedAt?: string | null;
}

interface VendorAnomalyItem {
  vendorMarkId: string;
  requestId?: string | null;
  scNumber: string;
  productName: string;
  operationName: string;
  vendorName: string;
  dcNumber?: string | null;
  returnAnomaly?: string | null;
  verdictSendStatus?: string | null;
  verdictSendError?: string | null;
}

interface SingleMixedBatchPiece {
  pieceOperationId: string;
  pieceId: string;
  serialNumber: string;
  serialNo: number;
}

interface SingleMixedBatchItem {
  vendorMarkId: string;
  requestId: string;
  scNumber: string;
  productName: string;
  operationName: string;
  vendorName: string;
  dcNumber?: string | null;
  rmPassedDelta: number;
  rmRejectedDelta: number;
  pieces: SingleMixedBatchPiece[];
}

function formatMarkStatus(status: string, closed?: boolean): string {
  if (closed) {
    return 'Closed';
  }
  switch (status) {
    case 'AT_VENDOR':
      return 'At vendor';
    case 'WAITING_FOR_DC':
      return 'Waiting for DC';
    case 'PARTIALLY_RETURNED':
      return 'Partially returned';
    case 'RETURNED':
      return 'Returned';
    case 'CANCELLED':
      return 'Cancelled';
    default:
      return status;
  }
}

export function VendorDcTrackingPage() {
  const [marks, setMarks] = useState<VendorMarkItem[]>([]);
  const [dcs, setDcs] = useState<VendorDcSummary[]>([]);
  const [attention, setAttention] = useState<VendorAttentionItem[]>([]);
  const [config, setConfig] = useState<VendorRequestConfig>({
    enabled: false,
    singleVerification: true,
    canEditSettings: false,
    returnQcEnabled: false,
  });
  const [configLoaded, setConfigLoaded] = useState(false);
  const [configError, setConfigError] = useState<string | null>(null);
  const [mismatches, setMismatches] = useState<DualMismatchItem[]>([]);
  const [anomalies, setAnomalies] = useState<VendorAnomalyItem[]>([]);
  const [singleMixedBatches, setSingleMixedBatches] = useState<SingleMixedBatchItem[]>([]);
  const [reworkCycles, setReworkCycles] = useState<ReworkCycleItem[]>([]);
  const [selectedFailedOps, setSelectedFailedOps] = useState<Record<string, string[]>>({});
  const [singleBatchReasons, setSingleBatchReasons] = useState<Record<string, string>>({});
  const [resolvingSingleMarkId, setResolvingSingleMarkId] = useState<string | null>(null);
  const [mismatchReasons, setMismatchReasons] = useState<Record<string, string>>({});
  const [resolvingId, setResolvingId] = useState<string | null>(null);
  const [savingToggle, setSavingToggle] = useState(false);
  const [scId, setScId] = useState('');
  const [scProductId, setScProductId] = useState('');
  const [snapshotStepId, setSnapshotStepId] = useState('');
  const [vendorId, setVendorId] = useState('');
  const [dcNumber, setDcNumber] = useState('');
  const [quantitySent, setQuantitySent] = useState('1');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = async (silent = false) => {
    if (!silent) {
      setLoading(true);
      setError(null);
    }
    try {
      const [dcRes, attRes, marksRes] = await Promise.all([
        vendorApi.listDcs({ page: 0, size: 50 }),
        vendorApi.getAttention(),
        apiRequest<{ items: VendorMarkItem[] }>('/api/v1/vendor-marks?page=0&size=50').catch(() => ({ items: [] })),
      ]);
      setDcs(dcRes.content || []);
      setAttention(attRes || []);
      setMarks(marksRes.items || []);

      try {
        const cfgRes = await apiRequest<VendorRequestConfig>('/api/v1/vendor-requests/config');
        setConfig(cfgRes);
        setConfigLoaded(true);
        setConfigError(null);
        if (cfgRes.v2Enabled) {
          const rwRes = await apiRequest<ReworkCycleItem[]>('/api/v1/vendor-requests/rework-cycles').catch(() => []);
          setReworkCycles(Array.isArray(rwRes) ? rwRes : []);
        } else {
          setReworkCycles([]);
        }
        if (cfgRes.canEditSettings) {
          const [mmRes, anRes, smbRes] = await Promise.all([
            apiRequest<DualMismatchItem[]>('/api/v1/vendor-requests/mismatches').catch(() => []),
            apiRequest<VendorAnomalyItem[]>('/api/v1/vendor-requests/anomalies').catch(() => []),
            apiRequest<SingleMixedBatchItem[]>('/api/v1/vendor-requests/single-mixed-batches').catch(() => []),
          ]);
          setMismatches(Array.isArray(mmRes) ? mmRes : []);
          setAnomalies(Array.isArray(anRes) ? anRes : []);
          setSingleMixedBatches(Array.isArray(smbRes) ? smbRes : []);
        } else {
          setMismatches([]);
          setAnomalies([]);
          setSingleMixedBatches([]);
        }
      } catch (cfgErr) {
        const msg = cfgErr instanceof Error ? cfgErr.message : 'Failed to load vendor request configuration';
        setConfigLoaded(false);
        setConfigError(msg);
        setMismatches([]);
        setAnomalies([]);
        setSingleMixedBatches([]);
      }
    } catch (err) {
      if (!silent) {
        setError(err instanceof Error ? err.message : 'Failed to load vendor DCs');
      }
    } finally {
      if (!silent) {
        setLoading(false);
      }
    }
  };

  useEffect(() => {
    void load();
  }, []);

  useEffect(() => {
    if (!config.enabled) return;
    const timer = window.setInterval(() => {
      void load(true);
    }, 60_000);
    return () => window.clearInterval(timer);
  }, [config.enabled]);

  const handleUpdateQcMode = async (nextMode: 'RM' | 'PRODUCTION' | 'BOTH') => {
    if (!config.canEditSettings) return;
    setSavingToggle(true);
    setError(null);
    setMessage(null);
    try {
      const res = await apiRequest<{ qcMode: 'RM' | 'PRODUCTION' | 'BOTH'; singleVerification: boolean }>(
        '/api/v1/vendor-requests/settings',
        {
          method: 'PUT',
          body: { qcMode: nextMode },
        },
      );
      setConfig((prev) => ({
        ...prev,
        qcMode: res.qcMode,
        singleVerification: res.singleVerification,
      }));
      const desc =
        res.qcMode === 'RM'
          ? 'RM only: Production applies RM results (mixed batches wait for Admin serial pick).'
          : res.qcMode === 'PRODUCTION'
            ? 'PRODUCTION only: RM handles return; Production QC is final and sends rework to RM.'
            : 'BOTH: Production QC is final immediately; RM entry (from rmVerdictRecord) is saved as record-only.';
      setMessage(`QC mode set to ${res.qcMode} for new requests. ${desc}`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to update QC mode');
    } finally {
      setSavingToggle(false);
    }
  };

  const handleToggleSingleVerification = async (next: boolean) => {
    if (!config.canEditSettings) return;
    setSavingToggle(true);
    setError(null);
    setMessage(null);
    try {
      const res = await apiRequest<{ singleVerification: boolean }>('/api/v1/vendor-requests/settings', {
        method: 'PUT',
        body: { singleVerification: next },
      });
      setConfig((prev) => ({ ...prev, singleVerification: res.singleVerification }));
      setMessage(
        res.singleVerification
          ? 'Single verification turned ON (SINGLE) for new requests: QC happens only in RM; passed pieces go to Waiting Hall and rejected go to Attention.'
          : 'Single verification turned OFF (DUAL) for new requests: both RM QC and Production QC Queue are required before pieces move.',
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to update verification setting');
    } finally {
      setSavingToggle(false);
    }
  };

  const handleRetrySend = async (markId: string) => {
    setError(null);
    setMessage(null);
    try {
      await apiRequest(`/api/v1/vendor-requests/${markId}/retry`, { method: 'POST' });
      setMessage('Queued RM vendor DC request for retry.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Retry failed');
    }
  };

  const handleResolveMismatch = async (mismatchId: string, action: 'ACCEPT_PRODUCTION' | 'RE_INSPECT') => {
    const reason = (mismatchReasons[mismatchId] || '').trim();
    if (!reason) {
      setError('Mandatory reason is required to resolve a DUAL QC mismatch.');
      return;
    }
    setResolvingId(mismatchId);
    setError(null);
    setMessage(null);
    try {
      await apiRequest(`/api/v1/vendor-requests/mismatches/${mismatchId}/resolve`, {
        method: 'POST',
        body: { action, reason },
      });
      setMessage(
        action === 'ACCEPT_PRODUCTION'
          ? 'Accepted Production verdict (marked "differs from RM"; RM was not overwritten).'
          : 'Sent pieces back to QC for re-inspection.',
      );
      setMismatchReasons((prev) => {
        const copy = { ...prev };
        delete copy[mismatchId];
        return copy;
      });
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to resolve mismatch');
    } finally {
      setResolvingId(null);
    }
  };

  const handleToggleFailedSerial = (markId: string, pieceOperationId: string, checked: boolean) => {
    setSelectedFailedOps((prev) => {
      const current = prev[markId] || [];
      if (checked) {
        return current.includes(pieceOperationId) ? prev : { ...prev, [markId]: [...current, pieceOperationId] };
      }
      return { ...prev, [markId]: current.filter((id) => id !== pieceOperationId) };
    });
  };

  const handleResolveSingleBatch = async (batch: SingleMixedBatchItem) => {
    const failedIds = selectedFailedOps[batch.vendorMarkId] || [];
    if (failedIds.length !== batch.rmRejectedDelta) {
      setError(`Select exactly ${batch.rmRejectedDelta} failed serial(s) (currently ${failedIds.length} selected).`);
      return;
    }
    setResolvingSingleMarkId(batch.vendorMarkId);
    setError(null);
    setMessage(null);
    try {
      await apiRequest(`/api/v1/vendor-requests/${batch.vendorMarkId}/resolve-single-batch`, {
        method: 'POST',
        body: {
          failedPieceOperationIds: failedIds,
          reason: (singleBatchReasons[batch.vendorMarkId] || '').trim() || undefined,
        },
      });
      setMessage(
        `Applied SINGLE RM QC batch: ${batch.rmPassedDelta} passed to Waiting Hall, ${batch.rmRejectedDelta} rejected to Attention.`,
      );
      setSelectedFailedOps((prev) => {
        const copy = { ...prev };
        delete copy[batch.vendorMarkId];
        return copy;
      });
      setSingleBatchReasons((prev) => {
        const copy = { ...prev };
        delete copy[batch.vendorMarkId];
        return copy;
      });
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to resolve SINGLE mixed batch');
    } finally {
      setResolvingSingleMarkId(null);
    }
  };

  const handleRetryVerdict = async (markId: string) => {
    setError(null);
    setMessage(null);
    try {
      await apiRequest(`/api/v1/vendor-requests/${markId}/retry-verdict`, { method: 'POST' });
      setMessage('Queued RM QC verdict for retry.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Retry verdict failed');
    }
  };

  const handleCancelMark = async (markId: string) => {
    setError(null);
    setMessage(null);
    try {
      await apiRequest(`/api/v1/vendor-marks/${markId}/cancel`, { method: 'POST' });
      setMessage('Vendor mark cancelled; unlinked pieces returned to Waiting Queue.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Cancel mark failed');
    }
  };

  const handleCreateDc = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setMessage(null);
    try {
      await vendorApi.createDc(
        {
          scId: scId.trim(),
          scProductId: scProductId.trim(),
          snapshotStepId: snapshotStepId.trim(),
          vendorId: vendorId.trim(),
          dcNumber: dcNumber.trim(),
          quantitySent: Number(quantitySent),
        },
        crypto.randomUUID(),
      );
      setMessage(`Created Vendor DC ${dcNumber}.`);
      setDcNumber('');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to create Vendor DC');
    }
  };

  const handleDismiss = async (attentionId: string) => {
    setError(null);
    setMessage(null);
    try {
      await vendorApi.dismissAttention(attentionId, 'Dismissed by PM from DC tracking', crypto.randomUUID());
      setMessage('Attention item dismissed.');
      await load();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to dismiss attention item');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Vendor DC Tracking</h1>
          <p className="text-sm text-slate-500">
            {configLoaded && config.enabled
              ? 'RM Vendor DC Requests are enabled. DCs are raised in RM Vendor DC Info and linked back by requestId.'
              : configError
                ? 'Vendor request configuration could not be loaded. Manual DC creation is hidden until configuration loads.'
                : 'Create manual vendor DCs with quantity blocking and track RM attention items.'}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-3">
          {configLoaded && config.v2Enabled ? (
            <div className="flex flex-col items-end gap-1">
              <div className="flex items-center gap-1.5 px-3 py-2 rounded border border-slate-200 bg-white text-sm">
                <span className="text-xs font-medium text-slate-600 mr-1">QC Mode:</span>
                {(['RM', 'PRODUCTION', 'BOTH'] as const).map((mode) => {
                  const active = (config.qcMode || (config.singleVerification ? 'RM' : 'BOTH')) === mode;
                  return (
                    <button
                      key={mode}
                      type="button"
                      disabled={!config.canEditSettings || savingToggle}
                      onClick={() => void handleUpdateQcMode(mode)}
                      className={`px-2.5 py-1 rounded text-xs font-semibold transition-colors ${
                        active
                          ? 'bg-indigo-600 text-white'
                          : 'bg-slate-100 text-slate-700 hover:bg-slate-200'
                      } disabled:opacity-50`}
                    >
                      {mode}
                    </button>
                  );
                })}
                {!config.canEditSettings && (
                  <span className="text-[11px] text-slate-400 ml-1">(Admin only)</span>
                )}
              </div>
              <p className="text-[11px] text-slate-500 max-w-md text-right">
                <span className="font-medium text-slate-700">Applies to new requests only — existing rows keep their mode.</span>{' '}
                {config.qcMode === 'RM'
                  ? 'RM: QC only in RM; mixed pass+reject batches wait for Admin serial pick.'
                  : config.qcMode === 'PRODUCTION'
                    ? 'PRODUCTION: RM handles return; Production QC is final and sends rework to RM.'
                    : 'BOTH: Production QC is final immediately; RM rmVerdictRecord is shown as record-only.'}
              </p>
            </div>
          ) : (
            <div className="flex flex-col items-end gap-1">
              <div className="flex items-center gap-2 px-3 py-2 rounded border border-slate-200 bg-white text-sm">
                <label className="flex items-center gap-2 font-medium text-slate-700 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={config.singleVerification}
                    disabled={!configLoaded || !config.canEditSettings || savingToggle}
                    onChange={(e) => void handleToggleSingleVerification(e.target.checked)}
                  />
                  Single verification
                </label>
                <span className="px-2 py-0.5 rounded text-xs font-semibold bg-slate-100 text-slate-700">
                  {configLoaded ? (config.singleVerification ? 'SINGLE' : 'DUAL') : 'UNKNOWN'}
                </span>
                {configLoaded && !config.canEditSettings && (
                  <span className="text-[11px] text-slate-400">(Admin only)</span>
                )}
              </div>
              {configLoaded && (
                <p className="text-[11px] text-slate-500 max-w-md text-right">
                  {config.singleVerification
                    ? 'ON (SINGLE): QC happens only in RM. Passed pieces move to Waiting Hall; rejected go to Attention. Mixed pass+reject batches wait for Admin serial selection.'
                    : 'OFF (DUAL): Both RM QC and Production QC Queue must finish. Matching counts move pieces; mismatches are held for Admin.'}
                </p>
              )}
            </div>
          )}
          <button onClick={() => void load()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
            Refresh
          </button>
        </div>
      </div>

      {configError && (
        <div className="p-3 rounded bg-red-50 border border-red-300 text-red-800 text-sm">
          <strong>Configuration error:</strong> Failed to load <code>/api/v1/vendor-requests/config</code> ({configError}). Restart the backend with the latest build and <code>.env</code> loaded. Manual DC creation is hidden until config loads.
        </div>
      )}

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        <div className="px-4 py-3 border-b bg-slate-50 font-semibold text-sm text-slate-800">
          Vendor Marks ({marks.length})
        </div>
        {marks.length === 0 ? (
          <div className="p-4 text-sm text-slate-500">No vendor marks yet.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-xs">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-3 py-2 text-left">SC</th>
                <th className="px-3 py-2 text-left">PO</th>
                <th className="px-3 py-2 text-left">Product</th>
                <th className="px-3 py-2 text-left">Operation</th>
                <th className="px-3 py-2 text-left">Vendor</th>
                <th className="px-3 py-2 text-right">Total</th>
                <th className="px-3 py-2 text-right">Waiting DC</th>
                <th className="px-3 py-2 text-right">At Vendor</th>
                <th className="px-3 py-2 text-right">Returned</th>
                <th className="px-3 py-2 text-right">Cancelled</th>
                <th className="px-3 py-2 text-left">Mode</th>
                {config.v2Enabled && <th className="px-3 py-2 text-left">RM Record / Rework</th>}
                <th className="px-3 py-2 text-left">Send Status</th>
                <th className="px-3 py-2 text-left">Status</th>
                <th className="px-3 py-2 text-left">DC Number(s)</th>
                <th className="px-3 py-2 text-left">Request ID</th>
                <th className="px-3 py-2 text-left">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {marks.map((m) => (
                <tr key={m.id} className="hover:bg-slate-50">
                  <td className="px-3 py-2 font-mono">{m.scNumber}</td>
                  <td className="px-3 py-2 font-mono">{m.poNumber || '-'}</td>
                  <td className="px-3 py-2">{m.productName}</td>
                  <td className="px-3 py-2">{m.operationName}</td>
                  <td className="px-3 py-2">{m.vendorName}</td>
                  <td className="px-3 py-2 text-right font-semibold">{m.quantity}</td>
                  <td className="px-3 py-2 text-right">{m.waitingForDcQty}</td>
                  <td className="px-3 py-2 text-right">{m.atVendorQty}</td>
                  <td className="px-3 py-2 text-right">{m.returnedQty}</td>
                  <td className="px-3 py-2 text-right">{m.cancelledQty}</td>
                  <td className="px-3 py-2">{m.verificationMode || '-'}</td>
                  {config.v2Enabled && (
                    <td className="px-3 py-2 text-[11px]">
                      <div className="space-y-0.5">
                        {m.verificationMode === 'BOTH' &&
                          (m.rmRecordPassedQty != null || m.rmRecordRejectedQty != null) ? (
                          <div className="flex flex-wrap items-center gap-1">
                            <span className="text-slate-700">
                              RM: {m.rmRecordPassedQty ?? 0}P / {m.rmRecordRejectedQty ?? 0}R
                            </span>
                            {m.rmRecordDiffers && (
                              <span className="px-1.5 py-0.5 rounded bg-amber-100 text-amber-800 text-[10px] font-semibold">
                                Differs from RM
                              </span>
                            )}
                          </div>
                        ) : m.verificationMode === 'BOTH' ? (
                          <span className="text-slate-400">No RM record</span>
                        ) : null}
                        {(m.reworkOpenCount ?? 0) > 0 && (
                          <span className="inline-block px-1.5 py-0.5 rounded bg-orange-100 text-orange-800 text-[10px] font-semibold">
                            {m.reworkOpenCount} open rework
                          </span>
                        )}
                      </div>
                    </td>
                  )}
                  <td className="px-3 py-2">
                    {m.sendStatus ? (
                      <div className="space-y-0.5">
                        <span
                          className={`inline-block px-1.5 py-0.5 rounded text-[10px] font-semibold ${
                            m.sendStatus === 'SENT'
                              ? 'bg-emerald-100 text-emerald-800'
                              : m.sendStatus === 'FAILED'
                                ? 'bg-rose-100 text-rose-800'
                                : 'bg-amber-100 text-amber-800'
                          }`}
                          title={m.lastError || undefined}
                        >
                          {m.sendStatus}
                        </span>
                        {m.sendStatus === 'FAILED' && m.lastError && (
                          <div className="text-[10px] text-rose-600 max-w-[180px] truncate" title={m.lastError}>
                            {m.lastError}
                          </div>
                        )}
                      </div>
                    ) : (
                      '-'
                    )}
                  </td>
                  <td className="px-3 py-2">
                    <span
                      className={
                        m.closed
                          ? 'inline-block px-1.5 py-0.5 rounded text-[10px] font-semibold bg-emerald-100 text-emerald-800'
                          : undefined
                      }
                    >
                      {formatMarkStatus(m.status, m.closed)}
                    </span>
                  </td>
                  <td className="px-3 py-2 font-mono">{m.dcNumbers || '-'}</td>
                  <td className="px-3 py-2 font-mono text-[11px] text-slate-500" title={m.requestId || undefined}>
                    {m.requestId ? `${m.requestId.slice(0, 8)}...` : '-'}
                  </td>
                  <td className="px-3 py-2">
                    <div className="flex items-center gap-1.5">
                      {m.sendStatus === 'FAILED' && m.status !== 'CANCELLED' && (
                        <button
                          onClick={() => void handleRetrySend(m.id)}
                          className="px-2 py-1 rounded bg-amber-600 text-white text-xs hover:bg-amber-500"
                        >
                          Retry
                        </button>
                      )}
                      {m.waitingForDcQty > 0 && (
                        <button
                          onClick={() => void handleCancelMark(m.id)}
                          className="px-2 py-1 rounded bg-rose-600 text-white text-xs hover:bg-rose-500"
                        >
                          Cancel
                        </button>
                      )}
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      {config.v2Enabled && reworkCycles.length > 0 && (
        <div className="bg-white rounded border border-orange-200 overflow-x-auto">
          <div className="px-4 py-3 border-b bg-orange-50 font-semibold text-sm text-orange-900">
            Vendor Rework Cycles ({reworkCycles.length})
          </div>
          <table className="min-w-full divide-y divide-slate-200 text-xs">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-3 py-2 text-left">SC / Product</th>
                <th className="px-3 py-2 text-left">Operation</th>
                <th className="px-3 py-2 text-left">Cycle</th>
                <th className="px-3 py-2 text-left">Origin / Mode</th>
                <th className="px-3 py-2 text-right">Qty</th>
                <th className="px-3 py-2 text-left">Pieces</th>
                <th className="px-3 py-2 text-left">Rework DC / Vendor</th>
                <th className="px-3 py-2 text-left">Return / QC</th>
                <th className="px-3 py-2 text-left">Status</th>
                <th className="px-3 py-2 text-left">Ref</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {reworkCycles.map((rc) => (
                <tr key={rc.id} className="hover:bg-slate-50">
                  <td className="px-3 py-2">
                    <div className="font-mono font-semibold">{rc.scNumber}</div>
                    <div className="text-slate-600">{rc.productName}</div>
                    {rc.originalDcNumber && (
                      <div className="text-[10px] font-mono text-slate-400">Orig: {rc.originalDcNumber}</div>
                    )}
                  </td>
                  <td className="px-3 py-2">{rc.operationName}</td>
                  <td className="px-3 py-2">
                    <span className="font-semibold">#{rc.cycleNo}</span>
                    {rc.parentReworkId && (
                      <span className="ml-1 px-1.5 py-0.5 rounded bg-orange-100 text-orange-800 text-[10px] font-semibold">
                        Repeat
                      </span>
                    )}
                  </td>
                  <td className="px-3 py-2">
                    <div>{rc.origin}</div>
                    <div className="text-[10px] text-slate-500">{rc.qcMode}</div>
                  </td>
                  <td className="px-3 py-2 text-right font-semibold">{rc.quantity}</td>
                  <td className="px-3 py-2 font-mono text-[11px] text-slate-600">
                    {rc.pieceSerials.length > 0 ? rc.pieceSerials.join(', ') : '-'}
                  </td>
                  <td className="px-3 py-2">
                    <div className="font-mono">{rc.reworkDcNumber || '-'}</div>
                    <div className="text-[11px] text-slate-500">{rc.reworkVendorName || rc.originalVendorName}</div>
                  </td>
                  <td className="px-3 py-2 text-[11px]">
                    <div>Ret: {rc.returnedQty}</div>
                    <div>P: {rc.qcPassedQty} / R: {rc.qcRejectedQty} / Pend: {rc.qcPendingQty}</div>
                  </td>
                  <td className="px-3 py-2">
                    <span className="px-1.5 py-0.5 rounded bg-slate-100 text-slate-800 text-[10px] font-semibold">
                      {rc.status}
                    </span>
                    {rc.sendError && (
                      <div className="text-[10px] text-rose-600 max-w-[160px] truncate" title={rc.sendError}>
                        {rc.sendError}
                      </div>
                    )}
                  </td>
                  <td className="px-3 py-2 font-mono text-[10px] text-slate-400" title={rc.reworkRef}>
                    {rc.reworkRef.slice(0, 8)}...
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {config.canEditSettings && singleMixedBatches.length > 0 && (
        <div className="bg-orange-50 border border-orange-200 rounded p-4 space-y-3">
          <h2 className="font-semibold text-orange-900 text-sm">
            {config.v2Enabled ? 'RM / SINGLE Mixed QC Batches' : 'SINGLE Mixed RM QC Batches'} ({singleMixedBatches.length} held)
          </h2>
          <p className="text-xs text-orange-800">
            RM recorded both passed and rejected pieces in one batch. Select the exact serial(s) that failed; the remaining pieces in the batch will move to Waiting Hall.
          </p>
          <div className="space-y-2">
            {singleMixedBatches.map((batch) => {
              const selected = selectedFailedOps[batch.vendorMarkId] || [];
              return (
                <div key={batch.vendorMarkId} className="bg-white border border-orange-100 rounded p-3 text-xs space-y-2">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <div>
                      <span className="font-mono font-semibold">{batch.scNumber}</span>
                      <span className="mx-1.5">•</span>
                      <span>{batch.productName}</span>
                      <span className="mx-1.5">•</span>
                      <span>{batch.operationName}</span>
                      <span className="mx-1.5">•</span>
                      <span>{batch.vendorName}</span>
                      {batch.dcNumber && <span className="ml-2 font-mono text-slate-600">(DC {batch.dcNumber})</span>}
                    </div>
                    <div className="flex items-center gap-2">
                      <span className="px-2 py-0.5 rounded bg-emerald-50 text-emerald-800 font-semibold">
                        {batch.rmPassedDelta} Pass
                      </span>
                      <span className="px-2 py-0.5 rounded bg-rose-50 text-rose-800 font-semibold">
                        {batch.rmRejectedDelta} Reject (select {batch.rmRejectedDelta})
                      </span>
                    </div>
                  </div>
                  <div className="flex flex-wrap gap-2">
                    {batch.pieces.map((p) => {
                      const checked = selected.includes(p.pieceOperationId);
                      return (
                        <label
                          key={p.pieceOperationId}
                          className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded border cursor-pointer font-mono ${
                            checked ? 'bg-rose-50 border-rose-400 text-rose-800' : 'bg-slate-50 border-slate-200 text-slate-700'
                          }`}
                        >
                          <input
                            type="checkbox"
                            checked={checked}
                            onChange={(e) => handleToggleFailedSerial(batch.vendorMarkId, p.pieceOperationId, e.target.checked)}
                          />
                          {p.serialNumber}
                        </label>
                      );
                    })}
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    <input
                      type="text"
                      value={singleBatchReasons[batch.vendorMarkId] || ''}
                      onChange={(e) => setSingleBatchReasons((prev) => ({ ...prev, [batch.vendorMarkId]: e.target.value }))}
                      placeholder="Optional rejection/resolution note..."
                      className="flex-1 min-w-[240px] border border-slate-300 rounded px-2.5 py-1.5 text-xs"
                    />
                    <button
                      type="button"
                      disabled={resolvingSingleMarkId === batch.vendorMarkId || selected.length !== batch.rmRejectedDelta}
                      onClick={() => void handleResolveSingleBatch(batch)}
                      className="px-3 py-1.5 rounded bg-orange-600 text-white font-semibold hover:bg-orange-500 disabled:opacity-50"
                    >
                      Confirm Failed Serial(s)
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      )}

      {config.canEditSettings && mismatches.length > 0 && (
        <div className="bg-rose-50 border border-rose-200 rounded p-4 space-y-3">
          <h2 className="font-semibold text-rose-900 text-sm">
            DUAL QC Mismatches ({mismatches.filter((m) => m.status === 'OPEN').length} open)
          </h2>
          <div className="space-y-2">
            {mismatches.map((mm) => (
              <div key={mm.id} className="bg-white border border-rose-100 rounded p-3 text-xs space-y-2">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div>
                    <span className="font-mono font-semibold">{mm.scNumber}</span>
                    <span className="mx-1.5">•</span>
                    <span>{mm.productName}</span>
                    <span className="mx-1.5">•</span>
                    <span>{mm.operationName}</span>
                    <span className="mx-1.5">•</span>
                    <span>{mm.vendorName}</span>
                    {mm.dcNumber && <span className="ml-2 font-mono text-slate-600">(DC {mm.dcNumber})</span>}
                  </div>
                  <div className="flex items-center gap-2">
                    <span className="px-2 py-0.5 rounded bg-indigo-50 text-indigo-800 font-semibold">
                      Prod: {mm.prodPassedDelta} Pass / {mm.prodRejectedDelta} Reject
                    </span>
                    <span className="px-2 py-0.5 rounded bg-amber-50 text-amber-800 font-semibold">
                      RM: {mm.rmPassedDelta} Pass / {mm.rmRejectedDelta} Reject
                    </span>
                    <span className={`px-2 py-0.5 rounded font-semibold ${mm.status === 'OPEN' ? 'bg-rose-100 text-rose-800' : 'bg-emerald-100 text-emerald-800'}`}>
                      {mm.status === 'RESOLVED' && mm.resolutionAction === 'ACCEPT_PRODUCTION'
                        ? 'RESOLVED (differs from RM)'
                        : mm.status}
                    </span>
                  </div>
                </div>
                {mm.status === 'OPEN' ? (
                  <div className="flex flex-wrap items-center gap-2">
                    <input
                      type="text"
                      value={mismatchReasons[mm.id] || ''}
                      onChange={(e) => setMismatchReasons((prev) => ({ ...prev, [mm.id]: e.target.value }))}
                      placeholder="Mandatory resolution reason..."
                      className="flex-1 min-w-[240px] border border-slate-300 rounded px-2.5 py-1.5 text-xs"
                    />
                    <button
                      type="button"
                      disabled={resolvingId === mm.id}
                      onClick={() => void handleResolveMismatch(mm.id, 'ACCEPT_PRODUCTION')}
                      className="px-3 py-1.5 rounded bg-emerald-600 text-white font-semibold hover:bg-emerald-500 disabled:opacity-50"
                    >
                      Accept Production Verdict
                    </button>
                    <button
                      type="button"
                      disabled={resolvingId === mm.id}
                      onClick={() => void handleResolveMismatch(mm.id, 'RE_INSPECT')}
                      className="px-3 py-1.5 rounded bg-amber-600 text-white font-semibold hover:bg-amber-500 disabled:opacity-50"
                    >
                      Re-inspect
                    </button>
                  </div>
                ) : (
                  <div className="text-slate-600">
                    Action: <strong>{mm.resolutionAction}</strong> — {mm.resolutionReason}
                  </div>
                )}
              </div>
            ))}
          </div>
        </div>
      )}

      {config.canEditSettings && anomalies.length > 0 && (
        <div className="bg-amber-50 border border-amber-200 rounded p-4 space-y-2">
          <h2 className="font-semibold text-amber-900 text-sm">
            Return &amp; Verdict Anomalies ({anomalies.length})
          </h2>
          {anomalies.map((an) => (
            <div key={an.vendorMarkId} className="bg-white border border-amber-100 rounded p-3 text-xs flex flex-wrap items-center justify-between gap-2">
              <div className="space-y-0.5">
                <div>
                  <span className="font-mono font-semibold">{an.scNumber}</span>
                  <span className="mx-1.5">•</span>
                  <span>{an.productName}</span>
                  <span className="mx-1.5">•</span>
                  <span>{an.operationName}</span>
                  {an.dcNumber && <span className="ml-2 font-mono text-slate-600">(DC {an.dcNumber})</span>}
                </div>
                {an.returnAnomaly && (
                  <div className="text-rose-700 font-medium">Return anomaly: {an.returnAnomaly}</div>
                )}
                {an.verdictSendStatus && (
                  <div className="text-amber-800">
                    Verdict send: <strong>{an.verdictSendStatus}</strong>
                    {an.verdictSendError ? ` — ${an.verdictSendError}` : ''}
                  </div>
                )}
              </div>
              {an.verdictSendStatus === 'FAILED' && (
                <button
                  type="button"
                  onClick={() => void handleRetryVerdict(an.vendorMarkId)}
                  className="px-2.5 py-1 rounded bg-amber-600 text-white text-xs font-semibold hover:bg-amber-500"
                >
                  Retry Verdict
                </button>
              )}
            </div>
          ))}
        </div>
      )}

      {configLoaded && !config.enabled && (
        <form onSubmit={(e) => void handleCreateDc(e)} className="grid grid-cols-1 md:grid-cols-3 gap-3 bg-white p-4 rounded border border-slate-200">
          <input value={scId} onChange={(e) => setScId(e.target.value)} placeholder="SC UUID" className="border rounded px-3 py-2 text-sm" required />
          <input value={scProductId} onChange={(e) => setScProductId(e.target.value)} placeholder="SC Product UUID" className="border rounded px-3 py-2 text-sm" required />
          <input value={snapshotStepId} onChange={(e) => setSnapshotStepId(e.target.value)} placeholder="Snapshot Step UUID" className="border rounded px-3 py-2 text-sm" required />
          <input value={vendorId} onChange={(e) => setVendorId(e.target.value)} placeholder="Vendor UUID" className="border rounded px-3 py-2 text-sm" required />
          <input value={dcNumber} onChange={(e) => setDcNumber(e.target.value)} placeholder="DC Number" className="border rounded px-3 py-2 text-sm" required />
          <div className="flex gap-2">
            <input type="number" min={1} value={quantitySent} onChange={(e) => setQuantitySent(e.target.value)} placeholder="Qty" className="border rounded px-3 py-2 text-sm w-24" required />
            <button type="submit" className="px-4 py-2 rounded bg-indigo-600 text-white text-sm flex-1">Create DC</button>
          </div>
        </form>
      )}

      {attention.length > 0 && (
        <div className="bg-amber-50 border border-amber-200 rounded p-4 space-y-2">
          <h2 className="font-semibold text-amber-900 text-sm">Attention Items ({attention.length})</h2>
          {attention.map((a) => (
            <div key={a.id} className="flex items-center justify-between text-sm bg-white p-2 rounded border border-amber-100">
              <span>[{a.attentionType}] {a.dcNumber || a.scCode} - {a.message}</span>
              <button onClick={() => void handleDismiss(a.id)} className="px-2 py-1 rounded bg-slate-700 text-white text-xs">
                Dismiss
              </button>
            </div>
          ))}
        </div>
      )}

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading vendor DCs...</div>
        ) : dcs.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No vendor DCs found.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-3 text-left">DC Number</th>
                <th className="px-4 py-3 text-left">Product</th>
                <th className="px-4 py-3 text-left">Operation</th>
                <th className="px-4 py-3 text-left">Sent / Received</th>
                <th className="px-4 py-3 text-left">Status</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {dcs.map((dc) => (
                <tr key={dc.id} className="hover:bg-slate-50">
                  <td className="px-4 py-2 font-mono">{dc.dcNumber}</td>
                  <td className="px-4 py-2">{dc.productName || dc.scProductId}</td>
                  <td className="px-4 py-2">{dc.operationName || dc.snapshotStepId}</td>
                  <td className="px-4 py-2">{dc.quantityReceived} / {dc.quantitySent}</td>
                  <td className="px-4 py-2">{dc.status}</td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
