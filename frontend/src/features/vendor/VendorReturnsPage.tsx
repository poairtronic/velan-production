import { useEffect, useState } from 'react';
import { InwardCandidate, vendorApi, VendorDcSummary } from '@/lib/api/types/vendor';

export function VendorReturnsPage() {
  const [dcs, setDcs] = useState<VendorDcSummary[]>([]);
  const [selectedDcId, setSelectedDcId] = useState<string | null>(null);
  const [candidates, setCandidates] = useState<InwardCandidate[]>([]);
  const [selectedPieceIds, setSelectedPieceIds] = useState<string[]>([]);
  const [shortCloseReason, setShortCloseReason] = useState('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const loadDcs = async () => {
    setLoading(true);
    setError(null);
    try {
      const res = await vendorApi.listDcs({ page: 0, size: 50 });
      setDcs(res.content || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load vendor DCs');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadDcs();
  }, []);

  const loadCandidates = async (dcId: string) => {
    setSelectedDcId(dcId);
    setSelectedPieceIds([]);
    setError(null);
    try {
      const data = await vendorApi.getInwardCandidates(dcId);
      setCandidates(data || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load inward candidates');
    }
  };

  const togglePiece = (pieceId: string) => {
    setSelectedPieceIds((prev) => (prev.includes(pieceId) ? prev.filter((x) => x !== pieceId) : [...prev, pieceId]));
  };

  const handleInward = async () => {
    if (!selectedDcId || selectedPieceIds.length === 0) {
      setError('Select a DC and at least one serial to tag at inward.');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      await vendorApi.inwardTagSerials(selectedDcId, selectedPieceIds, crypto.randomUUID());
      setMessage(`Tagged ${selectedPieceIds.length} serial(s) at inward (sent to QC).`);
      setSelectedPieceIds([]);
      await loadCandidates(selectedDcId);
      await loadDcs();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Inward tagging failed');
    }
  };

  const handleShortClose = async (dcId: string) => {
    if (shortCloseReason.trim().length < 10) {
      setError('Short-close reason must be at least 10 characters.');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      await vendorApi.shortCloseDc(dcId, shortCloseReason.trim(), crypto.randomUUID());
      setMessage('DC short-closed.');
      setShortCloseReason('');
      await loadDcs();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Short-close failed');
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Vendor Returns & Inward Tagging</h1>
          <p className="text-sm text-slate-500">Tag returned serials at inward (moves to QC_PENDING) or short-close open DCs.</p>
        </div>
        <button onClick={() => void loadDcs()} className="px-4 py-2 rounded bg-slate-800 text-white text-sm">
          Refresh
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="bg-white p-4 rounded border border-slate-200">
        <input
          value={shortCloseReason}
          onChange={(e) => setShortCloseReason(e.target.value)}
          placeholder="Short-close reason (>= 10 chars)"
          className="w-full border rounded px-3 py-2 text-sm"
        />
      </div>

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
                <th className="px-4 py-3 text-left">Received / Sent</th>
                <th className="px-4 py-3 text-left">Status</th>
                <th className="px-4 py-3 text-left">Actions</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {dcs.map((dc) => (
                <tr key={dc.id} className="hover:bg-slate-50">
                  <td className="px-4 py-2 font-mono">{dc.dcNumber}</td>
                  <td className="px-4 py-2">{dc.productName || dc.scProductId}</td>
                  <td className="px-4 py-2">{dc.quantityReceived} / {dc.quantitySent}</td>
                  <td className="px-4 py-2">{dc.status}</td>
                  <td className="px-4 py-2 flex gap-2">
                    <button
                      onClick={() => void loadCandidates(dc.id)}
                      className="px-3 py-1 rounded bg-indigo-600 text-white text-xs"
                    >
                      Tag Inward
                    </button>
                    <button
                      onClick={() => void handleShortClose(dc.id)}
                      className="px-3 py-1 rounded bg-rose-600 text-white text-xs"
                    >
                      Short-Close
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>

      {selectedDcId && (
        <div className="bg-white p-4 rounded border border-slate-200 space-y-3">
          <div className="flex items-center justify-between">
            <h2 className="font-semibold text-slate-900">Inward Candidates</h2>
            <button onClick={() => void handleInward()} className="px-4 py-2 rounded bg-emerald-600 text-white text-sm">
              Confirm Inward ({selectedPieceIds.length})
            </button>
          </div>
          {candidates.length === 0 ? (
            <div className="text-sm text-slate-500">No inward candidates available for this DC.</div>
          ) : (
            <div className="grid grid-cols-2 md:grid-cols-4 gap-2">
              {candidates.map((c) => (
                <label key={c.pieceId} className="flex items-center gap-2 p-2 border rounded text-sm cursor-pointer">
                  <input
                    type="checkbox"
                    checked={selectedPieceIds.includes(c.pieceId)}
                    onChange={() => togglePiece(c.pieceId)}
                  />
                  <span className="font-mono">{c.serialNumber}</span>
                </label>
              ))}
            </div>
          )}
        </div>
      )}
    </div>
  );
}
