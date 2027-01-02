import { apiRequest } from '@/lib/api/client';

export type ReconciliationResolutionCategory =
  | 'FIXED_AT_SOURCE'
  | 'FALSE_POSITIVE'
  | 'ACCEPTED_VARIANCE'
  | 'UNDER_INVESTIGATION';

export interface ReconciliationRunSummary {
  id: string;
  triggerType: 'SCHEDULED' | 'MANUAL' | string;
  status: 'RUNNING' | 'COMPLETED' | 'FAILED' | string;
  startedAt: string;
  completedAt?: string | null;
  totalItems: number;
  highCount: number;
  mediumCount: number;
  lowCount: number;
  errorMessage?: string | null;
}

export interface ReconciliationRunItem {
  id: string;
  runId: string;
  mismatchType: string;
  severity: 'HIGH' | 'MEDIUM' | 'LOW' | string;
  fingerprint: string;
  valueHash: string;
  entityRef: string;
  summary: string;
  detailJson: string;
  isNewHigh: boolean;
  ackStatus: 'UNACKNOWLEDGED' | 'ACKNOWLEDGED' | 'REOPENED' | string;
  resolutionCategory?: ReconciliationResolutionCategory | string | null;
  ackNote?: string | null;
  linkedReferenceId?: string | null;
  acknowledgedBy?: string | null;
  acknowledgedByName?: string | null;
  acknowledgedAt?: string | null;
  reopenedAt?: string | null;
  createdAt: string;
}

export interface ReconciliationPageResult<T> {
  items: T[];
  content?: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ReconciliationDashboardCounts {
  high: number;
  medium: number;
  low: number;
}

export const RESOLUTION_CATEGORY_LABELS: Record<ReconciliationResolutionCategory, string> = {
  FIXED_AT_SOURCE: 'Fixed at Source',
  FALSE_POSITIVE: 'False Positive',
  ACCEPTED_VARIANCE: 'Accepted Variance',
  UNDER_INVESTIGATION: 'Under Investigation',
};

export const reconciliationApi = {
  listRuns: (page = 0, size = 15) =>
    apiRequest<ReconciliationPageResult<ReconciliationRunSummary>>(
      `/api/v1/reconciliation/runs?page=${page}&size=${size}`,
    ),

  startRun: () =>
    apiRequest<{ runId: string }>('/api/v1/reconciliation/runs', { method: 'POST' }),

  dashboardCounts: () =>
    apiRequest<ReconciliationDashboardCounts>('/api/v1/reconciliation/dashboard-counts'),

  listRunItems: (
    runId: string,
    params?: {
      severity?: string | undefined;
      mismatchType?: string | undefined;
      ackStatus?: string | undefined;
      search?: string | undefined;
      page?: number | undefined;
      size?: number | undefined;
    },
  ) => {
    const qs = new URLSearchParams();
    if (params?.severity) qs.set('severity', params.severity);
    if (params?.mismatchType) qs.set('mismatchType', params.mismatchType);
    if (params?.ackStatus) qs.set('ackStatus', params.ackStatus);
    if (params?.search) qs.set('search', params.search);
    qs.set('page', String(params?.page ?? 0));
    qs.set('size', String(params?.size ?? 50));
    return apiRequest<ReconciliationPageResult<ReconciliationRunItem>>(
      `/api/v1/reconciliation/runs/${runId}/items?${qs.toString()}`,
    );
  },

  acknowledgeItem: (
    fingerprint: string,
    payload: {
      resolutionCategory: ReconciliationResolutionCategory;
      note: string;
      linkedReferenceId?: string;
    },
  ) =>
    apiRequest<{ fingerprint: string; status: string; resolutionCategory: string }>(
      `/api/v1/reconciliation/items/${encodeURIComponent(fingerprint)}/acknowledge`,
      {
        method: 'POST',
        body: payload,
      },
    ),
};
