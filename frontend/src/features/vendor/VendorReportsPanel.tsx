import { useEffect, useState } from 'react';
import { apiRequest, buildApiUrl, getAccessToken } from '@/lib/api/client';

type ReportTab = 'piece-history' | 'vendor-rejections' | 'pending-with-vendor';

interface PieceHistoryRow {
  serialNumber: string;
  scNumber: string;
  poNumber: string;
  productName: string;
  operationName: string;
  vendorName: string;
  dcNumber: string;
  dcItemId: string;
  qcMode: string;
  verdict: string;
  rmVerdictAction: string;
  pmDisposition: string;
  submittedAt: string | null;
  reworkCycleCount: number;
  reworkStatuses: string;
  pieceOpStatus: string;
  pieceStatus: string;
  remark: string;
}

interface VendorRejectionRow {
  vendorId: string;
  vendorName: string;
  operationName: string;
  totalSent: number;
  totalReturned: number;
  passedQty: number;
  rejectedQty: number;
  rejectionPct: number;
  reworkCycleCount: number;
  closedNoReworkCount: number;
}

interface PendingWithVendorRow {
  vendorMarkId: string;
  scNumber: string;
  poNumber: string;
  productName: string;
  operationName: string;
  vendorName: string;
  dcNumbers: string;
  sentAt: string;
  daysPending: number;
  totalQty: number;
  waitingForDcQty: number;
  atVendorQty: number;
  returnedQty: number;
  reworkOpenCount: number;
  status: string;
}

export function VendorReportsPanel() {
  const [tab, setTab] = useState<ReportTab>('pending-with-vendor');
  const [scFilter, setScFilter] = useState('');
  const [searchFilter, setSearchFilter] = useState('');
  const [minDaysFilter, setMinDaysFilter] = useState('');
  const [fromDate, setFromDate] = useState('');
  const [toDate, setToDate] = useState('');
  const [pieceRows, setPieceRows] = useState<PieceHistoryRow[]>([]);
  const [rejectionRows, setRejectionRows] = useState<VendorRejectionRow[]>([]);
  const [pendingRows, setPendingRows] = useState<PendingWithVendorRow[]>([]);
  const [loading, setLoading] = useState(false);
  const [exporting, setExporting] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  const buildQuery = (activeTab: ReportTab): string => {
    const p = new URLSearchParams();
    if (activeTab === 'piece-history') {
      if (scFilter.trim()) p.set('scNumber', scFilter.trim());
      if (searchFilter.trim()) p.set('search', searchFilter.trim());
    } else if (activeTab === 'vendor-rejections') {
      if (fromDate) p.set('fromDate', fromDate);
      if (toDate) p.set('toDate', toDate);
    } else {
      if (scFilter.trim()) p.set('scNumber', scFilter.trim());
      if (minDaysFilter.trim()) p.set('minDays', minDaysFilter.trim());
    }
    const s = p.toString();
    return s ? `?${s}` : '';
  };

  const loadReport = async (activeTab: ReportTab) => {
    setLoading(true);
    setErr(null);
    try {
      const q = buildQuery(activeTab);
      if (activeTab === 'piece-history') {
        const res = await apiRequest<PieceHistoryRow[]>(`/api/v1/vendor-reports/piece-history${q}`);
        setPieceRows(Array.isArray(res) ? res : []);
      } else if (activeTab === 'vendor-rejections') {
        const res = await apiRequest<VendorRejectionRow[]>(`/api/v1/vendor-reports/vendor-rejections${q}`);
        setRejectionRows(Array.isArray(res) ? res : []);
      } else {
        const res = await apiRequest<PendingWithVendorRow[]>(`/api/v1/vendor-reports/pending-with-vendor${q}`);
        setPendingRows(Array.isArray(res) ? res : []);
      }
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Failed to load vendor report');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadReport(tab);
  }, [tab]);

  const handleExport = async () => {
    setExporting(true);
    setErr(null);
    try {
      const token = getAccessToken();
      const q = buildQuery(tab);
      const res = await fetch(buildApiUrl(`/api/v1/vendor-reports/${tab}/export${q}`), {
        headers: token ? { Authorization: `Bearer ${token}` } : {},
      });
      if (!res.ok) {
        throw new Error(`Export failed (${res.status})`);
      }
      const blob = await res.blob();
      const url = window.URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download =
        tab === 'piece-history'
          ? 'vendor-piece-history.xlsx'
          : tab === 'vendor-rejections'
            ? 'vendor-rejection-report.xlsx'
            : 'pending-with-vendor.xlsx';
      document.body.appendChild(a);
      a.click();
      a.remove();
      window.URL.revokeObjectURL(url);
    } catch (e) {
      setErr(e instanceof Error ? e.message : 'Excel export failed');
    } finally {
      setExporting(false);
    }
  };

  return (
    <div className="bg-white rounded border border-slate-200 overflow-hidden">
      <div className="px-4 py-3 border-b bg-slate-50 flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-2">
          <span className="font-semibold text-sm text-slate-900 mr-2">Vendor Reports</span>
          {(
            [
              ['pending-with-vendor', 'Pending with Vendor (Days)'],
              ['vendor-rejections', 'Vendor Rejections'],
              ['piece-history', 'Per-Piece History'],
            ] as const
          ).map(([id, label]) => (
            <button
              key={id}
              type="button"
              onClick={() => setTab(id)}
              className={`px-2.5 py-1 rounded text-xs font-medium ${
                tab === id
                  ? 'bg-slate-800 text-white'
                  : 'bg-white border border-slate-300 text-slate-700 hover:bg-slate-100'
              }`}
            >
              {label}
            </button>
          ))}
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {tab !== 'vendor-rejections' && (
            <input
              type="text"
              value={scFilter}
              onChange={(e) => setScFilter(e.target.value)}
              placeholder="SC number"
              className="border border-slate-300 rounded px-2 py-1 text-xs w-28"
            />
          )}
          {tab === 'piece-history' && (
            <input
              type="text"
              value={searchFilter}
              onChange={(e) => setSearchFilter(e.target.value)}
              placeholder="Serial / product / DC"
              className="border border-slate-300 rounded px-2 py-1 text-xs w-40"
            />
          )}
          {tab === 'pending-with-vendor' && (
            <input
              type="number"
              min={0}
              value={minDaysFilter}
              onChange={(e) => setMinDaysFilter(e.target.value)}
              placeholder="Min days"
              className="border border-slate-300 rounded px-2 py-1 text-xs w-24"
            />
          )}
          {tab === 'vendor-rejections' && (
            <>
              <input
                type="date"
                value={fromDate}
                onChange={(e) => setFromDate(e.target.value)}
                className="border border-slate-300 rounded px-2 py-1 text-xs"
              />
              <input
                type="date"
                value={toDate}
                onChange={(e) => setToDate(e.target.value)}
                className="border border-slate-300 rounded px-2 py-1 text-xs"
              />
            </>
          )}
          <button
            type="button"
            onClick={() => void loadReport(tab)}
            className="px-2.5 py-1 rounded bg-slate-700 text-white text-xs hover:bg-slate-600"
          >
            Apply
          </button>
          <button
            type="button"
            disabled={exporting}
            onClick={() => void handleExport()}
            className="px-2.5 py-1 rounded bg-emerald-700 text-white text-xs font-semibold hover:bg-emerald-600 disabled:opacity-50"
          >
            {exporting ? 'Exporting...' : 'Export Excel'}
          </button>
        </div>
      </div>

      {err && <div className="px-4 py-2 text-xs text-rose-700 bg-rose-50 border-b border-rose-200">{err}</div>}

      <div className="overflow-x-auto">
        {loading ? (
          <div className="p-4 text-xs text-slate-500">Loading report...</div>
        ) : tab === 'pending-with-vendor' ? (
          <table className="min-w-full divide-y divide-slate-200 text-xs">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-3 py-2 text-left">SC / PO</th>
                <th className="px-3 py-2 text-left">Product / Operation</th>
                <th className="px-3 py-2 text-left">Vendor</th>
                <th className="px-3 py-2 text-left">DC Number(s)</th>
                <th className="px-3 py-2 text-right">Days</th>
                <th className="px-3 py-2 text-right">Total</th>
                <th className="px-3 py-2 text-right">Waiting DC</th>
                <th className="px-3 py-2 text-right">At Vendor</th>
                <th className="px-3 py-2 text-right">Returned</th>
                <th className="px-3 py-2 text-right">Open Rework</th>
                <th className="px-3 py-2 text-left">Status</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {pendingRows.length === 0 ? (
                <tr>
                  <td colSpan={11} className="p-4 text-slate-500">No pending vendor items found.</td>
                </tr>
              ) : (
                pendingRows.map((r) => (
                  <tr key={r.vendorMarkId} className="hover:bg-slate-50">
                    <td className="px-3 py-2 font-mono">
                      <div>{r.scNumber}</div>
                      <div className="text-[10px] text-slate-400">{r.poNumber || '-'}</div>
                    </td>
                    <td className="px-3 py-2">
                      <div>{r.productName}</div>
                      <div className="text-[10px] text-slate-500">{r.operationName}</div>
                    </td>
                    <td className="px-3 py-2">{r.vendorName}</td>
                    <td className="px-3 py-2 font-mono">{r.dcNumbers || '-'}</td>
                    <td className="px-3 py-2 text-right font-semibold text-amber-800">{r.daysPending}</td>
                    <td className="px-3 py-2 text-right">{r.totalQty}</td>
                    <td className="px-3 py-2 text-right">{r.waitingForDcQty}</td>
                    <td className="px-3 py-2 text-right">{r.atVendorQty}</td>
                    <td className="px-3 py-2 text-right">{r.returnedQty}</td>
                    <td className="px-3 py-2 text-right">{r.reworkOpenCount}</td>
                    <td className="px-3 py-2">{r.status}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        ) : tab === 'vendor-rejections' ? (
          <table className="min-w-full divide-y divide-slate-200 text-xs">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-3 py-2 text-left">Vendor</th>
                <th className="px-3 py-2 text-left">Operation</th>
                <th className="px-3 py-2 text-right">Total Sent</th>
                <th className="px-3 py-2 text-right">Returned</th>
                <th className="px-3 py-2 text-right">Passed</th>
                <th className="px-3 py-2 text-right">Rejected</th>
                <th className="px-3 py-2 text-right">Rejection %</th>
                <th className="px-3 py-2 text-right">Rework Cycles</th>
                <th className="px-3 py-2 text-right">Closed No Rework</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {rejectionRows.length === 0 ? (
                <tr>
                  <td colSpan={9} className="p-4 text-slate-500">No vendor rejection data found.</td>
                </tr>
              ) : (
                rejectionRows.map((r) => (
                  <tr key={`${r.vendorId}-${r.operationName}`} className="hover:bg-slate-50">
                    <td className="px-3 py-2 font-medium">{r.vendorName}</td>
                    <td className="px-3 py-2">{r.operationName}</td>
                    <td className="px-3 py-2 text-right">{r.totalSent}</td>
                    <td className="px-3 py-2 text-right">{r.totalReturned}</td>
                    <td className="px-3 py-2 text-right text-emerald-700">{r.passedQty}</td>
                    <td className="px-3 py-2 text-right text-rose-700 font-semibold">{r.rejectedQty}</td>
                    <td className="px-3 py-2 text-right">{r.rejectionPct}%</td>
                    <td className="px-3 py-2 text-right">{r.reworkCycleCount}</td>
                    <td className="px-3 py-2 text-right">{r.closedNoReworkCount}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-xs">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-3 py-2 text-left">Serial</th>
                <th className="px-3 py-2 text-left">SC / Product</th>
                <th className="px-3 py-2 text-left">Operation</th>
                <th className="px-3 py-2 text-left">Vendor / DC</th>
                <th className="px-3 py-2 text-left">Mode / Verdict</th>
                <th className="px-3 py-2 text-left">Disposition</th>
                <th className="px-3 py-2 text-left">Rework</th>
                <th className="px-3 py-2 text-left">Op / Piece Status</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {pieceRows.length === 0 ? (
                <tr>
                  <td colSpan={8} className="p-4 text-slate-500">No piece history rows found.</td>
                </tr>
              ) : (
                pieceRows.map((r, i) => (
                  <tr key={`${r.serialNumber}-${r.operationName}-${i}`} className="hover:bg-slate-50">
                    <td className="px-3 py-2 font-mono font-semibold">{r.serialNumber}</td>
                    <td className="px-3 py-2">
                      <div className="font-mono">{r.scNumber}</div>
                      <div className="text-[10px] text-slate-500">{r.productName}</div>
                    </td>
                    <td className="px-3 py-2">{r.operationName}</td>
                    <td className="px-3 py-2">
                      <div>{r.vendorName}</div>
                      <div className="text-[10px] font-mono text-slate-400">{r.dcNumber || '-'}</div>
                    </td>
                    <td className="px-3 py-2">
                      <div>{r.qcMode || '-'}</div>
                      <div className={r.verdict === 'PASS' ? 'text-emerald-700 font-semibold' : r.verdict === 'FAIL' ? 'text-rose-700 font-semibold' : ''}>
                        {r.verdict || '-'}
                      </div>
                    </td>
                    <td className="px-3 py-2">{r.pmDisposition || r.rmVerdictAction || '-'}</td>
                    <td className="px-3 py-2">
                      {r.reworkCycleCount > 0 ? `${r.reworkCycleCount} (${r.reworkStatuses})` : '-'}
                    </td>
                    <td className="px-3 py-2 text-[10px]">
                      <div>{r.pieceOpStatus}</div>
                      <div className="text-slate-400">{r.pieceStatus}</div>
                    </td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        )}
      </div>
    </div>
  );
}
