import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { apiRequest } from '@/lib/api/client';
import { useAuth } from '@/features/iam/AuthContext';

interface ScItem {
  id: string;
  scNumber: string;
  poNumber?: string;
  status: string;
}

interface ActiveEntry {
  entryId: string;
  priorityDate: string;
  priorityRank: number;
  scId: string;
  scNumber: string;
  scProductId: string;
  productName: string;
  snapshotStepId: string;
  operationName: string;
  stepOrder: number;
  activePieceCount: number;
}

interface QcSummaryItem {
  scId: string;
  scNumber: string;
  scProductId: string;
  productName: string;
  snapshotStepId: string;
  operationName: string;
  pendingCount?: number;
  qcPendingCount?: number;
  qcInProgressCount?: number;
}

interface ScStepDto {
  snapshotStepId: string;
  stepOrder: number;
  isExtraProcess?: boolean;
  scProductId: string;
  productName: string;
  operationId: string;
  operationName: string;
  operationKind: string;
  totalPieces: number;
  unfinishedPieces: number;
  completedPieces: number;
  allFinished: boolean;
}

interface StepInfo {
  snapshotStepId: string;
  stepOrder: number;
  isExtraProcess?: boolean;
  productName?: string;
  operationName: string;
  priorityDate?: string;
  status: 'GREEN_OP' | 'GREEN_QC' | 'COMPLETED' | 'UPCOMING';
  entryId?: string;
  scProductId?: string;
  pendingCount?: number;
  completedPieces?: number;
  totalPieces?: number;
}

export function JobBoardPage() {
  const navigate = useNavigate();
  const { user } = useAuth();
  const roles = user?.roles ?? [];
  const isOperator = roles.includes('OPERATOR');
  const isQc = roles.includes('QC');
  const isPmOrAdmin = roles.includes('PM') || roles.includes('ADMIN');

  const [scs, setScs] = useState<ScItem[]>([]);
  const [opEntries, setOpEntries] = useState<ActiveEntry[]>([]);
  const [qcItems, setQcItems] = useState<QcSummaryItem[]>([]);
  const [expandedScId, setExpandedScId] = useState<string | null>(null);
  const [showWholeProcessByScId, setShowWholeProcessByScId] = useState<Record<string, boolean>>({});
  const [scStepsByScId, setScStepsByScId] = useState<Record<string, ScStepDto[]>>({});
  const [loadingStepsFor, setLoadingStepsFor] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const load = async () => {
    setLoading(true);
    setError(null);
    const errors: string[] = [];
    try {
      const fetchAllScs = async (): Promise<ScItem[]> => {
        const all: ScItem[] = [];
        const pageSize = 100;
        let page = 0;
        let totalPages = 1;
        do {
          const res = await apiRequest<{
            content?: ScItem[];
            items?: ScItem[];
            totalPages?: number;
          }>(`/api/v1/size-cards?page=${page}&size=${pageSize}`);
          const batch = res.content || res.items || (Array.isArray(res) ? (res as ScItem[]) : []);
          all.push(...batch);
          if (typeof res.totalPages === 'number') {
            totalPages = res.totalPages;
          } else if (batch.length < pageSize) {
            break;
          } else {
            totalPages = page + 2;
          }
          page += 1;
        } while (page < totalPages && page < 50);
        return all;
      };

      const [scRes, opRes, qcRes] = await Promise.all([
        fetchAllScs().catch((err) => {
          errors.push(`Size Cards: ${err instanceof Error ? err.message : 'Request failed'}`);
          return [] as ScItem[];
        }),
        isOperator
          ? apiRequest<{ entries?: ActiveEntry[] }>('/api/v1/worklists/operator/active-entries').catch((err) => {
              errors.push(`Operator active entries: ${err instanceof Error ? err.message : 'Request failed'}`);
              return { entries: [] as ActiveEntry[] };
            })
          : Promise.resolve({ entries: [] as ActiveEntry[] }),
        isQc
          ? apiRequest<{ items?: QcSummaryItem[] }>('/api/v1/worklists/qc/summary').catch((err) => {
              errors.push(`QC summary: ${err instanceof Error ? err.message : 'Request failed'}`);
              return { items: [] as QcSummaryItem[] };
            })
          : Promise.resolve({ items: [] as QcSummaryItem[] }),
      ]);
      setScs(scRes);
      setOpEntries(opRes.entries || []);
      setQcItems(qcRes.items || []);
      if (errors.length > 0) {
        setError(errors.join(' | '));
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load Job Board');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, [isOperator, isQc]);

  const opScIds = new Set(
    opEntries
      .filter((e) => (e.activePieceCount ?? 0) > 0)
      .map((e) => e.scId),
  );
  const getQcCount = (q: QcSummaryItem): number =>
    (q.qcPendingCount ?? q.pendingCount ?? 0) + (q.qcInProgressCount ?? 0);

  const qcScIds = new Set(
    qcItems
      .filter((q) => getQcCount(q) > 0)
      .map((q) => q.scId),
  );

  const toggleExpandSc = async (scId: string) => {
    if (expandedScId === scId) {
      setExpandedScId(null);
      return;
    }
    setExpandedScId(scId);
    if (!scStepsByScId[scId]) {
      setLoadingStepsFor(scId);
      try {
        const res = await apiRequest<{ steps?: ScStepDto[] }>(`/api/v1/worklists/sc-steps?scId=${scId}`);
        setScStepsByScId((prev) => ({ ...prev, [scId]: res.steps || [] }));
      } catch {
        setScStepsByScId((prev) => ({ ...prev, [scId]: [] }));
      } finally {
        setLoadingStepsFor((curr) => (curr === scId ? null : curr));
      }
    }
  };

  const getStepsForSc = (scId: string): StepInfo[] => {
    const allSteps = scStepsByScId[scId] || [];
    const opByStep = new Map(
      opEntries.filter((x) => x.scId === scId && (x.activePieceCount ?? 0) > 0).map((e) => [e.snapshotStepId, e]),
    );
    const qcByStep = new Map(
      qcItems.filter((x) => x.scId === scId && getQcCount(x) > 0).map((q) => [q.snapshotStepId, q]),
    );

    if (allSteps.length > 0) {
      return allSteps.map((s) => {
        const op = opByStep.get(s.snapshotStepId);
        const qc = qcByStep.get(s.snapshotStepId);
        const isExtra = Boolean(s.isExtraProcess);
        if (isOperator && op) {
          return {
            snapshotStepId: s.snapshotStepId,
            stepOrder: s.stepOrder,
            isExtraProcess: isExtra,
            productName: s.productName,
            operationName: s.operationName,
            priorityDate: op.priorityDate,
            status: 'GREEN_OP' as const,
            entryId: op.entryId,
            scProductId: s.scProductId,
            completedPieces: s.completedPieces,
            totalPieces: s.totalPieces,
          };
        }
        if (isQc && qc) {
          return {
            snapshotStepId: s.snapshotStepId,
            stepOrder: s.stepOrder,
            isExtraProcess: isExtra,
            productName: s.productName,
            operationName: s.operationName,
            status: 'GREEN_QC' as const,
            scProductId: s.scProductId,
            pendingCount: getQcCount(qc),
            completedPieces: s.completedPieces,
            totalPieces: s.totalPieces,
          };
        }
        return {
          snapshotStepId: s.snapshotStepId,
          stepOrder: s.stepOrder,
          isExtraProcess: isExtra,
          productName: s.productName,
          operationName: s.operationName,
          status: s.allFinished ? ('COMPLETED' as const) : ('UPCOMING' as const),
          scProductId: s.scProductId,
          completedPieces: s.completedPieces,
          totalPieces: s.totalPieces,
        };
      });
    }

    const steps: StepInfo[] = [];
    for (const e of opEntries.filter((x) => x.scId === scId)) {
      const hasWork = (e.activePieceCount ?? 0) > 0;
      steps.push({
        snapshotStepId: e.snapshotStepId,
        stepOrder: e.stepOrder ?? 0,
        operationName: e.operationName,
        priorityDate: e.priorityDate,
        status: hasWork ? 'GREEN_OP' : 'COMPLETED',
        entryId: e.entryId,
        scProductId: e.scProductId,
      });
    }
    for (const q of qcItems.filter((x) => x.scId === scId)) {
      steps.push({
        snapshotStepId: q.snapshotStepId,
        stepOrder: 999,
        operationName: `${q.operationName} (QC)`,
        status: getQcCount(q) > 0 ? 'GREEN_QC' : 'COMPLETED',
        scProductId: q.scProductId,
        pendingCount: getQcCount(q),
      });
    }
    steps.sort((a, b) => a.stepOrder - b.stepOrder);
    return steps;
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Job Board</h1>
          <p className="text-sm text-slate-500">
            {isPmOrAdmin && !isOperator && !isQc
              ? 'Read-only overview of all Size Cards.'
              : 'All Size Cards. Green cards have work waiting for you.'}
          </p>
        </div>
        <button
          type="button"
          onClick={() => void load()}
          className="px-4 py-2 rounded bg-slate-800 text-white text-sm hover:bg-slate-700"
        >
          Refresh
        </button>
      </div>

      {error && (
        <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">
          {error}
        </div>
      )}

      {loading ? (
        <div className="p-6 bg-white rounded border text-sm text-slate-500">Loading Job Board...</div>
      ) : scs.length === 0 ? (
        <div className="p-6 bg-white rounded border text-sm text-slate-500">No Size Cards found.</div>
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
          {scs.map((sc) => {
            const isGreen = opScIds.has(sc.id) || qcScIds.has(sc.id);
            const isExpanded = expandedScId === sc.id;
            const steps = isExpanded ? getStepsForSc(sc.id) : [];

            return (
              <div
                key={sc.id}
                className={`rounded-lg border p-4 transition-colors ${
                  isGreen
                    ? 'bg-emerald-50 border-emerald-400'
                    : 'bg-white border-slate-200'
                }`}
              >
                <div className="flex items-start justify-between gap-2">
                  <button
                    type="button"
                    onClick={() => void toggleExpandSc(sc.id)}
                    className="text-left flex-1"
                  >
                    <div className="font-mono font-semibold text-slate-900">{sc.scNumber}</div>
                    {sc.poNumber && (
                      <div className="text-xs text-slate-500">PO: {sc.poNumber}</div>
                    )}
                  </button>
                  <span
                    className={`px-2 py-0.5 rounded text-xs font-semibold ${
                      isGreen
                        ? 'bg-emerald-600 text-white'
                        : 'bg-slate-100 text-slate-700'
                    }`}
                  >
                    {isGreen ? 'Work for you' : sc.status}
                  </span>
                </div>

                <div className="mt-3 flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => void toggleExpandSc(sc.id)}
                    className="text-xs font-medium text-indigo-700 hover:underline"
                  >
                    {isExpanded ? 'Hide operations' : 'View operations'}
                  </button>
                  <span className="text-slate-300">|</span>
                  <button
                    type="button"
                    onClick={() => navigate(`/orders/size-cards/details?scId=${sc.id}`)}
                    className="text-xs font-medium text-slate-700 hover:underline"
                  >
                    SC &amp; Design
                  </button>
                </div>

                {isExpanded && (
                  <div className="mt-3 pt-3 border-t border-slate-200 space-y-2">
                    {isGreen && (
                      <div className="flex items-center justify-end gap-1 pb-1">
                        <button
                          type="button"
                          onClick={() => setShowWholeProcessByScId((prev) => ({ ...prev, [sc.id]: false }))}
                          className={`px-2 py-0.5 rounded text-[11px] font-semibold border ${
                            !showWholeProcessByScId[sc.id]
                              ? 'bg-emerald-600 text-white border-emerald-600'
                              : 'bg-white text-slate-600 border-slate-300'
                          }`}
                        >
                          My Operations
                        </button>
                        <button
                          type="button"
                          onClick={() => setShowWholeProcessByScId((prev) => ({ ...prev, [sc.id]: true }))}
                          className={`px-2 py-0.5 rounded text-[11px] font-semibold border ${
                            showWholeProcessByScId[sc.id]
                              ? 'bg-slate-800 text-white border-slate-800'
                              : 'bg-white text-slate-600 border-slate-300'
                          }`}
                        >
                          Whole Process
                        </button>
                      </div>
                    )}
                    {loadingStepsFor === sc.id ? (
                      <div className="text-xs text-slate-500">Loading operations...</div>
                    ) : (() => {
                      const visibleSteps = isGreen && !showWholeProcessByScId[sc.id]
                        ? steps.filter((s) => s.status === 'GREEN_OP' || s.status === 'GREEN_QC')
                        : steps;
                      if (visibleSteps.length === 0) {
                        return <div className="text-xs text-slate-500">No operations found for this SC.</div>;
                      }
                      return visibleSteps.map((step) => {
                        const isExtra = Boolean(step.isExtraProcess);
                        const clickable = (isOperator && step.status === 'GREEN_OP') || (isQc && step.status === 'GREEN_QC');
                        const rowClass = isExtra
                          ? 'bg-yellow-50 border-yellow-400'
                          : 'bg-white/80 border-slate-200';
                        const badgeClass = clickable
                          ? isExtra
                            ? 'bg-amber-500 text-white hover:bg-amber-600 cursor-pointer'
                            : 'bg-emerald-600 text-white hover:bg-emerald-500 cursor-pointer'
                          : step.status === 'COMPLETED'
                            ? isExtra
                              ? 'bg-yellow-200 text-yellow-900 border border-yellow-400'
                              : 'bg-emerald-100 text-emerald-800 border border-emerald-300'
                            : isExtra
                              ? 'bg-yellow-100 text-yellow-900 border border-yellow-300'
                              : 'bg-slate-100 text-slate-600';
                        const label =
                          step.status === 'GREEN_OP'
                            ? 'Open Job'
                            : step.status === 'GREEN_QC'
                              ? `QC Pending (${step.pendingCount ?? 0})`
                              : step.status === 'COMPLETED'
                                ? 'Completed'
                                : 'Upcoming';
                        return (
                          <div
                            key={`${step.entryId ?? step.scProductId ?? step.snapshotStepId}-${step.snapshotStepId}-${step.status}`}
                            className={`flex items-center justify-between gap-2 text-xs rounded border px-2.5 py-2 ${rowClass}`}
                          >
                            <span className="font-medium text-slate-800">
                              {step.productName && (
                                <span className="text-slate-500 mr-1">{step.productName} ·</span>
                              )}
                              {step.operationName}
                              {isExtra && (
                                <span className="ml-2 px-1.5 py-0.5 rounded text-[10px] font-semibold bg-yellow-200 text-yellow-900 border border-yellow-400">
                                  Extra Process
                                </span>
                              )}
                              {step.status === 'GREEN_OP' && step.priorityDate && (
                                <span className={`ml-2 text-[11px] font-normal ${isExtra ? 'text-amber-800' : 'text-emerald-700'}`}>({step.priorityDate})</span>
                              )}
                              {typeof step.totalPieces === 'number' && step.totalPieces > 0 && (
                                <div className="text-[11px] font-normal text-slate-600 mt-0.5">
                                  {step.completedPieces ?? 0} completed out of {step.totalPieces}
                                </div>
                              )}
                            </span>
                            {clickable ? (
                              <button
                                type="button"
                                onClick={() => {
                                  if (step.status === 'GREEN_OP' && step.entryId) {
                                    navigate(`/execution/my-work/operation?entryId=${step.entryId}`);
                                  } else if (step.status === 'GREEN_QC' && step.scProductId) {
                                    navigate(`/quality/qc-queue/operation?scProductId=${step.scProductId}&snapshotStepId=${step.snapshotStepId}`);
                                  }
                                }}
                                className={`px-2 py-1 rounded font-semibold ${badgeClass}`}
                              >
                                {label}
                              </button>
                            ) : (
                              <span className={`px-2 py-1 rounded font-semibold ${badgeClass}`}>{label}</span>
                            )}
                          </div>
                        );
                      });
                    })()}
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
