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
}

interface VendorRequestConfig {
  enabled: boolean;
  singleVerification: boolean;
  canEditSettings: boolean;
}

function formatMarkStatus(status: string): string {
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
  });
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
      const [dcRes, attRes, marksRes, cfgRes] = await Promise.all([
        vendorApi.listDcs({ page: 0, size: 50 }),
        vendorApi.getAttention(),
        apiRequest<{ items: VendorMarkItem[] }>('/api/v1/vendor-marks?page=0&size=50').catch(() => ({ items: [] })),
        apiRequest<VendorRequestConfig>('/api/v1/vendor-requests/config').catch(() => ({
          enabled: false,
          singleVerification: true,
          canEditSettings: false,
        })),
      ]);
      setDcs(dcRes.content || []);
      setAttention(attRes || []);
      setMarks(marksRes.items || []);
      setConfig(cfgRes);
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
      setMessage(`Single verification turned ${res.singleVerification ? 'ON (SINGLE)' : 'OFF (DUAL)'} for new requests.`);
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
            {config.enabled
              ? 'RM Vendor DC Requests are enabled. DCs are raised in RM Vendor DC Info and linked back by requestId.'
              : 'Create manual vendor DCs with quantity blocking and track RM attention items.'}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-3">
          <div className="flex items-center gap-2 px-3 py-2 rounded border border-slate-200 bg-white text-sm">
            <label className="flex items-center gap-2 font-medium text-slate-700 cursor-pointer">
              <input
                type="checkbox"
                checked={config.singleVerification}
                disabled={!config.canEditSettings || savingToggle}
                onChange={(e) => void handleToggleSingleVerification(e.target.checked)}
              />
              Single verification
            </label>
            <span className="px-2 py-0.5 rounded text-xs font-semibold bg-slate-100 text-slate-700">
              {config.singleVerification ? 'SINGLE' : 'DUAL'}
            </span>
            {!config.canEditSettings && (
              <span className="text-[11px] text-slate-400">(Admin only)</span>
            )}
          </div>
          <button onClick={() => void load()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
            Refresh
          </button>
        </div>
      </div>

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
                  <td className="px-3 py-2">{formatMarkStatus(m.status)}</td>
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

      {!config.enabled && (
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
