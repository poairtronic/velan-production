import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useAuth } from '@/features/iam/AuthContext';
import { apiRequest } from '@/lib/api/client';
import { qualityApi } from '@/lib/api/types/quality';

type TabKey = 'register' | 'ecr' | 'replacements';

interface ExceptionRow {
  exceptionId: string;
  pieceId: string;
  serialNumber: string;
  scNumber: string;
  productName?: string;
  operationName?: string;
  attemptNo?: number;
  status: string;
  currentDisposition?: string | null;
  disposition?: string | null;
  reason?: string | null;
  ecrStatus?: string | null;
  ecrReportNumber?: string | null;
  ecrSentAt?: string | null;
  raisedAt?: string | null;
  version: number;
}

interface EcrOutboxRow {
  id: string;
  aggregateId?: string;
  eventType?: string;
  status: string;
  attemptCount?: number;
  reportNumber?: string | null;
  lastError?: string | null;
  nextAttemptAt?: string | null;
  createdAt?: string | null;
  updatedAt?: string | null;
}

interface ReplacementRow {
  pieceId: string;
  serialNumber: string;
  rejectedSerialNumber?: string;
  scNumber: string;
  productName: string;
  lineageDepth?: number;
  executedAt?: string;
}

function formatDateTime(value?: string | null): string {
  if (!value) return '-';
  const d = new Date(value);
  return Number.isNaN(d.getTime()) ? value : d.toLocaleString();
}

function statusBadge(status?: string | null): string {
  switch ((status || '').toUpperCase()) {
    case 'OPEN':
      return 'bg-amber-100 text-amber-800 border-amber-200';
    case 'DECIDED':
      return 'bg-indigo-100 text-indigo-800 border-indigo-200';
    case 'EXECUTED':
    case 'RESOLVED':
    case 'SENT':
      return 'bg-emerald-100 text-emerald-800 border-emerald-200';
    case 'DEAD_LETTER':
    case 'AMBIGUOUS_TIMEOUT':
    case 'FAILED':
    case 'MISSING_PO':
      return 'bg-rose-100 text-rose-800 border-rose-200';
    default:
      return 'bg-slate-100 text-slate-700 border-slate-200';
  }
}

export function ExceptionsNcrPage() {
  const { user } = useAuth();
  const roles = user?.roles || [];
  const perms = user?.permissions || [];
  const canViewEcr =
    perms.includes('INTEGRATION_STATUS_VIEW') || roles.includes('ADMIN') || roles.includes('PM');
  const canRetryEcr = perms.includes('INTEGRATION_SYNC_MANAGE') || roles.includes('ADMIN');
  const canReleaseReplacement =
    perms.includes('QC_DISPOSITION_DECIDE') || roles.includes('ADMIN') || roles.includes('PM');

  const [tab, setTab] = useState<TabKey>('register');
  const [exceptions, setExceptions] = useState<ExceptionRow[]>([]);
  const [ecrEvents, setEcrEvents] = useState<EcrOutboxRow[]>([]);
  const [replacements, setReplacements] = useState<ReplacementRow[]>([]);

  const [statusFilter, setStatusFilter] = useState('');
  const [searchFilter, setSearchFilter] = useState('');
  const [ecrStatusFilter, setEcrStatusFilter] = useState('');

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  // Detail modal
  const [selectedExc, setSelectedExc] = useState<ExceptionRow | null>(null);

  // Tolerance release modal
  const [tolTarget, setTolTarget] = useState<ReplacementRow | null>(null);
  const [tolMode, setTolMode] = useState<'SAME' | 'UPLOAD_NEW'>('SAME');
  const [tolNote, setTolNote] = useState('');
  const [tolFile, setTolFile] = useState<File | null>(null);
  const [tolPreview, setTolPreview] = useState<{
    valid: boolean;
    rowCount: number;
    errorCount: number;
    rows: Array<{
      rowNumber: number;
      productCode: string;
      operationCode: string;
      parameterName: string;
      minValue: number | null;
      maxValue: number | null;
      targetValue: number | null;
      matched: boolean;
      errors: string[];
    }>;
  } | null>(null);
  const [submittingTol, setSubmittingTol] = useState(false);

  const loadAll = async () => {
    setLoading(true);
    setError(null);
    try {
      const excPromise = qualityApi.listExceptions({
        status: statusFilter || undefined,
        page: 0,
        size: 100,
      });
      const repPromise = qualityApi.listAwaitingReplacementRelease();
      const ecrPromise = canViewEcr
        ? apiRequest<{ content?: EcrOutboxRow[]; items?: EcrOutboxRow[] }>(
            `/api/v1/admin/integrations/ecr/outbox?page=0&size=50${
              ecrStatusFilter ? `&status=${encodeURIComponent(ecrStatusFilter)}` : ''
            }`,
          ).catch(() => ({ content: [] }))
        : Promise.resolve({ content: [] });

      const [excRes, repRes, ecrRes] = await Promise.all([excPromise, repPromise, ecrPromise]);

      const excList = Array.isArray(excRes)
        ? (excRes as unknown as ExceptionRow[])
        : excRes.items || [];
      setExceptions(excList);

      const repList: ReplacementRow[] = Array.isArray(repRes)
        ? repRes.map((r) => ({
            pieceId: r.pieceId,
            serialNumber: r.serialNumber,
            scNumber: r.scNumber,
            productName: r.productName,
          }))
        : (repRes.items || repRes.content || []).map((r) => ({
            pieceId: r.replacementPieceId,
            serialNumber: r.replacementSerialNumber,
            rejectedSerialNumber: r.rejectedSerialNumber,
            scNumber: r.scNumber,
            productName: r.productName,
            lineageDepth: r.lineageDepth,
            executedAt: r.executedAt,
          }));
      setReplacements(repList);

      const ecrList = ecrRes.content || (ecrRes as { items?: EcrOutboxRow[] }).items || [];
      setEcrEvents(ecrList);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load Exceptions & NCR data');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadAll();
  }, [statusFilter, ecrStatusFilter]);

  const filteredExceptions = useMemo(() => {
    const q = searchFilter.trim().toLowerCase();
    if (!q) return exceptions;
    return exceptions.filter((row) =>
      [row.serialNumber, row.scNumber, row.productName, row.operationName, row.ecrReportNumber]
        .filter(Boolean)
        .some((v) => String(v).toLowerCase().includes(q)),
    );
  }, [exceptions, searchFilter]);

  const counts = useMemo(() => {
    const open = exceptions.filter((e) => e.status === 'OPEN').length;
    const decided = exceptions.filter((e) => e.status === 'DECIDED').length;
    const executed = exceptions.filter((e) => e.status === 'EXECUTED' || e.status === 'RESOLVED').length;
    const ecrFailed = ecrEvents.filter((e) =>
      ['DEAD_LETTER', 'AMBIGUOUS_TIMEOUT', 'FAILED', 'MISSING_PO'].includes((e.status || '').toUpperCase()),
    ).length;
    return { open, decided, executed, ecrFailed };
  }, [exceptions, ecrEvents]);

  const handleRetryEcr = async (eventId: string) => {
    if (!canRetryEcr) return;
    setError(null);
    setMessage(null);
    try {
      await apiRequest(`/api/v1/admin/integrations/ecr/outbox/${eventId}/retry`, {
        method: 'POST',
        body: { reason: 'Retried from Exceptions & NCR console' },
      });
      setMessage(`Queued retry for ECR outbox event ${eventId.slice(0, 8)}….`);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to retry ECR outbox event');
    }
  };

  const handleQuickRelease = async (rep: ReplacementRow) => {
    setError(null);
    setMessage(null);
    try {
      await qualityApi.releaseReplacement(rep.pieceId, crypto.randomUUID());
      setMessage(`Released replacement piece ${rep.serialNumber} to IN_PRODUCTION.`);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Replacement release failed');
    }
  };

  const openToleranceModal = (rep: ReplacementRow) => {
    setTolTarget(rep);
    setTolMode('SAME');
    setTolNote('');
    setTolFile(null);
    setTolPreview(null);
    setError(null);
  };

  const handlePreviewTolerance = async () => {
    if (!tolTarget || !tolFile) {
      setError('Select a tolerance file to preview.');
      return;
    }
    setSubmittingTol(true);
    setError(null);
    try {
      const preview = await qualityApi.previewReplacementTolerance([tolTarget.pieceId], tolFile);
      setTolPreview(preview);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to preview tolerance file');
    } finally {
      setSubmittingTol(false);
    }
  };

  const handleConfirmToleranceRelease = async () => {
    if (!tolTarget) return;
    if (tolMode === 'UPLOAD_NEW' && (!tolFile || !tolPreview?.valid)) {
      setError('Upload and validate a tolerance file before releasing.');
      return;
    }
    setSubmittingTol(true);
    setError(null);
    setMessage(null);
    try {
      await qualityApi.releaseReplacementsWithTolerance(
        [tolTarget.pieceId],
        tolMode,
        tolNote,
        tolMode === 'UPLOAD_NEW' ? tolFile : null,
        crypto.randomUUID(),
      );
      setMessage(`Released replacement piece ${tolTarget.serialNumber} (${tolMode}).`);
      setTolTarget(null);
      await loadAll();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Replacement release failed');
    } finally {
      setSubmittingTol(false);
    }
  };

  return (
    <div className="p-6 space-y-6">
      {/* Header */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Exceptions &amp; NCR</h1>
          <p className="text-sm text-slate-500">
            Read-only NCR register, ECR outbox status/retry, and PM replacement release.
            Dispositions are handled exclusively in{' '}
            <Link to="/quality/attention" className="text-indigo-600 hover:underline font-medium">
              Attention
            </Link>
            .
          </p>
        </div>
        <button
          type="button"
          onClick={() => void loadAll()}
          className="px-4 py-2 rounded bg-slate-800 text-white text-sm hover:bg-slate-700"
        >
          Refresh
        </button>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      {/* Summary Cards */}
      <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
        <div className="bg-white rounded border border-amber-200 p-4">
          <div className="text-xs font-medium text-amber-700 uppercase">Open (In Attention)</div>
          <div className="text-2xl font-semibold text-amber-900 mt-1">{counts.open}</div>
        </div>
        <div className="bg-white rounded border border-indigo-200 p-4">
          <div className="text-xs font-medium text-indigo-700 uppercase">Decided</div>
          <div className="text-2xl font-semibold text-indigo-900 mt-1">{counts.decided}</div>
        </div>
        <div className="bg-white rounded border border-emerald-200 p-4">
          <div className="text-xs font-medium text-emerald-700 uppercase">Executed / Resolved</div>
          <div className="text-2xl font-semibold text-emerald-900 mt-1">{counts.executed}</div>
        </div>
        <div className="bg-white rounded border border-rose-200 p-4">
          <div className="text-xs font-medium text-rose-700 uppercase">ECR Attention</div>
          <div className="text-2xl font-semibold text-rose-900 mt-1">{counts.ecrFailed}</div>
        </div>
      </div>

      {/* Tabs */}
      <div className="border-b border-slate-200 flex gap-6 text-sm font-medium">
        <button
          type="button"
          onClick={() => setTab('register')}
          className={`pb-2.5 border-b-2 ${
            tab === 'register' ? 'border-indigo-600 text-indigo-700' : 'border-transparent text-slate-600 hover:text-slate-900'
          }`}
        >
          NCR Register ({exceptions.length})
        </button>
        {canViewEcr && (
          <button
            type="button"
            onClick={() => setTab('ecr')}
            className={`pb-2.5 border-b-2 ${
              tab === 'ecr' ? 'border-indigo-600 text-indigo-700' : 'border-transparent text-slate-600 hover:text-slate-900'
            }`}
          >
            ECR Outbox ({ecrEvents.length})
          </button>
        )}
        <button
          type="button"
          onClick={() => setTab('replacements')}
          className={`pb-2.5 border-b-2 ${
            tab === 'replacements' ? 'border-indigo-600 text-indigo-700' : 'border-transparent text-slate-600 hover:text-slate-900'
          }`}
        >
          Replacement Release ({replacements.length})
        </button>
      </div>

      {/* TAB 1: Read-Only NCR Register */}
      {tab === 'register' && (
        <div className="bg-white rounded border border-slate-200 overflow-hidden">
          <div className="p-4 border-b border-slate-200 flex flex-wrap gap-3 items-center">
            <select
              value={statusFilter}
              onChange={(e) => setStatusFilter(e.target.value)}
              className="border rounded px-3 py-1.5 text-sm"
            >
              <option value="">All Statuses</option>
              <option value="OPEN">OPEN</option>
              <option value="DECIDED">DECIDED</option>
              <option value="EXECUTED">EXECUTED</option>
              <option value="RESOLVED">RESOLVED</option>
            </select>
            <input
              value={searchFilter}
              onChange={(e) => setSearchFilter(e.target.value)}
              placeholder="Search serial, SC, product, ECR #..."
              className="border rounded px-3 py-1.5 text-sm w-72"
            />
          </div>
          <div className="overflow-x-auto">
            {loading ? (
              <div className="p-6 text-sm text-slate-500">Loading NCR register...</div>
            ) : filteredExceptions.length === 0 ? (
              <div className="p-6 text-sm text-slate-500">No NCR exception records found.</div>
            ) : (
              <table className="min-w-full divide-y divide-slate-200 text-sm">
                <thead className="bg-slate-50">
                  <tr>
                    <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Serial</th>
                    <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">SC / Product</th>
                    <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Operation</th>
                    <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Status</th>
                    <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Disposition</th>
                    <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">ECR</th>
                    <th className="px-4 py-3 text-right text-xs font-medium text-slate-600">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200">
                  {filteredExceptions.map((row) => (
                    <tr key={row.exceptionId} className="hover:bg-slate-50">
                      <td className="px-4 py-2.5 font-mono text-xs">{row.serialNumber}</td>
                      <td className="px-4 py-2.5 text-xs">
                        <span className="font-medium">{row.scNumber}</span>
                        {row.productName ? ` / ${row.productName}` : ''}
                      </td>
                      <td className="px-4 py-2.5 text-xs">{row.operationName || '-'}</td>
                      <td className="px-4 py-2.5">
                        <span className={`px-2 py-0.5 rounded border text-xs font-medium ${statusBadge(row.status)}`}>
                          {row.status}
                        </span>
                      </td>
                      <td className="px-4 py-2.5 text-xs text-slate-700">
                        {row.currentDisposition || row.disposition || '-'}
                      </td>
                      <td className="px-4 py-2.5">
                        <span className={`px-2 py-0.5 rounded border text-xs font-medium ${statusBadge(row.ecrStatus)}`}>
                          {row.ecrStatus || 'NOT_SENT'}
                        </span>
                        {row.ecrReportNumber && (
                          <div className="text-[11px] font-mono text-slate-500 mt-0.5">{row.ecrReportNumber}</div>
                        )}
                      </td>
                      <td className="px-4 py-2.5 text-right whitespace-nowrap space-x-2">
                        <button
                          type="button"
                          onClick={() => setSelectedExc(row)}
                          className="px-2.5 py-1 rounded border border-slate-300 text-xs text-slate-700 hover:bg-slate-100"
                        >
                          Detail
                        </button>
                        {row.status === 'OPEN' && (
                          <Link
                            to="/quality/attention"
                            className="inline-block px-2.5 py-1 rounded bg-indigo-600 text-white text-xs hover:bg-indigo-700"
                          >
                            Open in Attention →
                          </Link>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
        </div>
      )}

      {/* TAB 2: ECR Outbox Monitor */}
      {tab === 'ecr' && canViewEcr && (
        <div className="bg-white rounded border border-slate-200 overflow-hidden">
          <div className="p-4 border-b border-slate-200 flex flex-wrap gap-3 items-center justify-between">
            <select
              value={ecrStatusFilter}
              onChange={(e) => setEcrStatusFilter(e.target.value)}
              className="border rounded px-3 py-1.5 text-sm"
            >
              <option value="">All ECR Statuses</option>
              <option value="PENDING">PENDING</option>
              <option value="SENT">SENT</option>
              <option value="DEAD_LETTER">DEAD_LETTER</option>
              <option value="AMBIGUOUS_TIMEOUT">AMBIGUOUS_TIMEOUT</option>
              <option value="RESOLVED">RESOLVED</option>
            </select>
            {!canRetryEcr && (
              <span className="text-xs text-slate-500">Retry action requires ADMIN role.</span>
            )}
          </div>
          <div className="overflow-x-auto">
            {ecrEvents.length === 0 ? (
              <div className="p-6 text-sm text-slate-500">No ECR outbox events found.</div>
            ) : (
              <table className="min-w-full divide-y divide-slate-200 text-sm">
                <thead className="bg-slate-50">
                  <tr>
                    <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Event ID</th>
                    <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Status</th>
                    <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Report #</th>
                    <th className="px-4 py-3 text-right text-xs font-medium text-slate-600">Attempts</th>
                    <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Last Error</th>
                    <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Updated</th>
                    <th className="px-4 py-3 text-right text-xs font-medium text-slate-600">Action</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200">
                  {ecrEvents.map((ev) => {
                    const retryable = ['DEAD_LETTER', 'AMBIGUOUS_TIMEOUT'].includes(
                      (ev.status || '').toUpperCase(),
                    );
                    return (
                      <tr key={ev.id} className="hover:bg-slate-50">
                        <td className="px-4 py-2.5 font-mono text-xs">{ev.id.slice(0, 8)}…</td>
                        <td className="px-4 py-2.5">
                          <span className={`px-2 py-0.5 rounded border text-xs font-medium ${statusBadge(ev.status)}`}>
                            {ev.status}
                          </span>
                        </td>
                        <td className="px-4 py-2.5 font-mono text-xs">{ev.reportNumber || '-'}</td>
                        <td className="px-4 py-2.5 text-right text-xs">{ev.attemptCount ?? 0}</td>
                        <td className="px-4 py-2.5 text-xs text-rose-700 max-w-xs truncate" title={ev.lastError || ''}>
                          {ev.lastError || '-'}
                        </td>
                        <td className="px-4 py-2.5 text-xs text-slate-600">
                          {formatDateTime(ev.updatedAt || ev.createdAt)}
                        </td>
                        <td className="px-4 py-2.5 text-right">
                          {canRetryEcr && retryable ? (
                            <button
                              type="button"
                              onClick={() => void handleRetryEcr(ev.id)}
                              className="px-2.5 py-1 rounded bg-rose-600 text-white text-xs hover:bg-rose-700"
                            >
                              Retry ECR
                            </button>
                          ) : (
                            <span className="text-xs text-slate-400">-</span>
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
      )}

      {/* TAB 3: Awaiting Replacement Release */}
      {tab === 'replacements' && (
        <div className="bg-white rounded border border-slate-200 overflow-hidden">
          {replacements.length === 0 ? (
            <div className="p-6 text-sm text-slate-500">No replacement pieces awaiting release.</div>
          ) : (
            <table className="min-w-full divide-y divide-slate-200 text-sm">
              <thead className="bg-slate-50">
                <tr>
                  <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Replacement Serial</th>
                  <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Rejected Serial</th>
                  <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">SC / Product</th>
                  <th className="px-4 py-3 text-left text-xs font-medium text-slate-600">Executed</th>
                  <th className="px-4 py-3 text-right text-xs font-medium text-slate-600">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-200">
                {replacements.map((rep) => (
                  <tr key={rep.pieceId} className="hover:bg-slate-50">
                    <td className="px-4 py-2.5 font-mono font-medium text-xs">{rep.serialNumber}</td>
                    <td className="px-4 py-2.5 font-mono text-xs text-slate-500">
                      {rep.rejectedSerialNumber || '-'}
                    </td>
                    <td className="px-4 py-2.5 text-xs">
                      {rep.scNumber} / {rep.productName}
                    </td>
                    <td className="px-4 py-2.5 text-xs text-slate-600">{formatDateTime(rep.executedAt)}</td>
                    <td className="px-4 py-2.5 text-right whitespace-nowrap space-x-2">
                      {canReleaseReplacement ? (
                        <>
                          <button
                            type="button"
                            onClick={() => openToleranceModal(rep)}
                            className="px-2.5 py-1 rounded border border-indigo-300 text-indigo-700 text-xs hover:bg-indigo-50"
                          >
                            Release w/ Tolerance
                          </button>
                          <button
                            type="button"
                            onClick={() => void handleQuickRelease(rep)}
                            className="px-2.5 py-1 rounded bg-indigo-600 text-white text-xs hover:bg-indigo-700"
                          >
                            Release Now
                          </button>
                        </>
                      ) : (
                        <span className="text-xs text-slate-400">PM / Admin only</span>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}

      {/* NCR Read-Only Detail Modal */}
      {selectedExc && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4">
          <div className="bg-white rounded-lg shadow-xl w-full max-w-lg p-6 space-y-4">
            <div className="flex items-start justify-between">
              <div>
                <h3 className="text-lg font-semibold text-slate-900">NCR Detail</h3>
                <p className="text-xs font-mono text-slate-500">{selectedExc.serialNumber}</p>
              </div>
              <button
                type="button"
                onClick={() => setSelectedExc(null)}
                className="text-slate-500 hover:text-slate-800 text-sm"
              >
                Close
              </button>
            </div>
            <div className="grid grid-cols-2 gap-3 text-sm">
              <div>
                <div className="text-xs text-slate-500">SC Number</div>
                <div>{selectedExc.scNumber}</div>
              </div>
              <div>
                <div className="text-xs text-slate-500">Status</div>
                <div>{selectedExc.status}</div>
              </div>
              <div>
                <div className="text-xs text-slate-500">Disposition</div>
                <div>{selectedExc.currentDisposition || selectedExc.disposition || 'Pending in Attention'}</div>
              </div>
              <div>
                <div className="text-xs text-slate-500">ECR Status</div>
                <div>{selectedExc.ecrStatus || 'NOT_SENT'}</div>
              </div>
              <div>
                <div className="text-xs text-slate-500">ECR Report #</div>
                <div className="font-mono text-xs">{selectedExc.ecrReportNumber || '-'}</div>
              </div>
              <div>
                <div className="text-xs text-slate-500">Raised At</div>
                <div className="text-xs">{formatDateTime(selectedExc.raisedAt)}</div>
              </div>
            </div>
            {selectedExc.reason && (
              <div className="text-sm">
                <div className="text-xs text-slate-500 mb-1">Failure / Exception Reason</div>
                <div className="p-2.5 rounded bg-slate-50 border border-slate-200">{selectedExc.reason}</div>
              </div>
            )}
            <div className="flex justify-end gap-2 pt-2">
              {selectedExc.status === 'OPEN' && (
                <Link
                  to="/quality/attention"
                  className="px-4 py-2 rounded bg-indigo-600 text-white text-sm"
                >
                  Open in Attention →
                </Link>
              )}
              <button
                type="button"
                onClick={() => setSelectedExc(null)}
                className="px-4 py-2 rounded border border-slate-300 text-sm text-slate-700"
              >
                Close
              </button>
            </div>
          </div>
        </div>
      )}

      {/* Replacement Tolerance Release Modal */}
      {tolTarget && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4">
          <div className="bg-white rounded-lg shadow-xl w-full max-w-2xl max-h-[85vh] overflow-y-auto p-6 space-y-4">
            <div>
              <h3 className="text-lg font-semibold text-slate-900">Release Replacement Piece</h3>
              <p className="text-xs text-slate-500">
                <span className="font-mono">{tolTarget.serialNumber}</span> — {tolTarget.scNumber} /{' '}
                {tolTarget.productName}
              </p>
            </div>
            <div className="space-y-3 text-sm">
              <div className="flex gap-4">
                <label className="flex items-center gap-2 cursor-pointer">
                  <input
                    type="radio"
                    checked={tolMode === 'SAME'}
                    onChange={() => {
                      setTolMode('SAME');
                      setTolPreview(null);
                    }}
                  />
                  <span>Keep Same Tolerance</span>
                </label>
                <label className="flex items-center gap-2 cursor-pointer">
                  <input
                    type="radio"
                    checked={tolMode === 'UPLOAD_NEW'}
                    onChange={() => setTolMode('UPLOAD_NEW')}
                  />
                  <span>Upload New Tolerance File</span>
                </label>
              </div>
              {tolMode === 'UPLOAD_NEW' && (
                <div className="p-3 rounded bg-slate-50 border border-slate-200 space-y-2">
                  <input
                    type="file"
                    accept=".xlsx,.xls,.csv"
                    onChange={(e) => {
                      setTolFile(e.target.files?.[0] || null);
                      setTolPreview(null);
                    }}
                    className="text-xs"
                  />
                  <button
                    type="button"
                    disabled={!tolFile || submittingTol}
                    onClick={() => void handlePreviewTolerance()}
                    className="px-3 py-1.5 rounded bg-slate-800 text-white text-xs disabled:opacity-50"
                  >
                    Preview File
                  </button>
                  {tolPreview && (
                    <div className="text-xs space-y-1">
                      <div className={tolPreview.valid ? 'text-emerald-700 font-medium' : 'text-rose-700 font-medium'}>
                        {tolPreview.valid ? 'Valid' : 'Validation Errors'} — {tolPreview.rowCount} row(s),{' '}
                        {tolPreview.errorCount} error(s)
                      </div>
                      <div className="max-h-40 overflow-y-auto border rounded bg-white">
                        <table className="min-w-full text-[11px] divide-y divide-slate-200">
                          <thead className="bg-slate-50">
                            <tr>
                              <th className="px-2 py-1 text-left">Row</th>
                              <th className="px-2 py-1 text-left">Parameter</th>
                              <th className="px-2 py-1 text-left">Min / Tgt / Max</th>
                              <th className="px-2 py-1 text-left">Status</th>
                            </tr>
                          </thead>
                          <tbody>
                            {tolPreview.rows.map((r) => (
                              <tr key={r.rowNumber}>
                                <td className="px-2 py-1">{r.rowNumber}</td>
                                <td className="px-2 py-1">{r.parameterName}</td>
                                <td className="px-2 py-1 font-mono">
                                  {r.minValue} / {r.targetValue} / {r.maxValue}
                                </td>
                                <td className={`px-2 py-1 ${r.matched ? 'text-emerald-700' : 'text-rose-700'}`}>
                                  {r.matched ? 'OK' : r.errors.join(', ')}
                                </td>
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      </div>
                    </div>
                  )}
                </div>
              )}
              <div>
                <label className="block text-xs font-medium text-slate-700 mb-1">Release Note (optional)</label>
                <textarea
                  rows={2}
                  value={tolNote}
                  onChange={(e) => setTolNote(e.target.value)}
                  placeholder="Optional context for releasing this replacement..."
                  className="w-full border rounded px-3 py-2 text-sm"
                />
              </div>
            </div>
            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => setTolTarget(null)}
                className="px-4 py-2 rounded border border-slate-300 text-sm text-slate-700"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={submittingTol || (tolMode === 'UPLOAD_NEW' && !tolPreview?.valid)}
                onClick={() => void handleConfirmToleranceRelease()}
                className="px-4 py-2 rounded bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-700 disabled:opacity-50"
              >
                {submittingTol ? 'Releasing…' : 'Confirm Release'}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
