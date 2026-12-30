import React, { useCallback, useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { ApiError, NetworkError } from '@/lib/api/client';
import {
  traceabilityApi,
  type PieceTraceDetail,
  type StepTraceItem,
} from '@/lib/api/traceability';
import { TraceExportMenu } from './TraceExportMenu';
import {
  filterSteps,
  formatIst,
  paramHasIssue,
  pieceStatusBadgeClass,
  resultPillClass,
  stepStatusBadgeClass,
  type StepFilterMode,
} from './traceabilityUtils';

function StepCard({ step }: { step: StepTraceItem }): React.JSX.Element {
  const [fileError, setFileError] = useState<string | null>(null);

  const handleDownload = async (fileId: string, name: string | null): Promise<void> => {
    setFileError(null);
    try {
      await traceabilityApi.downloadFile(fileId, name ?? 'attachment');
    } catch (err) {
      setFileError(err instanceof ApiError ? err.message : 'Failed to download attachment');
    }
  };

  const borderClass = step.isUpcoming
    ? 'border-dashed border-outline-variant/60 opacity-85'
    : step.status === 'FAILED' || step.status === 'SUPERSEDED'
      ? 'border-rose-300'
      : step.isExtraProcess || step.isPieceScopedAdhoc || step.reworkCycles.length > 0
        ? 'border-amber-300'
        : step.status === 'PASSED'
          ? 'border-emerald-200'
          : 'border-outline-variant/50';

  const headerBg = step.isUpcoming
    ? 'bg-slate-50'
    : step.status === 'FAILED' || step.status === 'SUPERSEDED'
      ? 'bg-rose-50/70'
      : step.status === 'PASSED'
        ? 'bg-emerald-50/60'
        : 'bg-surface-container-low';

  return (
    <div className={`rounded-xl border bg-surface-container-lowest overflow-hidden ${borderClass}`}>
      {/* Step header */}
      <div className={`px-4 py-3 flex flex-wrap items-center justify-between gap-2 border-b border-outline-variant/30 ${headerBg}`}>
        <div className="flex flex-wrap items-center gap-2">
          <span className="inline-flex items-center justify-center min-w-[28px] h-6 px-1.5 rounded bg-surface-container-highest text-[11px] font-mono font-bold text-on-surface">
            #{step.stepOrder}
          </span>
          <span className="font-bold text-sm text-on-surface">{step.operationName}</span>
          {step.operationCode && (
            <span className="text-[11px] font-mono text-on-surface-variant">({step.operationCode})</span>
          )}
          <span className="px-2 py-0.5 rounded bg-surface-container-high text-on-surface-variant text-[10px] font-semibold">
            {step.operationKind}
          </span>
          {!step.isUpcoming && (
            <span className="px-2 py-0.5 rounded bg-slate-200/80 text-slate-800 text-[10px] font-mono font-bold">
              Attempt #{step.attemptNo}
            </span>
          )}
          {step.isExtraProcess && (
            <span className="px-2 py-0.5 rounded bg-indigo-100 text-indigo-800 border border-indigo-200 text-[10px] font-bold">
              EXTRA PROCESS
            </span>
          )}
          {step.isPieceScopedAdhoc && (
            <span className="px-2 py-0.5 rounded bg-purple-100 text-purple-800 border border-purple-200 text-[10px] font-bold">
              AD-HOC
            </span>
          )}
          {step.reworkCycles.length > 0 && (
            <span className="px-2 py-0.5 rounded bg-amber-100 text-amber-900 border border-amber-300 text-[10px] font-bold">
              REWORK ({step.reworkCycles.length})
            </span>
          )}
        </div>
        <span className={`px-2.5 py-0.5 rounded-full text-[10px] font-bold uppercase border ${stepStatusBadgeClass(step.status)}`}>
          {step.status}
        </span>
      </div>

      {/* Who / When / Where strip */}
      {!step.isUpcoming && (
        <div className="px-4 py-2.5 bg-surface-container-lowest border-b border-outline-variant/25 flex flex-wrap gap-x-5 gap-y-1.5 text-[11px] text-on-surface-variant">
          {step.operatorName && (
            <span>
              <strong className="text-on-surface">Operator:</strong> {step.operatorName}
            </span>
          )}
          {step.machineName && (
            <span>
              <strong className="text-on-surface">Machine:</strong> {step.machineName}
            </span>
          )}
          {step.routeType && (
            <span>
              <strong className="text-on-surface">Route:</strong> {step.routeType}
            </span>
          )}
          {step.startedAt && (
            <span>
              <strong className="text-on-surface">Started:</strong> {formatIst(step.startedAt)}
            </span>
          )}
          {step.completedAt && (
            <span>
              <strong className="text-on-surface">Completed:</strong> {formatIst(step.completedAt)}
            </span>
          )}
          {step.qcInspectorName && (
            <span>
              <strong className="text-on-surface">QC:</strong> {step.qcInspectorName}
              {step.qcDecision ? ` (${step.qcDecision})` : ''}
              {step.qcInspectedAt ? ` • ${formatIst(step.qcInspectedAt)}` : ''}
            </span>
          )}
          {(step.vendorName || step.vendorDcNumber) && (
            <span>
              <strong className="text-on-surface">Vendor:</strong> {step.vendorName ?? '—'}
              {step.vendorDcNumber ? ` • DC# ${step.vendorDcNumber}` : ''}
              {step.vendorDcStatus ? ` (${step.vendorDcStatus})` : ''}
              {step.vendorVerdict && (
                <span className={`ml-1.5 px-1.5 py-0.5 rounded text-[9px] font-bold border ${resultPillClass(step.vendorVerdict)}`}>
                  {step.vendorVerdict}
                </span>
              )}
              {step.vendorDiffersFromRm && (
                <span className="ml-1 px-1.5 py-0.5 rounded bg-rose-100 text-rose-800 border border-rose-300 text-[9px] font-bold">
                  RM MISMATCH
                </span>
              )}
            </span>
          )}
          {step.qcNotes && (
            <span className="w-full text-on-surface italic">
              <strong>QC Notes:</strong> {step.qcNotes}
            </span>
          )}
          {step.vendorRemark && (
            <span className="w-full text-on-surface italic">
              <strong>Vendor Remark:</strong> {step.vendorRemark}
            </span>
          )}
        </div>
      )}

      {fileError && (
        <div className="px-4 py-2 bg-rose-50 text-rose-700 text-[11px] font-medium border-b border-rose-200">
          {fileError}
        </div>
      )}

      {/* Side-by-side Operator vs QC parameter table */}
      {step.parameters.length > 0 ? (
        <div className="overflow-x-auto">
          <table className="min-w-full divide-y divide-outline-variant/25 text-xs">
            <thead className="bg-surface-container-low/70 text-[10px] uppercase tracking-wide text-on-surface-variant">
              <tr>
                <th className="px-4 py-2 text-left w-[24%]">Parameter</th>
                <th className="px-4 py-2 text-left w-[22%]">Spec (Static / Dynamic)</th>
                <th className="px-4 py-2 text-left w-[27%]">Operator Entry</th>
                <th className="px-4 py-2 text-left w-[27%]">QC Measurement</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-outline-variant/20">
              {step.parameters.map((param) => {
                const hasErr = paramHasIssue(param);
                const rowBg = step.isUpcoming
                  ? 'bg-slate-50/40 text-on-surface-variant'
                  : param.operatorResult === 'FAIL' || param.qcResult === 'FAIL'
                    ? 'bg-rose-50/45'
                    : param.operatorOot
                      ? 'bg-amber-50/55'
                      : '';
                const isStaticZero =
                  !param.hasDynamicSpec &&
                  param.kind === 'STATIC' &&
                  param.dataType === 'NUMERIC' &&
                  param.targetValue === 0 &&
                  param.minValue === null &&
                  param.maxValue === null;
                return (
                  <tr key={param.stepParameterId} className={rowBg}>
                    <td className="px-4 py-2.5 align-top">
                      <div className="font-semibold text-on-surface flex flex-wrap items-center gap-1.5">
                        <span>{param.name}</span>
                        {hasErr && (
                          <span className="w-2 h-2 rounded-full bg-rose-500 shrink-0" title="Issue flagged" />
                        )}
                      </div>
                      <div className="text-[10px] font-mono text-on-surface-variant mt-0.5 flex flex-wrap items-center gap-1.5">
                        <span>{param.code}</span>
                        <span
                          className={`px-1.5 py-0.2 rounded font-sans font-bold text-[9px] border ${
                            param.hasDynamicSpec || param.kind === 'DYNAMIC'
                              ? 'bg-sky-50 text-sky-800 border-sky-200'
                              : 'bg-slate-100 text-slate-600 border-slate-200'
                          }`}
                        >
                          {param.hasDynamicSpec ? 'DYNAMIC • EXCEL' : param.kind}
                        </span>
                        <span>{param.dataType}{param.unit ? ` (${param.unit})` : ''}</span>
                      </div>
                      {param.description && (
                        <div className="text-[10px] text-on-surface-variant italic mt-0.5">
                          {param.description}
                        </div>
                      )}
                    </td>
                    <td className="px-4 py-2.5 align-top text-[11px] text-on-surface">
                      {param.hasDynamicSpec && (param.targetValue !== null || param.minValue !== null || param.maxValue !== null) ? (
                        <div className="space-y-0.5 font-mono">
                          {param.targetValue !== null && (
                            <div>
                              <span className="text-[10px] font-sans font-semibold text-sky-800 uppercase mr-1">Target:</span>
                              <span className="font-bold">{param.targetValue}{param.unit ? ` ${param.unit}` : ''}</span>
                            </div>
                          )}
                          {(param.minValue !== null || param.maxValue !== null) && (
                            <div className="text-[10px] text-on-surface-variant flex flex-wrap gap-x-2">
                              <span>
                                <strong className="font-sans text-on-surface">Min:</strong> {param.minValue ?? '—'}
                              </span>
                              <span>
                                <strong className="font-sans text-on-surface">Max:</strong> {param.maxValue ?? '—'}
                              </span>
                            </div>
                          )}
                        </div>
                      ) : (
                        <div className="space-y-0.5">
                          <div className="font-mono">{param.expectedDisplay || '—'}</div>
                          {isStaticZero && (
                            <div className="text-[10px] text-amber-800 font-sans">
                              Master static default is 0 (no Design Excel range)
                            </div>
                          )}
                        </div>
                      )}
                    </td>
                    <td className="px-4 py-2.5 align-top">
                      {param.operatorValue !== null ? (
                        <div className="space-y-0.5">
                          <div className="flex flex-wrap items-center gap-1.5">
                            {param.operatorFileId ? (
                              <button
                                type="button"
                                onClick={() => void handleDownload(param.operatorFileId!, param.operatorFileName)}
                                className="inline-flex items-center gap-1 text-primary font-semibold hover:underline"
                              >
                                <span className="material-symbols-outlined text-[14px]">attach_file</span>
                                <span>{param.operatorFileName ?? 'Download file'}</span>
                              </button>
                            ) : (
                              <span className="font-mono font-bold text-on-surface">{param.operatorValue}</span>
                            )}
                            {param.operatorResult && (
                              <span className={`px-1.5 py-0.5 rounded text-[9px] font-bold border ${resultPillClass(param.operatorResult, param.operatorOot)}`}>
                                {param.operatorResult}
                              </span>
                            )}
                            {param.operatorOot && (
                              <span className="px-1.5 py-0.5 rounded bg-amber-100 text-amber-900 border border-amber-300 text-[9px] font-bold">
                                OOT
                              </span>
                            )}
                            {param.operatorStatus === 'DRAFT' && (
                              <span className="px-1.5 py-0.5 rounded bg-slate-100 text-slate-600 text-[9px] font-semibold">
                                DRAFT
                              </span>
                            )}
                          </div>
                          {(param.operatorSubmittedBy || param.operatorSubmittedAt) && (
                            <div className="text-[10px] text-on-surface-variant">
                              {param.operatorSubmittedBy ?? '—'} • {formatIst(param.operatorSubmittedAt)}
                            </div>
                          )}
                        </div>
                      ) : (
                        <span className="text-on-surface-variant text-[11px]">
                          {step.isUpcoming ? 'Upcoming' : 'Not entered'}
                        </span>
                      )}
                    </td>
                    <td className="px-4 py-2.5 align-top">
                      {param.qcValue !== null ? (
                        <div className="space-y-0.5">
                          <div className="flex flex-wrap items-center gap-1.5">
                            {param.qcFileId ? (
                              <button
                                type="button"
                                onClick={() => void handleDownload(param.qcFileId!, param.qcFileName)}
                                className="inline-flex items-center gap-1 text-primary font-semibold hover:underline"
                              >
                                <span className="material-symbols-outlined text-[14px]">attach_file</span>
                                <span>{param.qcFileName ?? 'Download file'}</span>
                              </button>
                            ) : (
                              <span className="font-mono font-bold text-on-surface">{param.qcValue}</span>
                            )}
                            {param.qcResult && (
                              <span className={`px-1.5 py-0.5 rounded text-[9px] font-bold border ${resultPillClass(param.qcResult)}`}>
                                {param.qcResult}
                              </span>
                            )}
                            {param.qcStatus === 'DRAFT' && (
                              <span className="px-1.5 py-0.5 rounded bg-slate-100 text-slate-600 text-[9px] font-semibold">
                                DRAFT
                              </span>
                            )}
                          </div>
                          {(param.qcRecordedBy || param.qcRecordedAt) && (
                            <div className="text-[10px] text-on-surface-variant">
                              {param.qcRecordedBy ?? '—'} • {formatIst(param.qcRecordedAt)}
                            </div>
                          )}
                        </div>
                      ) : (
                        <span className="text-on-surface-variant text-[11px]">
                          {step.isUpcoming
                            ? 'Upcoming'
                            : step.status === 'OPENED'
                              ? 'Not submitted to QC yet'
                              : 'Pending QC'}
                        </span>
                      )}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      ) : (
        <div className="px-4 py-3 text-xs text-on-surface-variant">
          {step.isUpcoming
            ? 'Upcoming step — no parameters recorded yet.'
            : 'No parameters configured for this step.'}
        </div>
      )}

      {/* Exceptions & PM Dispositions */}
      {step.exceptions.length > 0 && (
        <div className="px-4 py-3 bg-rose-50/70 border-t border-rose-200 space-y-2">
          <div className="text-[10px] font-bold uppercase tracking-wider text-rose-800">
            QC Exceptions / NCR ({step.exceptions.length})
          </div>
          {step.exceptions.map((exc) => (
            <div key={exc.id} className="p-2.5 rounded-lg bg-white border border-rose-200 text-xs space-y-1.5">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex flex-wrap items-center gap-1.5">
                  <span className="px-1.5 py-0.5 rounded bg-rose-100 text-rose-800 font-bold text-[10px]">
                    {exc.exceptionType}
                  </span>
                  <span className="px-1.5 py-0.5 rounded bg-slate-100 text-slate-700 font-semibold text-[10px]">
                    {exc.status}
                  </span>
                  {exc.ecrStatus && (
                    <span className="px-1.5 py-0.5 rounded bg-amber-50 text-amber-900 border border-amber-200 text-[10px] font-semibold">
                      ECR: {exc.ecrStatus}{exc.ecrReference ? ` (${exc.ecrReference})` : ''}
                    </span>
                  )}
                </div>
                <span className="text-[10px] text-on-surface-variant">
                  Raised by {exc.raisedBy ?? '—'} • {formatIst(exc.raisedAt)}
                </span>
              </div>
              {exc.reason && <p className="text-on-surface">{exc.reason}</p>}
              {exc.replacementPieceId && exc.replacementPieceSerial && (
                <div className="text-[11px]">
                  Replacement Piece:{' '}
                  <Link
                    to={`/orders/traceability/pieces/${exc.replacementPieceId}`}
                    className="text-primary font-semibold hover:underline"
                  >
                    {exc.replacementPieceSerial} →
                  </Link>
                </div>
              )}
              {exc.dispositions.length > 0 && (
                <div className="pt-1 border-t border-rose-100 space-y-1">
                  {exc.dispositions.map((d) => (
                    <div key={d.id} className="text-[11px] flex flex-wrap items-baseline justify-between gap-2">
                      <span>
                        <strong className="text-rose-900">PM Disposition: {d.disposition}</strong>
                        {d.reason ? ` — ${d.reason}` : ''}
                      </span>
                      <span className="text-[10px] text-on-surface-variant">
                        {d.decidedBy ?? '—'} • {formatIst(d.decidedAt)}
                      </span>
                    </div>
                  ))}
                </div>
              )}
            </div>
          ))}
        </div>
      )}

      {/* Vendor Rework Cycles */}
      {step.reworkCycles.length > 0 && (
        <div className="px-4 py-3 bg-amber-50/70 border-t border-amber-200 space-y-2">
          <div className="text-[10px] font-bold uppercase tracking-wider text-amber-900">
            Vendor Rework Cycles ({step.reworkCycles.length})
          </div>
          {step.reworkCycles.map((rw) => (
            <div key={rw.id} className="p-2.5 rounded-lg bg-white border border-amber-200 text-xs flex flex-wrap items-center justify-between gap-2">
              <div className="space-y-0.5">
                <div className="flex flex-wrap items-center gap-1.5">
                  <span className="font-bold text-amber-900">Cycle #{rw.cycleNo}</span>
                  <span className="px-1.5 py-0.5 rounded bg-amber-100 text-amber-900 text-[10px] font-bold">{rw.status}</span>
                  <span className="text-[10px] text-on-surface-variant">{rw.origin} / {rw.qcMode}</span>
                  {rw.vendorName && <span className="text-[11px] font-medium">• {rw.vendorName}</span>}
                  {rw.dcNumber && <span className="text-[11px] font-mono">• DC# {rw.dcNumber}</span>}
                  {rw.pieceVerdict && (
                    <span className={`px-1.5 py-0.5 rounded text-[9px] font-bold border ${resultPillClass(rw.pieceVerdict)}`}>
                      {rw.pieceVerdict}
                    </span>
                  )}
                </div>
                {(rw.remarks || rw.pieceRemark) && (
                  <p className="text-[11px] text-on-surface-variant">
                    {rw.pieceRemark || rw.remarks}
                  </p>
                )}
              </div>
              <span className="text-[10px] text-on-surface-variant">
                {formatIst(rw.decidedAt ?? rw.dispatchedAt ?? rw.createdAt)}
              </span>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}

export function PieceTraceDetailPage(): React.JSX.Element {
  const { pieceId = '' } = useParams();
  const navigate = useNavigate();
  const [data, setData] = useState<PieceTraceDetail | null>(null);
  const [activeTab, setActiveTab] = useState<'OPS' | 'EVENTS'>('OPS');
  const [stepFilter, setStepFilter] = useState<StepFilterMode>('ALL');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(async () => {
    if (!pieceId) return;
    setLoading(true);
    setError(null);
    try {
      const res = await traceabilityApi.getPieceTrace(pieceId);
      setData(res);
    } catch (err) {
      if (err instanceof NetworkError) setError('Cannot reach the server');
      else setError(err instanceof ApiError ? err.message : 'Failed to load piece trace');
    } finally {
      setLoading(false);
    }
  }, [pieceId]);

  useEffect(() => {
    void load();
  }, [load]);

  const visibleSteps = data ? filterSteps(data.steps, stepFilter) : [];

  return (
    <div className="w-full p-6 space-y-5">
      {/* Back + Breadcrumb */}
      <div className="flex flex-wrap items-center gap-3">
        {data ? (
          <Link
            to={`/orders/traceability/${data.scId}/products/${data.scProductId}`}
            className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-outline-variant/50 bg-surface-container-lowest hover:bg-surface-container-low text-xs font-semibold text-on-surface transition-colors"
          >
            <span className="material-symbols-outlined text-[16px]">arrow_back</span>
            <span>Back</span>
          </Link>
        ) : (
          <button
            type="button"
            onClick={() => navigate(-1)}
            className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border border-outline-variant/50 bg-surface-container-lowest hover:bg-surface-container-low text-xs font-semibold text-on-surface transition-colors"
          >
            <span className="material-symbols-outlined text-[16px]">arrow_back</span>
            <span>Back</span>
          </button>
        )}
        <nav aria-label="Breadcrumb" className="flex flex-wrap items-center gap-1.5 text-xs text-on-surface-variant">
        <Link to="/orders/traceability" className="hover:text-primary hover:underline font-medium">
          Piece Traceability
        </Link>
        <span>/</span>
        {data ? (
          <>
            <Link to={`/orders/traceability/${data.scId}`} className="hover:text-primary hover:underline font-medium">
              SC {data.scNumber}
            </Link>
            <span>/</span>
            <Link
              to={`/orders/traceability/${data.scId}/products/${data.scProductId}`}
              className="hover:text-primary hover:underline font-medium"
            >
              {data.productName}
            </Link>
            <span>/</span>
            <span className="font-semibold text-on-surface">{data.serialNumber}</span>
          </>
        ) : (
          <span>Loading...</span>
        )}
        </nav>
      </div>

      {loading && <div className="p-8 text-center text-sm text-on-surface-variant">Loading full piece trace...</div>}
      {error && (
        <div className="p-3 rounded-lg bg-error-container text-on-error-container text-xs font-medium">
          {error}
        </div>
      )}

      {data && (
        <>
          {/* Header */}
          <div className="p-4 rounded-xl border border-outline-variant/40 bg-surface-container-lowest flex flex-wrap items-start justify-between gap-4">
            <div className="space-y-2">
              <div className="flex flex-wrap items-center gap-2">
                <h1 className="text-2xl font-bold text-on-surface">{data.displayLabel}</h1>
                <span className={`px-2.5 py-0.5 rounded-full text-[11px] font-bold border ${pieceStatusBadgeClass(data.pieceStatus)}`}>
                  {data.pieceStatus}
                </span>
                {data.isReplacement && (
                  <span className="px-2 py-0.5 rounded-full bg-purple-100 text-purple-800 border border-purple-200 text-[10px] font-bold uppercase">
                    Replacement Piece
                  </span>
                )}
              </div>
              <div className="text-xs text-on-surface-variant flex flex-wrap gap-x-3 gap-y-1">
                <span>SC: <strong className="font-mono text-on-surface">{data.scNumber}</strong></span>
                <span>PO: <strong className="font-mono text-on-surface">{data.poNumber || '—'}</strong></span>
                <span>Serial: <strong className="font-mono text-on-surface">{data.serialNumber}</strong></span>
                <span>Progress: <strong className="font-mono text-on-surface">{data.completedSteps}/{data.totalSteps}</strong> steps</span>
              </div>
              {/* Issue Badges */}
              <div className="flex flex-wrap gap-1.5">
                {data.hasFail && (
                  <span className="px-2 py-0.5 rounded bg-rose-100 text-rose-800 border border-rose-300 text-[10px] font-bold">
                    FAIL / SUPERSEDED
                  </span>
                )}
                {data.hasOot && (
                  <span className="px-2 py-0.5 rounded bg-amber-100 text-amber-900 border border-amber-300 text-[10px] font-bold">
                    OPERATOR OOT
                  </span>
                )}
                {data.hasException && (
                  <span className="px-2 py-0.5 rounded bg-red-100 text-red-900 border border-red-300 text-[10px] font-bold">
                    QC EXCEPTION / NCR
                  </span>
                )}
                {data.hasRework && (
                  <span className="px-2 py-0.5 rounded bg-orange-100 text-orange-900 border border-orange-300 text-[10px] font-bold">
                    REWORK / REATTEMPT
                  </span>
                )}
                {data.hasExtraOrAdhoc && (
                  <span className="px-2 py-0.5 rounded bg-indigo-100 text-indigo-800 border border-indigo-200 text-[10px] font-bold">
                    EXTRA / AD-HOC OP
                  </span>
                )}
                {!data.hasFail && !data.hasOot && !data.hasException && !data.hasRework && !data.hasExtraOrAdhoc && (
                  <span className="px-2 py-0.5 rounded bg-emerald-100 text-emerald-800 border border-emerald-200 text-[10px] font-bold">
                    NO ISSUES FLAGGED
                  </span>
                )}
              </div>
              {/* Lineage links */}
              {(data.originalPiece || data.replacementPieces.length > 0) && (
                <div className="text-xs flex flex-wrap items-center gap-2 pt-1">
                  {data.originalPiece && (
                    <span>
                      Replaced original piece:{' '}
                      <Link
                        to={`/orders/traceability/pieces/${data.originalPiece.pieceId}`}
                        className="text-primary font-mono font-semibold hover:underline"
                      >
                        {data.originalPiece.serialNumber} ({data.originalPiece.status})
                      </Link>
                    </span>
                  )}
                  {data.replacementPieces.length > 0 && (
                    <span>
                      Replacement{data.replacementPieces.length > 1 ? 's' : ''}:{' '}
                      {data.replacementPieces.map((rp, idx) => (
                        <React.Fragment key={rp.pieceId}>
                          {idx > 0 && ', '}
                          <Link
                            to={`/orders/traceability/pieces/${rp.pieceId}`}
                            className="text-primary font-mono font-semibold hover:underline"
                          >
                            {rp.serialNumber} ({rp.status})
                          </Link>
                        </React.Fragment>
                      ))}
                    </span>
                  )}
                </div>
              )}
            </div>

            <TraceExportMenu
              scope="piece"
              id={data.pieceId}
              label="Export Piece"
              fallbackFilename={`trace_piece_${data.scNumber}_${data.serialNumber}`}
            />
          </div>

          {/* Tabs + Step Filter */}
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="inline-flex rounded-lg border border-outline-variant/50 bg-surface-container-low p-0.5">
              <button
                type="button"
                onClick={() => setActiveTab('OPS')}
                className={`px-3.5 py-1.5 rounded-md text-xs font-semibold transition-colors ${
                  activeTab === 'OPS'
                    ? 'bg-surface-container-lowest text-on-surface shadow-sm'
                    : 'text-on-surface-variant hover:text-on-surface'
                }`}
              >
                Operations &amp; Parameters ({data.steps.length})
              </button>
              <button
                type="button"
                onClick={() => setActiveTab('EVENTS')}
                className={`px-3.5 py-1.5 rounded-md text-xs font-semibold transition-colors ${
                  activeTab === 'EVENTS'
                    ? 'bg-surface-container-lowest text-on-surface shadow-sm'
                    : 'text-on-surface-variant hover:text-on-surface'
                }`}
              >
                Event Timeline ({data.events.length})
              </button>
            </div>

            {activeTab === 'OPS' && (
              <div className="inline-flex flex-wrap items-center gap-1.5 text-xs">
                {(
                  [
                    { id: 'ALL', label: 'All Steps' },
                    { id: 'ISSUES', label: 'Issues Only' },
                    { id: 'HIDE_UPCOMING', label: 'Hide Upcoming' },
                  ] as const
                ).map((m) => (
                  <button
                    key={m.id}
                    type="button"
                    onClick={() => setStepFilter(m.id)}
                    className={`px-2.5 py-1 rounded-lg border font-medium transition-colors ${
                      stepFilter === m.id
                        ? 'bg-primary text-on-primary border-primary'
                        : 'bg-surface-container-lowest border-outline-variant/50 text-on-surface-variant hover:bg-surface-container-low'
                    }`}
                  >
                    {m.label}
                  </button>
                ))}
              </div>
            )}
          </div>

          {activeTab === 'OPS' ? (
            visibleSteps.length === 0 ? (
              <div className="p-8 rounded-xl border border-outline-variant/40 bg-surface-container-lowest text-center text-sm text-on-surface-variant">
                {stepFilter === 'ISSUES'
                  ? 'No operations with issues on this piece.'
                  : 'No operations found for this piece.'}
              </div>
            ) : (
              <div className="space-y-4">
                {visibleSteps.map((step, idx) => (
                  <StepCard
                    key={`${step.snapshotStepId}-${step.pieceOperationId ?? 'upcoming'}-${idx}`}
                    step={step}
                  />
                ))}
              </div>
            )
          ) : (
            <div className="rounded-xl border border-outline-variant/40 bg-surface-container-lowest overflow-x-auto">
              {data.events.length === 0 ? (
                <div className="p-8 text-center text-sm text-on-surface-variant">
                  No lifecycle events recorded yet for this piece.
                </div>
              ) : (
                <table className="min-w-full divide-y divide-outline-variant/25 text-xs">
                  <thead className="bg-surface-container-low text-on-surface-variant uppercase tracking-wide text-[10px]">
                    <tr>
                      <th className="px-4 py-3 text-left">Time (IST)</th>
                      <th className="px-4 py-3 text-left">Event</th>
                      <th className="px-4 py-3 text-left">Transition</th>
                      <th className="px-4 py-3 text-left">Actor</th>
                      <th className="px-4 py-3 text-left">Note</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-outline-variant/20">
                    {data.events.map((ev) => (
                      <tr key={ev.id} className="hover:bg-surface-container-low/50">
                        <td className="px-4 py-2.5 whitespace-nowrap font-mono text-[11px] text-on-surface-variant">
                          {formatIst(ev.occurredAt)}
                        </td>
                        <td className="px-4 py-2.5 font-semibold text-on-surface whitespace-nowrap">
                          {ev.eventType}
                        </td>
                        <td className="px-4 py-2.5 whitespace-nowrap font-mono text-[11px]">
                          {ev.fromStatus || ev.toStatus ? `${ev.fromStatus ?? '—'} → ${ev.toStatus ?? '—'}` : '—'}
                        </td>
                        <td className="px-4 py-2.5 whitespace-nowrap text-on-surface">
                          {ev.actorName ?? '—'}
                        </td>
                        <td className="px-4 py-2.5 text-on-surface-variant">{ev.note ?? '—'}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              )}
            </div>
          )}
        </>
      )}
    </div>
  );
}
