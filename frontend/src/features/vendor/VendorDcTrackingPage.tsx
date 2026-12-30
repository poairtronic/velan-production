import { Fragment, useEffect, useState } from 'react';
import { vendorApi, VendorAttentionItem, VendorDcSummary } from '@/lib/api/types/vendor';
import { apiRequest } from '@/lib/api/client';
import { VendorReportsPanel } from './VendorReportsPanel';

interface DcLineView {
  dcId: string;
  dcNumber: string;
  dcItemId: string;
  vendorId?: string | null;
  vendorName?: string | null;
  vendorChangedFrom?: string | null;
  quantity: number;
  dcStatus?: string | null;
  dcLineClosed?: boolean;
  actualReceivedQty?: number | null;
  adminClosed?: boolean;
  adminClosedQty?: number | null;
  adminClosedAt?: string | null;
  adminClosedBy?: string | null;
  adminCloseReason?: string | null;
  returnedQty: number;
  qcPendingQty: number;
  qcPassedQty: number;
  qcRejectedQty: number;
  settledProdPassedQty: number;
  settledProdRejectedQty: number;
  settledRmPassedQty: number;
  settledRmRejectedQty: number;
}

interface VendorMarkItem {
  id: string;
  scNumber: string;
  poNumber: string;
  productName: string;
  operationName: string;
  vendorName: string;
  requestedVendorName?: string | null;
  vendorChanged?: boolean;
  vendorChangeNote?: string | null;
  reworkInRm?: boolean;
  reworkDcNumbers?: string | null;
  reworkVendorChangeNote?: string | null;
  quantity: number;
  waitingForDcQty: number;
  atVendorQty: number;
  returnedQty: number;
  cancelledQty: number;
  status: string;
  dcNumbers: string;
  dcLines?: DcLineView[];
  requestId?: string | null;
  rmVendorId?: string | null;
  verificationMode?: string | null;
  productionQcEnabled?: boolean | null;
  sendStatus?: string | null;
  lastError?: string | null;
  settledPassedQty?: number;
  settledRejectedQty?: number;
  closed?: boolean;
  reworkOpenCount?: number;
}

interface VendorRequestConfig {
  enabled: boolean;
  canEditSettings: boolean;
  returnQcEnabled?: boolean;
  v2Enabled?: boolean;
  qcMode?: 'RM' | 'PRODUCTION' | null;
  productionQcEnabled?: boolean;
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
  reworkVendorChanged?: boolean;
  reworkVendorChangeNote?: string | null;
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

interface VendorAnomalyItem {
  vendorMarkId: string;
  requestId?: string | null;
  scNumber: string;
  productName: string;
  operationName: string;
  vendorName: string;
  dcNumber?: string | null;
  returnAnomaly?: string | null;
  lastPollError?: string | null;
  lastPollErrorAt?: string | null;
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
  dcItemId?: string | null;
  rmPassedDelta: number;
  rmRejectedDelta: number;
  pieces: SingleMixedBatchPiece[];
}

interface RmReworkItem {
  id: string;
  vendorMarkId: string;
  requestId: string;
  cycleNo: number;
  reworkRef: string;
  qcMode: string;
  quantity: number;
  rmReworkItemId?: string | null;
  reworkDcNumber?: string | null;
  reworkVendorName?: string | null;
  originalVendorName: string;
  originalDcNumber?: string | null;
  scNumber: string;
  productName: string;
  operationName: string;
  returnedQty: number;
  qcPendingQty: number;
  qcPassedQty: number;
  qcRejectedQty: number;
  status: string;
  pieceSerials: string[];
  createdAt?: string | null;
  updatedAt?: string | null;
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

function formatQcSwitchBadge(m: VendorMarkItem): { label: string; cls: string; title: string } | null {
  if (m.productionQcEnabled === true || m.verificationMode === 'PRODUCTION') {
    return {
      label: 'ON',
      cls: 'bg-indigo-100 text-indigo-800',
      title: 'QC in Production (ON)',
    };
  }
  if (m.productionQcEnabled === false || m.verificationMode === 'RM' || m.verificationMode === 'SINGLE') {
    return {
      label: 'OFF',
      cls: 'bg-slate-100 text-slate-700',
      title: 'QC in RM — Production reads the result (OFF)',
    };
  }
  if (m.verificationMode === 'DUAL' || m.verificationMode === 'BOTH') {
    return {
      label: `${m.verificationMode} (legacy)`,
      cls: 'bg-amber-50 text-amber-700',
      title: 'Legacy mode (read-only)',
    };
  }
  return null;
}

export function VendorDcTrackingPage() {
  const [marks, setMarks] = useState<VendorMarkItem[]>([]);
  const [dcs, setDcs] = useState<VendorDcSummary[]>([]);
  const [attention, setAttention] = useState<VendorAttentionItem[]>([]);
  const [config, setConfig] = useState<VendorRequestConfig>({
    enabled: false,
    canEditSettings: false,
    returnQcEnabled: false,
    productionQcEnabled: false,
  });
  const [configLoaded, setConfigLoaded] = useState(false);
  const [configError, setConfigError] = useState<string | null>(null);
  const [anomalies, setAnomalies] = useState<VendorAnomalyItem[]>([]);
  const [singleMixedBatches, setSingleMixedBatches] = useState<SingleMixedBatchItem[]>([]);
  const [reworkCycles, setReworkCycles] = useState<ReworkCycleItem[]>([]);
  const [rmReworkItems, setRmReworkItems] = useState<RmReworkItem[]>([]);
  const [selectedFailedOps, setSelectedFailedOps] = useState<Record<string, string[]>>({});
  const [singleBatchReasons, setSingleBatchReasons] = useState<Record<string, string>>({});
  const [resolvingSingleMarkId, setResolvingSingleMarkId] = useState<string | null>(null);
  const [expandedMarkIds, setExpandedMarkIds] = useState<Record<string, boolean>>({});
  const [savingToggle, setSavingToggle] = useState(false);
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
        const rmRwRes = await apiRequest<RmReworkItem[]>('/api/v1/vendor-requests/rm-rework-items').catch(() => []);
        setRmReworkItems(Array.isArray(rmRwRes) ? rmRwRes : []);
        if (cfgRes.v2Enabled) {
          const rwRes = await apiRequest<ReworkCycleItem[]>('/api/v1/vendor-requests/rework-cycles').catch(() => []);
          setReworkCycles(Array.isArray(rwRes) ? rwRes : []);
        } else {
          setReworkCycles([]);
        }
        if (cfgRes.canEditSettings) {
          const [anRes, smbRes] = await Promise.all([
            apiRequest<VendorAnomalyItem[]>('/api/v1/vendor-requests/anomalies').catch(() => []),
            apiRequest<SingleMixedBatchItem[]>('/api/v1/vendor-requests/single-mixed-batches').catch(() => []),
          ]);
          setAnomalies(Array.isArray(anRes) ? anRes : []);
          setSingleMixedBatches(Array.isArray(smbRes) ? smbRes : []);
        } else {
          setAnomalies([]);
          setSingleMixedBatches([]);
        }
      } catch (cfgErr) {
        const msg = cfgErr instanceof Error ? cfgErr.message : 'Failed to load vendor request configuration';
        setConfigLoaded(false);
        setConfigError(msg);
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

  const handleToggleProductionQc = async (nextEnabled: boolean) => {
    if (!config.canEditSettings) return;
    setSavingToggle(true);
    setError(null);
    setMessage(null);
    try {
      const res = await apiRequest<{ productionQcEnabled: boolean; qcMode: 'RM' | 'PRODUCTION' }>(
        '/api/v1/vendor-requests/settings',
        {
          method: 'PUT',
          body: { productionQcEnabled: nextEnabled },
        },
      );
      setConfig((prev) => ({
        ...prev,
        productionQcEnabled: res.productionQcEnabled,
        qcMode: res.qcMode,
      }));
      setMessage(
        res.productionQcEnabled
          ? 'Production QC switched ON for new requests: QC is performed in Production.'
          : 'Production QC switched OFF for new requests: QC is performed in RM and Production reads the result.',
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to update Production QC switch');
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

  const singleBatchKey = (batch: SingleMixedBatchItem) => `${batch.vendorMarkId}::${batch.dcItemId || ''}`;

  const handleToggleFailedSerial = (batchKey: string, pieceOperationId: string, checked: boolean) => {
    setSelectedFailedOps((prev) => {
      const current = prev[batchKey] || [];
      if (checked) {
        return current.includes(pieceOperationId) ? prev : { ...prev, [batchKey]: [...current, pieceOperationId] };
      }
      return { ...prev, [batchKey]: current.filter((id) => id !== pieceOperationId) };
    });
  };

  const handleResolveSingleBatch = async (batch: SingleMixedBatchItem) => {
    const key = singleBatchKey(batch);
    const failedIds = selectedFailedOps[key] || [];
    if (failedIds.length !== batch.rmRejectedDelta) {
      setError(`Select exactly ${batch.rmRejectedDelta} failed serial(s) (currently ${failedIds.length} selected).`);
      return;
    }
    setResolvingSingleMarkId(key);
    setError(null);
    setMessage(null);
    try {
      await apiRequest(`/api/v1/vendor-requests/${batch.vendorMarkId}/resolve-single-batch`, {
        method: 'POST',
        body: {
          dcItemId: batch.dcItemId || undefined,
          failedPieceOperationIds: failedIds,
          reason: (singleBatchReasons[key] || '').trim() || undefined,
        },
      });
      setMessage(
        `Applied SINGLE RM QC batch: ${batch.rmPassedDelta} passed to Waiting Hall, ${batch.rmRejectedDelta} rejected to Attention.`,
      );
      setSelectedFailedOps((prev) => {
        const copy = { ...prev };
        delete copy[key];
        return copy;
      });
      setSingleBatchReasons((prev) => {
        const copy = { ...prev };
        delete copy[key];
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
              ? 'RM Vendor DC Requests are enabled. DCs are raised in RM Vendor DC Info and linked back automatically by requestId.'
              : configError
                ? 'Vendor request configuration could not be loaded.'
                : 'Track vendor requests, DCs, and RM attention items.'}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-3">
          {configLoaded && config.canEditSettings && (
            <div className="flex flex-col items-end gap-1">
              <div className="flex items-center gap-2.5 px-3 py-2 rounded border border-slate-200 bg-white text-sm">
                <span className="text-xs font-medium text-slate-700">Production QC:</span>
                <button
                  type="button"
                  role="switch"
                  aria-checked={Boolean(config.productionQcEnabled)}
                  aria-label="Production QC switch"
                  disabled={savingToggle}
                  onClick={() => void handleToggleProductionQc(!config.productionQcEnabled)}
                  className={`relative inline-flex h-6 w-11 items-center rounded-full transition-colors disabled:opacity-50 ${
                    config.productionQcEnabled ? 'bg-indigo-600' : 'bg-slate-300'
                  }`}
                >
                  <span
                    className={`inline-block h-4 w-4 transform rounded-full bg-white transition-transform ${
                      config.productionQcEnabled ? 'translate-x-6' : 'translate-x-1'
                    }`}
                  />
                </button>
                <span
                  className={`px-2 py-0.5 rounded text-xs font-semibold ${
                    config.productionQcEnabled
                      ? 'bg-indigo-100 text-indigo-800'
                      : 'bg-slate-100 text-slate-700'
                  }`}
                >
                  {config.productionQcEnabled ? 'ON' : 'OFF'}
                </span>
              </div>
              <p className="text-[11px] text-slate-500 max-w-md text-right">
                <span className="font-medium text-slate-700">Applies to new requests only — existing rows keep their value.</span>{' '}
                {config.productionQcEnabled
                  ? 'ON: QC in Production.'
                  : 'OFF: QC in RM, Production reads the result.'}
              </p>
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
                <th className="px-3 py-2 text-left">Prod QC</th>
                {config.v2Enabled && <th className="px-3 py-2 text-left">Rework</th>}
                <th className="px-3 py-2 text-left">Send Status</th>
                <th className="px-3 py-2 text-left">Status</th>
                <th className="px-3 py-2 text-left">DC Number(s)</th>
                <th className="px-3 py-2 text-left">Request ID</th>
                <th className="px-3 py-2 text-left">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {marks.map((m) => {
                const hasLines = Boolean(m.dcLines && m.dcLines.length > 0);
                const isExpanded = Boolean(expandedMarkIds[m.id]);
                const colSpan = config.v2Enabled ? 18 : 17;
                return (
                <Fragment key={m.id}>
                <tr className="hover:bg-slate-50">
                  <td className="px-3 py-2 font-mono">
                    {hasLines && (
                      <button
                        type="button"
                        onClick={() => setExpandedMarkIds((prev) => ({ ...prev, [m.id]: !prev[m.id] }))}
                        className="mr-1.5 text-slate-500 hover:text-slate-900"
                        title="Toggle DC lines"
                      >
                        {isExpanded ? '▾' : '▸'}
                      </button>
                    )}
                    {m.scNumber}
                  </td>
                  <td className="px-3 py-2 font-mono">{m.poNumber || '-'}</td>
                  <td className="px-3 py-2">{m.productName}</td>
                  <td className="px-3 py-2">{m.operationName}</td>
                  <td className="px-3 py-2">
                    <div>{m.vendorName}</div>
                    {m.vendorChanged && m.vendorChangeNote && (
                      <div className="mt-0.5 inline-block px-1.5 py-0.5 rounded bg-amber-100 text-amber-800 text-[10px] font-semibold">
                        {m.vendorChangeNote}
                      </div>
                    )}
                  </td>
                  <td className="px-3 py-2 text-right font-semibold">{m.quantity}</td>
                  <td className="px-3 py-2 text-right">
                    {m.waitingForDcQty > 0 ? (
                      <span className="font-semibold text-amber-700">{m.waitingForDcQty}</span>
                    ) : (
                      m.waitingForDcQty
                    )}
                  </td>
                  <td className="px-3 py-2 text-right">{m.atVendorQty}</td>
                  <td className="px-3 py-2 text-right">{m.returnedQty}</td>
                  <td className="px-3 py-2 text-right">{m.cancelledQty}</td>
                  <td className="px-3 py-2">
                    {(() => {
                      const badge = formatQcSwitchBadge(m);
                      return badge ? (
                        <span
                          className={`inline-block px-1.5 py-0.5 rounded text-[10px] font-semibold ${badge.cls}`}
                          title={badge.title}
                        >
                          {badge.label}
                        </span>
                      ) : (
                        '-'
                      );
                    })()}
                  </td>
                  {config.v2Enabled && (
                    <td className="px-3 py-2 text-[11px]">
                      <div className="space-y-0.5">
                        {m.reworkInRm && (
                          <span className="inline-block px-1.5 py-0.5 rounded bg-orange-100 text-orange-800 text-[10px] font-semibold">
                            Rework in RM
                          </span>
                        )}
                        {(m.reworkOpenCount ?? 0) > 0 && (
                          <span className="inline-block px-1.5 py-0.5 rounded bg-orange-100 text-orange-800 text-[10px] font-semibold">
                            {m.reworkOpenCount} open rework
                          </span>
                        )}
                        {m.reworkDcNumbers && (
                          <div className="font-mono text-[10px] text-slate-700">
                            RW: {m.reworkDcNumbers}
                          </div>
                        )}
                        {m.reworkVendorChangeNote && (
                          <div className="inline-block px-1.5 py-0.5 rounded bg-amber-100 text-amber-800 text-[10px] font-semibold">
                            {m.reworkVendorChangeNote}
                          </div>
                        )}
                        {!m.reworkInRm && (m.reworkOpenCount ?? 0) === 0 && !m.reworkDcNumbers && !m.reworkVendorChangeNote && '-'}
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
                  <td className="px-3 py-2 font-mono">
                    {hasLines ? (
                      <div className="space-y-0.5">
                        <div className="flex flex-wrap gap-1">
                          {m.dcLines!.map((dl) => (
                            <span
                              key={dl.dcItemId}
                              className="px-1.5 py-0.5 rounded bg-slate-100 text-slate-800 text-[10px] font-semibold"
                              title={`Qty ${dl.quantity} · Returned ${dl.returnedQty} · ${dl.dcStatus || ''}`}
                            >
                              {dl.dcNumber} ({dl.quantity})
                            </span>
                          ))}
                        </div>
                        {m.waitingForDcQty > 0 && (
                          <div className="text-[10px] font-sans font-semibold text-amber-700">
                            Pending: {m.waitingForDcQty}
                          </div>
                        )}
                      </div>
                    ) : (
                      m.dcNumbers || '-'
                    )}
                  </td>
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
                {hasLines && isExpanded && (
                  <tr className="bg-slate-50/70">
                    <td colSpan={colSpan} className="px-6 py-2.5">
                      <table className="min-w-full text-[11px] bg-white border border-slate-200 rounded">
                        <thead className="bg-slate-100 text-slate-600">
                          <tr>
                            <th className="px-2.5 py-1.5 text-left">DC Number</th>
                            <th className="px-2.5 py-1.5 text-left">Vendor</th>
                            <th className="px-2.5 py-1.5 text-right">Qty</th>
                            <th className="px-2.5 py-1.5 text-left">DC Status</th>
                            <th className="px-2.5 py-1.5 text-right">Returned</th>
                            <th className="px-2.5 py-1.5 text-right">QC Pending</th>
                            <th className="px-2.5 py-1.5 text-right">QC Passed</th>
                            <th className="px-2.5 py-1.5 text-right">QC Rejected</th>
                            <th className="px-2.5 py-1.5 text-left">Admin Closure</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-slate-100">
                          {m.dcLines!.map((dl) => (
                            <tr key={dl.dcItemId}>
                              <td className="px-2.5 py-1 font-mono font-semibold">{dl.dcNumber}</td>
                              <td className="px-2.5 py-1">
                                {dl.vendorName || m.vendorName}
                                {dl.vendorChangedFrom && (
                                  <span className="ml-1.5 px-1.5 py-0.5 rounded bg-amber-100 text-amber-800 text-[10px] font-semibold">
                                    Vendor changed from {dl.vendorChangedFrom} to {dl.vendorName}
                                  </span>
                                )}
                              </td>
                              <td className="px-2.5 py-1 text-right font-semibold">{dl.quantity}</td>
                              <td className="px-2.5 py-1">
                                <div>{dl.dcStatus || '-'}</div>
                                <span
                                  className={`mt-0.5 inline-block px-1.5 py-0.5 rounded text-[10px] font-semibold ${
                                    dl.dcLineClosed === true
                                      ? 'bg-emerald-100 text-emerald-800'
                                      : 'bg-slate-100 text-slate-600'
                                  }`}
                                >
                                  {dl.dcLineClosed === true ? 'Closed' : 'Open'}
                                </span>
                              </td>
                              <td className="px-2.5 py-1 text-right">
                                <div>{dl.returnedQty}</div>
                                {dl.actualReceivedQty != null && dl.actualReceivedQty !== dl.returnedQty && (
                                  <div className="text-[10px] text-slate-500">Act: {dl.actualReceivedQty}</div>
                                )}
                              </td>
                              <td className="px-2.5 py-1 text-right">{dl.qcPendingQty}</td>
                              <td className="px-2.5 py-1 text-right text-emerald-700">{dl.qcPassedQty}</td>
                              <td className="px-2.5 py-1 text-right text-rose-700">{dl.qcRejectedQty}</td>
                              <td className="px-2.5 py-1 text-[10px]">
                                {dl.adminClosed ? (
                                  <div className="space-y-0.5 text-amber-900">
                                    <span className="inline-block px-1.5 py-0.5 rounded bg-amber-100 text-amber-800 font-semibold">
                                      Admin Closed: {dl.adminClosedQty ?? 0}
                                    </span>
                                    {dl.adminClosedBy && <div>By: {dl.adminClosedBy}</div>}
                                    {dl.adminClosedAt && (
                                      <div className="text-slate-500">
                                        {new Date(dl.adminClosedAt).toLocaleString()}
                                      </div>
                                    )}
                                    {dl.adminCloseReason && (
                                      <div className="text-slate-700 max-w-[200px]">
                                        Why: {dl.adminCloseReason}
                                      </div>
                                    )}
                                  </div>
                                ) : (
                                  <span className="text-slate-400">-</span>
                                )}
                              </td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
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
                    {rc.reworkVendorChanged && rc.reworkVendorChangeNote && (
                      <div className="mt-0.5 inline-block px-1.5 py-0.5 rounded bg-amber-100 text-amber-800 text-[10px] font-semibold">
                        {rc.reworkVendorChangeNote}
                      </div>
                    )}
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

      {rmReworkItems.length > 0 && (
        <div className="bg-white rounded border border-slate-200 overflow-x-auto">
          <div className="px-4 py-3 border-b bg-slate-50 flex flex-wrap items-center justify-between gap-2">
            <span className="font-semibold text-sm text-slate-900">
              RM Rework (OFF mode — read-only, {rmReworkItems.length})
            </span>
            <span className="text-[11px] text-slate-500">
              QC is owned by RM in OFF mode. No Production QC actions are shown here.
            </span>
          </div>
          <table className="min-w-full divide-y divide-slate-200 text-xs">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-3 py-2 text-left">SC / Product</th>
                <th className="px-3 py-2 text-left">Operation</th>
                <th className="px-3 py-2 text-left">DC / Line</th>
                <th className="px-3 py-2 text-left">Vendor</th>
                <th className="px-3 py-2 text-left">Cycle</th>
                <th className="px-3 py-2 text-left">Serials</th>
                <th className="px-3 py-2 text-left">Rework DC</th>
                <th className="px-3 py-2 text-left">Return / RM QC</th>
                <th className="px-3 py-2 text-left">Status</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {rmReworkItems.map((item) => (
                <tr key={item.id} className="hover:bg-slate-50">
                  <td className="px-3 py-2">
                    <div className="font-mono font-semibold">{item.scNumber}</div>
                    <div className="text-slate-600">{item.productName}</div>
                  </td>
                  <td className="px-3 py-2">{item.operationName}</td>
                  <td className="px-3 py-2 font-mono text-[11px]">
                    <div>{item.originalDcNumber || '-'}</div>
                    {item.rmReworkItemId && <div className="text-[10px] text-slate-400">{item.rmReworkItemId}</div>}
                  </td>
                  <td className="px-3 py-2">{item.reworkVendorName || item.originalVendorName}</td>
                  <td className="px-3 py-2 font-semibold">#{item.cycleNo}</td>
                  <td className="px-3 py-2 font-mono text-[11px] text-slate-600">
                    {item.pieceSerials.length > 0 ? item.pieceSerials.join(', ') : '-'}
                  </td>
                  <td className="px-3 py-2 font-mono">{item.reworkDcNumber || '-'}</td>
                  <td className="px-3 py-2 text-[11px]">
                    <div>Ret: {item.returnedQty} / {item.quantity}</div>
                    <div>P: {item.qcPassedQty} / R: {item.qcRejectedQty} / Pend: {item.qcPendingQty}</div>
                  </td>
                  <td className="px-3 py-2">
                    <span
                      className={`px-1.5 py-0.5 rounded text-[10px] font-semibold ${
                        item.status === 'CLOSED_NO_REWORK'
                          ? 'bg-amber-100 text-amber-800'
                          : item.status === 'PASSED' || item.status === 'MARKED_OKAY'
                            ? 'bg-emerald-100 text-emerald-800'
                            : 'bg-slate-100 text-slate-800'
                      }`}
                    >
                      {item.status}
                    </span>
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
              const key = singleBatchKey(batch);
              const selected = selectedFailedOps[key] || [];
              return (
                <div key={key} className="bg-white border border-orange-100 rounded p-3 text-xs space-y-2">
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
                      {batch.dcItemId && <span className="ml-1 font-mono text-[10px] text-slate-400">[{batch.dcItemId}]</span>}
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
                            onChange={(e) => handleToggleFailedSerial(key, p.pieceOperationId, e.target.checked)}
                          />
                          {p.serialNumber}
                        </label>
                      );
                    })}
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    <input
                      type="text"
                      value={singleBatchReasons[key] || ''}
                      onChange={(e) => setSingleBatchReasons((prev) => ({ ...prev, [key]: e.target.value }))}
                      placeholder="Optional rejection/resolution note..."
                      className="flex-1 min-w-[240px] border border-slate-300 rounded px-2.5 py-1.5 text-xs"
                    />
                    <button
                      type="button"
                      disabled={resolvingSingleMarkId === key || selected.length !== batch.rmRejectedDelta}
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

      {config.canEditSettings && anomalies.length > 0 && (
        <div className="bg-amber-50 border border-amber-200 rounded p-4 space-y-2">
          <h2 className="font-semibold text-amber-900 text-sm">
            Return, Poll &amp; Verdict Anomalies ({anomalies.length})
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
                {an.lastPollError && (
                  <div className="text-rose-700 font-medium">
                    Poll error: {an.lastPollError}
                    {an.lastPollErrorAt ? ` (${new Date(an.lastPollErrorAt).toLocaleString()})` : ''}
                  </div>
                )}
                {an.returnAnomaly && (
                  <div className="text-rose-700 font-medium">Return anomaly: {an.returnAnomaly}</div>
                )}
                {an.verdictSendStatus === 'SENT' && an.verdictSendError ? (
                  <div className="text-amber-800">
                    Verdict warning (<strong>SENT</strong>): {an.verdictSendError}
                  </div>
                ) : an.verdictSendStatus && (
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
      <VendorReportsPanel />
    </div>
  );
}
