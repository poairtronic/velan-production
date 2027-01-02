import React, { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import {
  AlertCircle,
  ArrowDown,
  ArrowRight,
  ArrowUp,
  ArrowUpDown,
  CheckCircle2,
  FastForward,
  History,
  PlusCircle,
  RefreshCw,
  RotateCcw,
  SlidersHorizontal,
  Undo2,
  UserCog,
} from 'lucide-react';
import { useAuth } from '@/features/iam/AuthContext';
import { PERMISSIONS } from '@/lib/constants/permissions';
import {
  pmControlsApi,
  type StepOption,
} from '@/lib/api/pmControls';
import { apiRequest } from '@/lib/api/client';

type MainTab = 'controls' | 'reassign' | 'history';
type ControlMode = 'bypass' | 'reopen' | 'add' | 'resequence';

function extractReason(detailsJson: string | null): string {
  if (!detailsJson) return '—';
  try {
    const parsed = JSON.parse(detailsJson) as { reason?: string };
    return parsed.reason || '—';
  } catch {
    return '—';
  }
}

function formatIst(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  return new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Asia/Kolkata',
    day: '2-digit',
    month: 'short',
    year: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }).format(d);
}

const ACTION_BADGE: Record<string, string> = {
  BYPASS: 'border-amber-200 bg-amber-50 text-amber-800',
  REOPEN: 'border-indigo-200 bg-indigo-50 text-indigo-700',
  ADD_OPERATION: 'border-emerald-200 bg-emerald-50 text-emerald-700',
  RESEQUENCE: 'border-slate-300 bg-slate-100 text-slate-700',
  REASSIGNMENT: 'border-blue-200 bg-blue-50 text-blue-700',
};

export function PmSectionBoardPage({
  initialTab = 'controls',
}: {
  initialTab?: MainTab;
}): React.JSX.Element {
  const { user } = useAuth();
  const queryClient = useQueryClient();

  const canControl = Boolean(
    user?.roles?.includes('ADMIN') ||
      user?.permissions?.includes(PERMISSIONS.OPERATION_CONTROL) ||
      user?.permissions?.includes(PERMISSIONS.PLANNING_MANAGE) ||
      user?.permissions?.includes(PERMISSIONS.OPERATION_CONTROL_MANAGE),
  );

  const [tab, setTab] = useState<MainTab>(initialTab);
  const [mode, setMode] = useState<ControlMode>('bypass');
  const [toast, setToast] = useState<{ kind: 'success' | 'error'; message: string } | null>(null);

  // Flow Control guided selector state
  const [scId, setScId] = useState('');
  const [scProductId, setScProductId] = useState('');
  const [snapshotStepId, setSnapshotStepId] = useState('');
  const [scopeAllPieces, setScopeAllPieces] = useState(true);
  const [selectedPieceIds, setSelectedPieceIds] = useState<string[]>([]);
  const [masterOpId, setMasterOpId] = useState('');
  const [insertPosition, setInsertPosition] = useState(1);
  const [orderedSteps, setOrderedSteps] = useState<StepOption[]>([]);
  const [controlReason, setControlReason] = useState('');
  const [submitting, setSubmitting] = useState(false);

  // Reassign / Unschedule state
  const [filterScId, setFilterScId] = useState('');
  const [filterOpUserId, setFilterOpUserId] = useState('');
  const [selectedScheduledIds, setSelectedScheduledIds] = useState<string[]>([]);
  const [targetOperatorId, setTargetOperatorId] = useState('');
  const [targetMachineId, setTargetMachineId] = useState('');
  const [reassignReason, setReassignReason] = useState('');
  const [reassignBusy, setReassignBusy] = useState(false);

  useEffect(() => {
    if (!toast) return;
    const t = window.setTimeout(() => setToast(null), 6000);
    return () => window.clearTimeout(t);
  }, [toast]);

  const scsQuery = useQuery({
    queryKey: ['pm-controls', 'scs'],
    queryFn: pmControlsApi.listActiveScs,
    enabled: canControl,
  });

  const todayIst = new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Kolkata',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(new Date());

  const boardUnreleasedQuery = useQuery({
    queryKey: ['worklists-board-unreleased', todayIst],
    queryFn: async () => {
      const res = await apiRequest<{ items?: Array<{ unreleasedCount?: number }> }>(
        `/api/v1/worklists/board?date=${encodeURIComponent(todayIst)}`,
      );
      const list = Array.isArray(res) ? res : res?.items ?? [];
      return list.reduce((sum, item) => sum + Number(item.unreleasedCount ?? 0), 0);
    },
    enabled: canControl,
  });

  const productsQuery = useQuery({
    queryKey: ['pm-controls', 'products', scId],
    queryFn: () => pmControlsApi.listProducts(scId),
    enabled: canControl && Boolean(scId),
  });

  const stepsQuery = useQuery({
    queryKey: ['pm-controls', 'steps', scProductId],
    queryFn: () => pmControlsApi.listSteps(scProductId),
    enabled: canControl && Boolean(scProductId),
  });

  const piecesQuery = useQuery({
    queryKey: ['pm-controls', 'pieces', scProductId, mode === 'bypass' || mode === 'reopen' ? snapshotStepId : ''],
    queryFn: () =>
      pmControlsApi.listPieces(
        scProductId,
        mode === 'bypass' || mode === 'reopen' ? snapshotStepId || undefined : undefined,
      ),
    enabled: canControl && Boolean(scProductId) && mode !== 'resequence',
  });

  const opsQuery = useQuery({
    queryKey: ['pm-controls', 'operations'],
    queryFn: pmControlsApi.listEligibleOperations,
    staleTime: 60_000,
    enabled: canControl && mode === 'add',
  });

  const scheduledQuery = useQuery({
    queryKey: ['pm-controls', 'scheduled', filterScId, filterOpUserId],
    queryFn: () => pmControlsApi.listScheduled(filterScId || undefined, filterOpUserId || undefined),
    enabled: canControl,
  });

  const optionsQuery = useQuery({
    queryKey: ['pm-controls', 'options'],
    queryFn: pmControlsApi.listReassignOptions,
    staleTime: 60_000,
    enabled: canControl,
  });

  const historyQuery = useQuery({
    queryKey: ['pm-controls', 'history'],
    queryFn: pmControlsApi.listHistory,
    enabled: canControl,
  });

  // Sync ordered steps whenever steps load or product changes (exclude extra-process anchored steps)
  useEffect(() => {
    if (!stepsQuery.data) {
      setOrderedSteps([]);
      return;
    }
    setOrderedSteps(stepsQuery.data.filter((s) => !s.extraProcess));
    const maxOrder = stepsQuery.data.reduce((max, s) => Math.max(max, s.stepOrder), 0);
    setInsertPosition(maxOrder + 1);
  }, [stepsQuery.data]);

  const selectedStep = useMemo(
    () => (stepsQuery.data ?? []).find((s) => s.snapshotStepId === snapshotStepId) ?? null,
    [stepsQuery.data, snapshotStepId],
  );

  const eligiblePieces = useMemo(() => {
    const all = piecesQuery.data ?? [];
    if (mode === 'bypass') {
      return all.filter((p) => !p.opStatus || ['PENDING', 'WAITING', 'READY'].includes(p.opStatus));
    }
    if (mode === 'reopen') {
      return all.filter((p) => p.opStatus && ['PASSED', 'CONCESSION_ACCEPTED', 'BYPASSED'].includes(p.opStatus));
    }
    return all;
  }, [piecesQuery.data, mode]);

  if (!canControl) {
    return (
      <div className="p-6">
        <div className="rounded-xl border border-slate-200 bg-white p-6">
          <h1 className="text-lg font-semibold text-slate-900">403 — Access Denied</h1>
          <p className="mt-1 text-sm text-slate-500">
            You need PM Operation Control or Planning Manage permission to access PM Control Center.
          </p>
        </div>
      </div>
    );
  }

  const refreshAll = async (): Promise<void> => {
    await queryClient.invalidateQueries({ queryKey: ['pm-controls'] });
  };

  const togglePiece = (id: string): void => {
    setSelectedPieceIds((prev) =>
      prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id],
    );
  };

  const moveStep = (index: number, delta: -1 | 1): void => {
    const next = [...orderedSteps];
    const target = index + delta;
    if (target < 0 || target >= next.length) return;
    const item = next[index]!;
    next[index] = next[target]!;
    next[target] = item;
    setOrderedSteps(next);
  };

  const handleControlSubmit = async (): Promise<void> => {
    const reason = controlReason.trim();
    if (reason.length <= 10) {
      setToast({ kind: 'error', message: 'Mandatory audit reason must be at least 11 characters.' });
      return;
    }
    if (!scProductId) {
      setToast({ kind: 'error', message: 'Select a Size Card and Product line first.' });
      return;
    }
    setSubmitting(true);
    setToast(null);
    try {
      if (mode === 'bypass') {
        if (scopeAllPieces) {
          if (!snapshotStepId) {
            setToast({ kind: 'error', message: 'Select an operation step to bypass.' });
            return;
          }
          const res = await pmControlsApi.bypass({
            scProductId,
            snapshotStepId,
            reason,
          });
          setToast({
            kind: 'success',
            message: `Bypassed step across ${res.affectedPieceCount} piece(s).`,
          });
        } else {
          // Backend bypass expects pieceOperationIds in the pieceIds field (exclusive of scProductId/snapshotStepId)
          const selectedOpIds = eligiblePieces
            .filter((p) => selectedPieceIds.includes(p.pieceId) && p.pieceOpId)
            .map((p) => p.pieceOpId as string);
          if (selectedOpIds.length === 0) {
            setToast({ kind: 'error', message: 'Select at least one eligible piece with an active operation.' });
            return;
          }
          const res = await pmControlsApi.bypass({
            pieceIds: selectedOpIds,
            reason,
          });
          setToast({
            kind: 'success',
            message: `Bypassed step across ${res.affectedPieceCount} piece(s).`,
          });
        }
      } else if (mode === 'reopen') {
        if (scopeAllPieces) {
          if (!snapshotStepId) {
            setToast({ kind: 'error', message: 'Select a completed/bypassed step to reopen.' });
            return;
          }
          const res = await pmControlsApi.reopen({
            scProductId,
            snapshotStepId,
            reason,
          });
          setToast({
            kind: 'success',
            message: `Reopened step across ${res.affectedPieceCount} piece(s).`,
          });
        } else {
          // Backend reopen expects pieceOperationIds in the pieceIds field (exclusive of scProductId/snapshotStepId)
          const selectedOpIds = eligiblePieces
            .filter((p) => selectedPieceIds.includes(p.pieceId) && p.pieceOpId)
            .map((p) => p.pieceOpId as string);
          if (selectedOpIds.length === 0) {
            setToast({ kind: 'error', message: 'Select at least one eligible piece with a completed/bypassed operation.' });
            return;
          }
          const res = await pmControlsApi.reopen({
            pieceIds: selectedOpIds,
            reason,
          });
          setToast({
            kind: 'success',
            message: `Reopened step across ${res.affectedPieceCount} piece(s).`,
          });
        }
      } else if (mode === 'add') {
        if (!masterOpId) {
          setToast({ kind: 'error', message: 'Select an operation to add.' });
          return;
        }
        // Backend requires EXACTLY ONE scope: scProductId OR pieceIds
        const res = await pmControlsApi.addAdhoc({
          ...(scopeAllPieces ? { scProductId } : { pieceIds: selectedPieceIds }),
          masterOperationId: masterOpId,
          insertPosition: Math.max(1, insertPosition),
          reason,
        });
        setToast({
          kind: 'success',
          message: `Added ad-hoc operation affecting ${res.affectedPieceCount} piece(s).`,
        });
      } else if (mode === 'resequence') {
        const res = await pmControlsApi.resequence(
          scProductId,
          orderedSteps.map((s) => s.snapshotStepId),
          reason,
        );
        setToast({
          kind: 'success',
          message: `Resequenced ${orderedSteps.length} step(s) (${res.affectedPieceCount} piece(s) updated).`,
        });
      }
      setControlReason('');
      setSelectedPieceIds([]);
      await refreshAll();
    } catch (err) {
      setToast({
        kind: 'error',
        message: err instanceof Error ? err.message : 'Operation control action failed.',
      });
    } finally {
      setSubmitting(false);
    }
  };

  const handleUnschedule = async (): Promise<void> => {
    if (selectedScheduledIds.length === 0) return;
    if (reassignReason.trim().length < 10) {
      setToast({ kind: 'error', message: 'Please enter a reason (at least 10 characters).' });
      return;
    }
    setReassignBusy(true);
    try {
      const res = await pmControlsApi.unschedule(selectedScheduledIds, reassignReason.trim());
      setToast({
        kind: 'success',
        message: `Returned ${res.unscheduledCount} scheduled item(s) to the Waiting Hall.`,
      });
      setSelectedScheduledIds([]);
      setReassignReason('');
      await refreshAll();
    } catch (err) {
      setToast({ kind: 'error', message: err instanceof Error ? err.message : 'Unschedule failed.' });
    } finally {
      setReassignBusy(false);
    }
  };

  const handleReassign = async (): Promise<void> => {
    if (selectedScheduledIds.length === 0 || !targetOperatorId) return;
    if (reassignReason.trim().length < 10) {
      setToast({ kind: 'error', message: 'Please enter a reason (at least 10 characters).' });
      return;
    }
    setReassignBusy(true);
    try {
      const res = await pmControlsApi.reassign(
        selectedScheduledIds,
        targetOperatorId,
        targetMachineId || undefined,
        reassignReason.trim(),
      );
      setToast({
        kind: 'success',
        message: `Reassigned ${res.reassignedCount} scheduled item(s).`,
      });
      setSelectedScheduledIds([]);
      setReassignReason('');
      await refreshAll();
    } catch (err) {
      setToast({ kind: 'error', message: err instanceof Error ? err.message : 'Reassign failed.' });
    } finally {
      setReassignBusy(false);
    }
  };

  const scheduledRows = scheduledQuery.data ?? [];
  const allScheduledSelected =
    scheduledRows.length > 0 && selectedScheduledIds.length === scheduledRows.length;

  return (
    <div className="min-h-full bg-slate-50/60 p-6 space-y-5">
      {/* Header */}
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold tracking-tight text-slate-900">PM Control Center</h1>
          <p className="mt-1 text-sm text-slate-500">
            Audited exception controls for PM &amp; Admin: Bypass, Reopen, Add Ad-Hoc, Resequence,
            and Reassign/Unschedule scheduled jobs.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => void refreshAll()}
            className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 text-xs font-semibold text-slate-700 shadow-sm hover:bg-slate-50"
          >
            <RefreshCw className="h-3.5 w-3.5" />
            Refresh
          </button>
          <Link
            to="/planning/schedule"
            className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-slate-200 bg-white px-3 text-xs font-semibold text-slate-700 shadow-sm hover:bg-slate-50"
          >
            Schedule &amp; Tracker
            <ArrowRight className="h-3.5 w-3.5" />
          </Link>
        </div>
      </div>

      {/* Focused non-overlapping KPI strip */}
      <div className="grid grid-cols-1 gap-3 sm:grid-cols-4">
        <div className="rounded-xl border border-slate-200 bg-white px-4 py-3 shadow-sm">
          <div className="text-[11px] font-bold uppercase tracking-wider text-slate-500">
            Active Size Cards
          </div>
          <div className="mt-1 text-2xl font-bold tabular-nums text-slate-900">
            {scsQuery.data?.length ?? '—'}
          </div>
        </div>
        <div className="rounded-xl border border-slate-200 bg-white px-4 py-3 shadow-sm">
          <div className="text-[11px] font-bold uppercase tracking-wider text-slate-500">
            Scheduled Jobs (Reassignable)
          </div>
          <div className="mt-1 text-2xl font-bold tabular-nums text-indigo-700">
            {scheduledRows.length}
          </div>
        </div>
        <div className="rounded-xl border border-amber-200 bg-amber-50/50 px-4 py-3 shadow-sm">
          <div className="text-[11px] font-bold uppercase tracking-wider text-amber-700">
            Unreleased Pieces
          </div>
          <div className="mt-1 text-2xl font-bold tabular-nums text-amber-800">
            {boardUnreleasedQuery.data ?? '—'}
          </div>
        </div>
        <div className="rounded-xl border border-slate-200 bg-white px-4 py-3 shadow-sm">
          <div className="text-[11px] font-bold uppercase tracking-wider text-slate-500">
            Recent PM Overrides
          </div>
          <div className="mt-1 text-2xl font-bold tabular-nums text-slate-900">
            {historyQuery.data?.length ?? '—'}
          </div>
        </div>
      </div>

      {/* Toast */}
      {toast && (
        <div
          role="status"
          className={`flex items-center gap-2 rounded-lg border px-4 py-2.5 text-xs font-medium ${
            toast.kind === 'success'
              ? 'border-emerald-200 bg-emerald-50 text-emerald-800'
              : 'border-red-200 bg-red-50 text-red-700'
          }`}
        >
          {toast.kind === 'success' ? (
            <CheckCircle2 className="h-4 w-4 shrink-0" />
          ) : (
            <AlertCircle className="h-4 w-4 shrink-0" />
          )}
          <span>{toast.message}</span>
        </div>
      )}

      {/* Main Tabs */}
      <div className="flex flex-wrap gap-1.5 border-b border-slate-200 pb-2.5">
        {[
          { key: 'controls' as const, label: 'Exception Flow Controls', Icon: SlidersHorizontal },
          { key: 'reassign' as const, label: 'Reassign & Unschedule', Icon: UserCog },
          { key: 'history' as const, label: 'Intervention History', Icon: History },
        ].map(({ key, label, Icon }) => {
          const active = tab === key;
          return (
            <button
              key={key}
              type="button"
              onClick={() => setTab(key)}
              className={`inline-flex h-9 items-center gap-1.5 rounded-lg border px-3.5 text-xs font-semibold transition-colors ${
                active
                  ? 'border-slate-900 bg-slate-900 text-white'
                  : 'border-slate-200 bg-white text-slate-600 hover:bg-slate-50 hover:text-slate-900'
              }`}
            >
              <Icon className="h-3.5 w-3.5" />
              {label}
            </button>
          );
        })}
      </div>

      {/* TAB 1: EXCEPTION FLOW CONTROLS */}
      {tab === 'controls' && (
        <div className="space-y-4">
          {/* Action Mode Switcher */}
          <div className="grid grid-cols-2 gap-2.5 lg:grid-cols-4">
            {([
              { key: 'bypass', label: 'Bypass Step', desc: 'Skip PENDING / READY operations', Icon: FastForward, color: 'amber' },
              { key: 'reopen', label: 'Reopen Step', desc: 'Reopen PASSED / BYPASSED ops', Icon: RotateCcw, color: 'indigo' },
              { key: 'add', label: 'Add Ad-Hoc Op', desc: 'Insert extra IN_HOUSE / QC step', Icon: PlusCircle, color: 'emerald' },
              { key: 'resequence', label: 'Resequence', desc: 'Reorder unstarted PENDING steps', Icon: ArrowUpDown, color: 'slate' },
            ] as const).map(({ key, label, desc, Icon }) => {
              const active = mode === key;
              return (
                <button
                  key={key}
                  type="button"
                  onClick={() => {
                    setMode(key);
                    setSelectedPieceIds([]);
                  }}
                  className={`rounded-xl border p-3.5 text-left transition-all ${
                    active
                      ? 'border-indigo-600 bg-indigo-50/70 shadow-sm'
                      : 'border-slate-200 bg-white hover:bg-slate-50'
                  }`}
                >
                  <div className="flex items-center gap-2">
                    <Icon className={`h-4 w-4 ${active ? 'text-indigo-700' : 'text-slate-500'}`} />
                    <span className="text-sm font-bold text-slate-900">{label}</span>
                  </div>
                  <p className="mt-1 text-xs text-slate-500">{desc}</p>
                </button>
              );
            })}
          </div>

          {/* Guided SC -> Product -> Step Picker */}
          <div className="rounded-2xl border border-slate-200 bg-white p-5 shadow-sm space-y-4">
            <div className="grid grid-cols-1 gap-3 md:grid-cols-3">
              <div className="space-y-1">
                <label className="text-xs font-bold text-slate-700">1. Active Size Card</label>
                <select
                  value={scId}
                  onChange={(e) => {
                    setScId(e.target.value);
                    setScProductId('');
                    setSnapshotStepId('');
                    setSelectedPieceIds([]);
                  }}
                  className="h-10 w-full rounded-lg border border-slate-300 bg-white px-3 text-xs text-slate-800"
                >
                  <option value="">Select Size Card...</option>
                  {(scsQuery.data ?? []).map((sc) => (
                    <option key={sc.id} value={sc.id}>
                      {sc.scNumber} {sc.poNumber ? `(PO: ${sc.poNumber})` : ''} — {sc.pieceCount} pcs
                    </option>
                  ))}
                </select>
              </div>

              <div className="space-y-1">
                <label className="text-xs font-bold text-slate-700">2. Product Line</label>
                <select
                  value={scProductId}
                  disabled={!scId}
                  onChange={(e) => {
                    setScProductId(e.target.value);
                    setSnapshotStepId('');
                    setSelectedPieceIds([]);
                  }}
                  className="h-10 w-full rounded-lg border border-slate-300 bg-white px-3 text-xs text-slate-800 disabled:bg-slate-100"
                >
                  <option value="">{scId ? 'Select Product...' : 'Choose an SC first'}</option>
                  {(productsQuery.data ?? []).map((p) => (
                    <option key={p.scProductId} value={p.scProductId}>
                      {p.productName} ({p.pieceCount} pcs, {p.stepCount} steps)
                    </option>
                  ))}
                </select>
              </div>

              {(mode === 'bypass' || mode === 'reopen') && (
                <div className="space-y-1">
                  <label className="text-xs font-bold text-slate-700">3. Operation Step</label>
                  <select
                    value={snapshotStepId}
                    disabled={!scProductId}
                    onChange={(e) => {
                      setSnapshotStepId(e.target.value);
                      setSelectedPieceIds([]);
                    }}
                    className="h-10 w-full rounded-lg border border-slate-300 bg-white px-3 text-xs text-slate-800 disabled:bg-slate-100"
                  >
                    <option value="">{scProductId ? 'Select Step...' : 'Choose a Product first'}</option>
                    {(stepsQuery.data ?? []).map((s) => {
                      const eligible = mode === 'bypass' ? s.bypassableCount : s.reopenableCount;
                      return (
                        <option key={s.snapshotStepId} value={s.snapshotStepId}>
                          #{s.stepOrder} {s.operationName} ({s.operationKind || s.nodeType}) — {eligible} eligible
                        </option>
                      );
                    })}
                  </select>
                </div>
              )}

              {mode === 'add' && (
                <div className="space-y-1">
                  <label className="text-xs font-bold text-slate-700">3. Master Operation to Add</label>
                  <select
                    value={masterOpId}
                    disabled={!scProductId}
                    onChange={(e) => setMasterOpId(e.target.value)}
                    className="h-10 w-full rounded-lg border border-slate-300 bg-white px-3 text-xs text-slate-800 disabled:bg-slate-100"
                  >
                    <option value="">Select Operation...</option>
                    {(opsQuery.data ?? []).map((op) => (
                      <option key={op.id} value={op.id}>
                        {op.name} ({op.code} · {op.kind})
                      </option>
                    ))}
                  </select>
                </div>
              )}
            </div>

            {/* Mode-specific step area */}
            {scProductId && mode === 'add' && (
              <div className="flex flex-wrap items-center gap-3 rounded-xl border border-slate-200 bg-slate-50 px-4 py-3 text-xs">
                <label className="font-semibold text-slate-700">Insert at step position:</label>
                <input
                  type="number"
                  min={1}
                  max={
                    (stepsQuery.data ?? []).reduce((max, s) => Math.max(max, s.stepOrder), 0) + 1
                  }
                  value={insertPosition}
                  onChange={(e) => setInsertPosition(Math.max(1, Number(e.target.value)))}
                  className="h-8 w-20 rounded border border-slate-300 bg-white px-2 text-center font-semibold"
                />
                <span className="text-slate-500">
                  (Current flow has {stepsQuery.data?.length ?? 0} operation step(s), max step
                  order {(stepsQuery.data ?? []).reduce((max, s) => Math.max(max, s.stepOrder), 0)})
                </span>
              </div>
            )}

            {scProductId && mode === 'resequence' && (
              <div className="space-y-2 rounded-xl border border-slate-200 bg-slate-50/70 p-4">
                <div className="text-xs font-bold uppercase tracking-wider text-slate-500">
                  Drag / Reorder Steps (use arrows)
                </div>
                {orderedSteps.length === 0 ? (
                  <p className="text-xs text-slate-500">No product-level steps found.</p>
                ) : (
                  <div className="space-y-1.5">
                    {orderedSteps.map((s, idx) => (
                      <div
                        key={s.snapshotStepId}
                        className="flex items-center justify-between gap-3 rounded-lg border border-slate-200 bg-white px-3 py-2 text-xs"
                      >
                        <div className="flex items-center gap-2.5">
                          <span className="flex h-6 w-6 items-center justify-center rounded bg-slate-100 font-mono font-bold text-slate-700">
                            {idx + 1}
                          </span>
                          <div>
                            <div className="font-semibold text-slate-900">
                              {s.operationName}{' '}
                              {s.extraProcess && (
                                <span className="ml-1 rounded bg-emerald-50 px-1.5 py-0.5 text-[10px] font-bold text-emerald-700">
                                  Ad-Hoc
                                </span>
                              )}
                            </div>
                            <div className="text-[11px] text-slate-500">
                              {s.operationKind || s.nodeType} · {s.pendingCount}/{s.totalPieceOps} pending
                              {!s.canResequence && ' · Already started (locked)'}
                            </div>
                          </div>
                        </div>
                        <div className="flex items-center gap-1">
                          <button
                            type="button"
                            disabled={idx === 0}
                            onClick={() => moveStep(idx, -1)}
                            className="flex h-7 w-7 items-center justify-center rounded border border-slate-200 bg-white text-slate-600 hover:bg-slate-100 disabled:opacity-35"
                            title="Move up"
                          >
                            <ArrowUp className="h-3.5 w-3.5" />
                          </button>
                          <button
                            type="button"
                            disabled={idx === orderedSteps.length - 1}
                            onClick={() => moveStep(idx, 1)}
                            className="flex h-7 w-7 items-center justify-center rounded border border-slate-200 bg-white text-slate-600 hover:bg-slate-100 disabled:opacity-35"
                            title="Move down"
                          >
                            <ArrowDown className="h-3.5 w-3.5" />
                          </button>
                        </div>
                      </div>
                    ))}
                  </div>
                )}
              </div>
            )}

            {/* Piece Scope Selector for Bypass / Reopen / Add */}
            {scProductId && mode !== 'resequence' && (
              <div className="space-y-2.5 rounded-xl border border-slate-200 bg-slate-50/70 p-4">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <div className="flex items-center gap-4 text-xs font-semibold text-slate-700">
                    <label className="inline-flex cursor-pointer items-center gap-1.5">
                      <input
                        type="radio"
                        checked={scopeAllPieces}
                        onChange={() => {
                          setScopeAllPieces(true);
                          setSelectedPieceIds([]);
                        }}
                      />
                      Apply to entire Product Line
                    </label>
                    <label className="inline-flex cursor-pointer items-center gap-1.5">
                      <input
                        type="radio"
                        checked={!scopeAllPieces}
                        onChange={() => setScopeAllPieces(false)}
                      />
                      Pick specific pieces ({selectedPieceIds.length} selected)
                    </label>
                  </div>

                  {!scopeAllPieces && eligiblePieces.length > 0 && (
                    <button
                      type="button"
                      onClick={() =>
                        setSelectedPieceIds(
                          selectedPieceIds.length === eligiblePieces.length
                            ? []
                            : eligiblePieces.map((p) => p.pieceId),
                        )
                      }
                      className="text-xs font-semibold text-indigo-600 hover:underline"
                    >
                      {selectedPieceIds.length === eligiblePieces.length ? 'Clear all' : 'Select all eligible'}
                    </button>
                  )}
                </div>

                {selectedStep && (
                  <p className="text-[11px] text-slate-500">
                    Step #{selectedStep.stepOrder} <strong>{selectedStep.operationName}</strong>:{' '}
                    {selectedStep.bypassableCount} bypassable · {selectedStep.reopenableCount} reopenable ·{' '}
                    {selectedStep.totalPieceOps} active piece-ops.
                  </p>
                )}

                {!scopeAllPieces && (
                  <div className="grid max-h-56 grid-cols-1 gap-1.5 overflow-y-auto sm:grid-cols-2 lg:grid-cols-3">
                    {eligiblePieces.length === 0 ? (
                      <div className="col-span-full py-4 text-xs text-slate-500">
                        No eligible pieces found for this action.
                      </div>
                    ) : (
                      eligiblePieces.map((p) => {
                        const checked = selectedPieceIds.includes(p.pieceId);
                        return (
                          <label
                            key={p.pieceId}
                            className={`flex cursor-pointer items-center justify-between gap-2 rounded-lg border px-3 py-2 text-xs transition-colors ${
                              checked
                                ? 'border-indigo-500 bg-indigo-50 text-indigo-900'
                                : 'border-slate-200 bg-white text-slate-700 hover:bg-slate-50'
                            }`}
                          >
                            <span className="flex items-center gap-2 font-mono font-semibold">
                              <input
                                type="checkbox"
                                checked={checked}
                                onChange={() => togglePiece(p.pieceId)}
                              />
                              {p.serialNumber}
                            </span>
                            <span className="rounded bg-slate-100 px-1.5 py-0.5 text-[10px] font-semibold text-slate-600">
                              {p.opStatus || p.pieceStatus}
                            </span>
                          </label>
                        );
                      })
                    )}
                  </div>
                )}
              </div>
            )}

            {/* Mandatory Reason & Submit */}
            <div className="flex flex-col gap-3 border-t border-slate-100 pt-4 sm:flex-row sm:items-end">
              <div className="flex-1 space-y-1">
                <div className="flex items-center justify-between text-xs">
                  <label htmlFor="pm-control-reason" className="font-bold text-slate-700">
                    Mandatory Audit Reason (min 11 characters)
                  </label>
                  <span
                    className={`font-mono text-[11px] ${
                      controlReason.trim().length > 10 ? 'text-emerald-700' : 'text-slate-400'
                    }`}
                  >
                    {controlReason.trim().length} / 11+
                  </span>
                </div>
                <input
                  id="pm-control-reason"
                  type="text"
                  value={controlReason}
                  onChange={(e) => setControlReason(e.target.value)}
                  placeholder="Explain why this routing override is needed (recorded in Audit Logs)..."
                  className="h-10 w-full rounded-lg border border-slate-300 px-3 text-xs text-slate-900 focus:border-indigo-500 focus:outline-none focus:ring-2 focus:ring-indigo-100"
                />
              </div>

              <button
                type="button"
                disabled={
                  submitting ||
                  !scProductId ||
                  controlReason.trim().length <= 10 ||
                  (!scopeAllPieces && mode !== 'resequence' && selectedPieceIds.length === 0) ||
                  (mode === 'resequence' &&
                    orderedSteps.map((s) => s.snapshotStepId).join(',') ===
                      (stepsQuery.data ?? [])
                        .filter((s) => !s.extraProcess)
                        .map((s) => s.snapshotStepId)
                        .join(','))
                }
                onClick={() => void handleControlSubmit()}
                className={`h-10 shrink-0 rounded-lg px-5 text-xs font-bold text-white shadow-sm disabled:cursor-not-allowed disabled:opacity-45 ${
                  mode === 'bypass'
                    ? 'bg-amber-600 hover:bg-amber-700'
                    : mode === 'reopen'
                      ? 'bg-indigo-600 hover:bg-indigo-700'
                      : mode === 'add'
                        ? 'bg-emerald-600 hover:bg-emerald-700'
                        : 'bg-slate-800 hover:bg-slate-900'
                }`}
              >
                {submitting
                  ? 'Applying...'
                  : mode === 'bypass'
                    ? 'Execute Bypass'
                    : mode === 'reopen'
                      ? 'Execute Reopen'
                      : mode === 'add'
                        ? 'Add Ad-Hoc Operation'
                        : 'Save New Sequence'}
              </button>
            </div>
          </div>
        </div>
      )}

      {/* TAB 2: REASSIGN & UNSCHEDULE */}
      {tab === 'reassign' && (
        <div className="space-y-4">
          <div className="flex flex-wrap items-center gap-2.5 rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
            <select
              value={filterScId}
              onChange={(e) => {
                setFilterScId(e.target.value);
                setSelectedScheduledIds([]);
              }}
              className="h-9 rounded-lg border border-slate-300 bg-white px-3 text-xs text-slate-700"
            >
              <option value="">All SCs</option>
              {(scsQuery.data ?? []).map((sc) => (
                <option key={sc.id} value={sc.id}>{sc.scNumber}</option>
              ))}
            </select>
            <select
              value={filterOpUserId}
              onChange={(e) => {
                setFilterOpUserId(e.target.value);
                setSelectedScheduledIds([]);
              }}
              className="h-9 rounded-lg border border-slate-300 bg-white px-3 text-xs text-slate-700"
            >
              <option value="">All Operators</option>
              {(optionsQuery.data?.operators ?? []).map((op) => (
                <option key={op.id} value={op.id}>{op.label}</option>
              ))}
            </select>
            <span className="ml-auto text-xs text-slate-500">
              {selectedScheduledIds.length} selected
            </span>
          </div>

          {selectedScheduledIds.length > 0 && (
            <div className="flex flex-wrap items-end gap-2.5 rounded-xl border border-indigo-200 bg-indigo-50/70 p-4">
              <div className="space-y-1">
                <label className="text-[11px] font-bold text-indigo-900">New Operator</label>
                <select
                  value={targetOperatorId}
                  onChange={(e) => setTargetOperatorId(e.target.value)}
                  className="h-9 rounded-lg border border-indigo-200 bg-white px-2.5 text-xs"
                >
                  <option value="">Select Operator...</option>
                  {(optionsQuery.data?.operators ?? []).map((op) => (
                    <option key={op.id} value={op.id}>{op.label}</option>
                  ))}
                </select>
              </div>
              <div className="space-y-1">
                <label className="text-[11px] font-bold text-indigo-900">Machine (optional)</label>
                <select
                  value={targetMachineId}
                  onChange={(e) => setTargetMachineId(e.target.value)}
                  className="h-9 rounded-lg border border-indigo-200 bg-white px-2.5 text-xs"
                >
                  <option value="">Keep / Unchanged</option>
                  {(optionsQuery.data?.machines ?? []).map((m) => (
                    <option key={m.id} value={m.id}>{m.label}</option>
                  ))}
                </select>
              </div>
              <div className="min-w-[200px] flex-1 space-y-1">
                <label className="text-[11px] font-bold text-indigo-900">Reason (min 10 chars)</label>
                <input
                  type="text"
                  value={reassignReason}
                  onChange={(e) => setReassignReason(e.target.value)}
                  placeholder="Why reassign or return to Waiting Hall?"
                  className="h-9 w-full rounded-lg border border-indigo-200 bg-white px-3 text-xs"
                />
              </div>
              <button
                type="button"
                disabled={reassignBusy || !targetOperatorId || reassignReason.trim().length < 10}
                onClick={() => void handleReassign()}
                className="inline-flex h-9 items-center gap-1.5 rounded-lg bg-indigo-600 px-3.5 text-xs font-semibold text-white hover:bg-indigo-700 disabled:opacity-45"
              >
                <UserCog className="h-3.5 w-3.5" />
                Reassign
              </button>
              <button
                type="button"
                disabled={reassignBusy || reassignReason.trim().length < 10}
                onClick={() => void handleUnschedule()}
                className="inline-flex h-9 items-center gap-1.5 rounded-lg border border-amber-300 bg-amber-50 px-3.5 text-xs font-semibold text-amber-800 hover:bg-amber-100 disabled:opacity-45"
              >
                <Undo2 className="h-3.5 w-3.5" />
                Return to Waiting Hall
              </button>
            </div>
          )}

          <div className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm">
            <div className="overflow-x-auto">
              <table className="w-full min-w-[780px] border-collapse text-left text-xs">
                <thead>
                  <tr className="border-b border-slate-200 bg-slate-50/80 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                    <th className="w-10 px-4 py-3">
                      <input
                        type="checkbox"
                        checked={allScheduledSelected}
                        onChange={() =>
                          setSelectedScheduledIds(
                            allScheduledSelected ? [] : scheduledRows.map((r) => r.pieceOpId),
                          )
                        }
                      />
                    </th>
                    <th className="px-4 py-3">SC / Product</th>
                    <th className="px-4 py-3">Piece</th>
                    <th className="px-4 py-3">Operation</th>
                    <th className="px-4 py-3">Current Operator</th>
                    <th className="px-4 py-3">Machine</th>
                    <th className="px-4 py-3">Status</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {scheduledQuery.isLoading ? (
                    <tr><td colSpan={7} className="px-4 py-8 text-center text-slate-500">Loading scheduled jobs...</td></tr>
                  ) : scheduledRows.length === 0 ? (
                    <tr><td colSpan={7} className="px-4 py-8 text-center text-slate-500">No scheduled READY/OPENED jobs found.</td></tr>
                  ) : (
                    scheduledRows.map((r) => {
                      const checked = selectedScheduledIds.includes(r.pieceOpId);
                      return (
                        <tr key={r.pieceOpId} className={checked ? 'bg-indigo-50/40' : 'hover:bg-slate-50/60'}>
                          <td className="px-4 py-2.5">
                            <input
                              type="checkbox"
                              checked={checked}
                              onChange={() =>
                                setSelectedScheduledIds((prev) =>
                                  prev.includes(r.pieceOpId)
                                    ? prev.filter((id) => id !== r.pieceOpId)
                                    : [...prev, r.pieceOpId],
                                )
                              }
                            />
                          </td>
                          <td className="px-4 py-2.5">
                            <div className="font-mono font-semibold text-indigo-700">{r.scNumber}</div>
                            <div className="text-[11px] text-slate-500">{r.productName}</div>
                          </td>
                          <td className="px-4 py-2.5 font-mono text-slate-800">{r.serialNumber}</td>
                          <td className="px-4 py-2.5 font-medium text-slate-800">{r.operationName}</td>
                          <td className="px-4 py-2.5 text-slate-700">{r.operatorName}</td>
                          <td className="px-4 py-2.5 text-slate-600">{r.machineName}</td>
                          <td className="px-4 py-2.5">
                            <span className="rounded-full border border-slate-200 bg-slate-100 px-2 py-0.5 text-[10px] font-bold text-slate-700">
                              {r.status}
                            </span>
                          </td>
                        </tr>
                      );
                    })
                  )}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      )}

      {/* TAB 3: INTERVENTION HISTORY */}
      {tab === 'history' && (
        <div className="overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-sm">
          <div className="overflow-x-auto">
            <table className="w-full min-w-[760px] border-collapse text-left text-xs">
              <thead>
                <tr className="border-b border-slate-200 bg-slate-50/80 text-[11px] font-bold uppercase tracking-wider text-slate-500">
                  <th className="px-4 py-3">When (IST)</th>
                  <th className="px-4 py-3">By</th>
                  <th className="px-4 py-3">Action</th>
                  <th className="px-4 py-3">Entity</th>
                  <th className="px-4 py-3">Reason</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {historyQuery.isLoading ? (
                  <tr><td colSpan={5} className="px-4 py-8 text-center text-slate-500">Loading history...</td></tr>
                ) : (historyQuery.data ?? []).length === 0 ? (
                  <tr><td colSpan={5} className="px-4 py-8 text-center text-slate-500">No PM interventions recorded yet.</td></tr>
                ) : (
                  (historyQuery.data ?? []).map((h) => (
                    <tr key={h.id} className="hover:bg-slate-50/60">
                      <td className="px-4 py-2.5 whitespace-nowrap text-slate-600">{formatIst(h.createdAt)}</td>
                      <td className="px-4 py-2.5 font-semibold text-slate-900">{h.actorName}</td>
                      <td className="px-4 py-2.5">
                        <span
                          className={`rounded-full border px-2 py-0.5 text-[10px] font-bold ${
                            ACTION_BADGE[h.action] ?? 'border-slate-200 bg-slate-100 text-slate-700'
                          }`}
                        >
                          {h.action}
                        </span>
                      </td>
                      <td className="px-4 py-2.5 font-mono text-[11px] text-slate-600">
                        {h.entityType} · {h.entityId}
                      </td>
                      <td className="max-w-md truncate px-4 py-2.5 text-slate-700" title={extractReason(h.detailsJson)}>
                        {extractReason(h.detailsJson)}
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </div>
  );
}
