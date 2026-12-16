import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { BoardPieceItem, BoardStepSummary, executionApi } from '@/lib/api/types/execution';

export function PmSectionBoardPage() {
  const [date, setDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [summaries, setSummaries] = useState<BoardStepSummary[]>([]);
  const [pieces, setPieces] = useState<BoardPieceItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const loadBoard = async () => {
    setLoading(true);
    setError(null);
    try {
      const [boardRes, piecesRes] = await Promise.all([
        executionApi.getSectionBoard(date),
        executionApi.getBoardPieces({ date, page: 0, size: 25 }),
      ]);
      setSummaries(boardRes);
      setPieces(piecesRes.content || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load PM board');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadBoard();
  }, [date]);

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">PM Section Board</h1>
          <p className="text-sm text-slate-500">Live section & operation status overview.</p>
        </div>
        <div className="flex gap-2">
          <Link
            to="/execution/pm-board/controls"
            className="px-4 py-2 rounded bg-indigo-600 text-white text-sm hover:bg-indigo-500"
          >
            Operation Controls
          </Link>
          <Link
            to="/execution/waiting-queue"
            className="px-4 py-2 rounded bg-slate-800 text-white text-sm hover:bg-slate-700"
          >
            Waiting Hall
          </Link>
        </div>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}

      <div className="flex items-center gap-3 bg-white p-4 rounded border border-slate-200">
        <label className="text-sm font-medium text-slate-700">Date:</label>
        <input
          type="date"
          value={date}
          onChange={(e) => setDate(e.target.value)}
          className="border rounded px-3 py-1.5 text-sm"
        />
        <button
          onClick={() => void loadBoard()}
          className="px-3 py-1.5 rounded bg-slate-800 text-white text-sm hover:bg-slate-700"
        >
          Refresh
        </button>
      </div>

      {loading ? (
        <div className="p-6 text-sm text-slate-500">Loading board...</div>
      ) : (
        <>
          <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
            {summaries.map((s) => (
              <div key={`${s.sectionId}-${s.operationId}`} className="bg-white p-4 rounded border border-slate-200 space-y-2">
                <div className="font-semibold text-slate-900">{s.sectionName || s.sectionCode || s.sectionId}</div>
                <div className="text-sm text-slate-600">{s.operationName || s.operationCode || s.operationId}</div>
                <div className="text-xs text-slate-500 flex gap-3 pt-1">
                  <span>Waiting: {s.waitingCount ?? 0}</span>
                  <span>Ready: {s.readyCount ?? 0}</span>
                  <span>In Progress: {s.inProgressCount ?? 0}</span>
                  <span>QC: {s.qcPendingCount ?? 0}</span>
                </div>
              </div>
            ))}
          </div>

          <div className="bg-white rounded border border-slate-200 overflow-x-auto">
            <table className="min-w-full divide-y divide-slate-200 text-sm">
              <thead className="bg-slate-50">
                <tr>
                  <th className="px-4 py-3 text-left">Serial</th>
                  <th className="px-4 py-3 text-left">Product</th>
                  <th className="px-4 py-3 text-left">Operation</th>
                  <th className="px-4 py-3 text-left">Status</th>
                  <th className="px-4 py-3 text-left">Operator</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200">
                {pieces.map((p) => (
                  <tr key={p.pieceOperationId} className="hover:bg-slate-50">
                    <td className="px-4 py-2 font-mono">{p.serialNumber}</td>
                    <td className="px-4 py-2">{p.productName || p.scCode}</td>
                    <td className="px-4 py-2">{p.operationName}</td>
                    <td className="px-4 py-2">{p.status}</td>
                    <td className="px-4 py-2">{p.operatorName || '-'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
      )}
    </div>
  );
}
