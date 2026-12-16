import React, { useEffect, useState } from 'react';
import { vendorApi, VendorAttentionItem, VendorDcSummary } from '@/lib/api/types/vendor';

export function VendorDcTrackingPage() {
  const [dcs, setDcs] = useState<VendorDcSummary[]>([]);
  const [attention, setAttention] = useState<VendorAttentionItem[]>([]);
  const [scId, setScId] = useState('');
  const [scProductId, setScProductId] = useState('');
  const [snapshotStepId, setSnapshotStepId] = useState('');
  const [vendorId, setVendorId] = useState('');
  const [dcNumber, setDcNumber] = useState('');
  const [quantitySent, setQuantitySent] = useState('1');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    try {
      const [dcRes, attRes] = await Promise.all([
        vendorApi.listDcs({ page: 0, size: 50 }),
        vendorApi.getAttention(),
      ]);
      setDcs(dcRes.content || []);
      setAttention(attRes || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load vendor DCs');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, []);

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
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Vendor DC Tracking</h1>
          <p className="text-sm text-slate-500">Create manual vendor DCs with quantity blocking and track RM attention items.</p>
        </div>
        <button onClick={() => void load()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
          Refresh
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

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
