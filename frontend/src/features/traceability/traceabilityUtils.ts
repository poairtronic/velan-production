import type { ParameterTraceRow, StepTraceItem } from '@/lib/api/traceability';

const IST_FORMATTER = new Intl.DateTimeFormat('en-IN', {
  timeZone: 'Asia/Kolkata',
  day: '2-digit',
  month: 'short',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  hour12: true,
});

export function formatIst(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  return `${IST_FORMATTER.format(d)} IST`;
}

export function scStatusBadgeClass(status: string): string {
  switch (status) {
    case 'ACTIVE':
      return 'bg-blue-100 text-blue-800 border-blue-200';
    case 'COMPLETED':
      return 'bg-emerald-100 text-emerald-800 border-emerald-300';
    case 'DRAFT_INTAKE':
      return 'bg-slate-100 text-slate-700 border-slate-200';
    case 'CANCELLED':
      return 'bg-rose-100 text-rose-800 border-rose-200';
    case 'ARCHIVED':
      return 'bg-amber-100 text-amber-800 border-amber-200';
    default:
      return 'bg-slate-100 text-slate-700 border-slate-200';
  }
}

export function pieceStatusBadgeClass(status: string): string {
  switch (status) {
    case 'COMPLETED':
      return 'bg-emerald-100 text-emerald-800 border-emerald-300';
    case 'IN_PRODUCTION':
      return 'bg-blue-100 text-blue-800 border-blue-200';
    case 'IN_PRODUCTION_REWORK':
    case 'IN_PRODUCTION_EXTRA_PROCESS':
      return 'bg-amber-100 text-amber-900 border-amber-300';
    case 'ON_HOLD_QC_FAILED':
    case 'REJECTED':
    case 'SCRAPPED':
      return 'bg-rose-100 text-rose-800 border-rose-300';
    case 'AWAITING_MATERIAL':
    case 'AWAITING_REPLACEMENT_RELEASE':
      return 'bg-yellow-100 text-yellow-900 border-yellow-300';
    case 'CANCELLED':
      return 'bg-slate-200 text-slate-700 border-slate-300';
    default:
      return 'bg-slate-100 text-slate-700 border-slate-200';
  }
}

export function stepStatusBadgeClass(status: string): string {
  switch (status) {
    case 'PASSED':
      return 'bg-emerald-100 text-emerald-800 border-emerald-300';
    case 'CONCESSION_ACCEPTED':
      return 'bg-teal-100 text-teal-800 border-teal-300';
    case 'FAILED':
    case 'SUPERSEDED':
      return 'bg-rose-100 text-rose-800 border-rose-300';
    case 'BYPASSED':
      return 'bg-orange-100 text-orange-800 border-orange-300';
    case 'RESOLVED_BY_EXTRA':
      return 'bg-amber-100 text-amber-900 border-amber-300';
    case 'OPENED':
    case 'QC_IN_PROGRESS':
      return 'bg-sky-100 text-sky-800 border-sky-300';
    case 'QC_PENDING':
    case 'READY':
    case 'WAITING':
      return 'bg-indigo-100 text-indigo-800 border-indigo-200';
    case 'CANCELLED':
      return 'bg-slate-200 text-slate-600 border-slate-300';
    case 'UPCOMING':
    case 'PENDING':
    default:
      return 'bg-slate-100 text-slate-600 border-slate-200';
  }
}

export function resultPillClass(result: string | null | undefined, oot = false): string {
  if (result === 'FAIL') return 'bg-rose-100 text-rose-800 border-rose-300';
  if (oot) return 'bg-amber-100 text-amber-900 border-amber-300';
  if (result === 'PASS') return 'bg-emerald-100 text-emerald-800 border-emerald-300';
  if (result === 'NA') return 'bg-slate-100 text-slate-600 border-slate-200';
  return 'bg-slate-50 text-slate-500 border-slate-200';
}

export function paramHasIssue(param: ParameterTraceRow): boolean {
  return param.operatorOot || param.operatorResult === 'FAIL' || param.qcResult === 'FAIL';
}

export function stepHasIssue(step: StepTraceItem): boolean {
  return (
    step.status === 'FAILED' ||
    step.status === 'SUPERSEDED' ||
    step.status === 'CONCESSION_ACCEPTED' ||
    step.status === 'BYPASSED' ||
    step.isExtraProcess ||
    step.isPieceScopedAdhoc ||
    step.vendorVerdict === 'FAIL' ||
    step.vendorDiffersFromRm ||
    step.exceptions.length > 0 ||
    step.reworkCycles.length > 0 ||
    step.parameters.some(paramHasIssue)
  );
}

export type StepFilterMode = 'ALL' | 'ISSUES' | 'HIDE_UPCOMING';

export function filterSteps(steps: StepTraceItem[], mode: StepFilterMode): StepTraceItem[] {
  if (mode === 'ISSUES') return steps.filter(stepHasIssue);
  if (mode === 'HIDE_UPCOMING') return steps.filter((s) => !s.isUpcoming);
  return steps;
}
