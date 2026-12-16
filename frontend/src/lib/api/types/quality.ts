import { apiRequest } from '@/lib/api/client';

export interface DispositionRequest {
  disposition: string;
  reason: string;
  expectedVersion: number;
}

export interface QcWorklistItem {
  pieceOperationId: string;
  pieceId: string;
  serialNumber: string;
  serialNo: number;
  pieceStatus: string;
  operationStatus: string;
  scId: string;
  scNumber: string;
  scProductId: string;
  productName: string;
  snapshotStepId: string;
  stepOrder: number;
  operationId: string;
  operationCode: string;
  operationName: string;
  sectionId: string;
  sectionCode: string;
  version: number;
  submittedAt?: string;
  qcStartedBy?: string;
  qcStartedAt?: string;
  operationKind: string;
  vendorDcTrackerId?: string;
  dcNumber?: string;
  vendorName?: string;
  qcRoute?: string;
}

export interface QcSummaryItem {
  scId: string;
  scNumber: string;
  scProductId: string;
  productName: string;
  snapshotStepId: string;
  stepOrder: number;
  operationId: string;
  operationCode: string;
  operationName: string;
  sectionId: string;
  sectionCode: string;
  qcPendingCount: number;
  qcInProgressCount: number;
  claimedByMeCount: number;
  operationKind: string;
}

export interface QcParameterSpec {
  parameterId: string;
  parameterCode: string;
  parameterName: string;
  kind: 'STATIC' | 'DYNAMIC' | string;
  dataType: 'NUMERIC' | 'BOOLEAN' | 'TEXT' | 'DROPDOWN' | 'IMAGE' | 'SIGNATURE' | string;
  required?: boolean;
  unit?: string;
  minValue?: number;
  maxValue?: number;
  targetValue?: number;
}

export interface QcGridCell {
  stepParameterId: string;
  qcValue?: {
    status?: string;
    valNumeric?: number;
    valBool?: boolean;
    valText?: string;
    valOptionCode?: string;
    valFileId?: string;
    result?: string;
    toleranceFlag?: string;
  } | null;
}

export interface QcGridRow {
  pieceOperationId: string;
  pieceId: string;
  serialNumber: string;
  status: string;
  qcStartedAt?: string;
  qcStartedBy?: string;
  version: number;
  dcNumber?: string;
  vendorName?: string;
  cells: QcGridCell[];
}

export interface QcGridResponse {
  scId: string;
  scProductId: string;
  snapshotStepId: string;
  operationId: string;
  sectionId: string;
  operationKind: string;
  parameters: QcParameterSpec[];
  rows: QcGridRow[];
}

export const qualityApi = {
  getQcWorklist: (params?: { date?: string; status?: string; page?: number; size?: number }) => {
    const qs = new URLSearchParams();
    if (params?.date) qs.set('date', params.date);
    if (params?.status) qs.set('status', params.status);
    if (params?.page !== undefined) qs.set('page', String(params.page));
    if (params?.size !== undefined) qs.set('size', String(params.size));
    const query = qs.toString();
    return apiRequest<{ items: QcWorklistItem[]; totalElements: number }>(`/api/v1/worklists/qc${query ? `?${query}` : ''}`);
  },

  getQcSummary: (date?: string) => {
    const qs = new URLSearchParams();
    if (date) qs.set('date', date);
    const query = qs.toString();
    return apiRequest<{ items: QcSummaryItem[] }>(`/api/v1/worklists/qc/summary${query ? `?${query}` : ''}`);
  },

  openQcOperations: (scProductId: string, snapshotStepId: string, pieceOperationIds: string[], idempotencyKey: string) =>
    apiRequest<{ openedCount: number }>('/api/v1/qc/piece-operations/open', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { scProductId, snapshotStepId, pieceOperationIds },
    }),

  getQcGrid: (scProductId: string, snapshotStepId: string) =>
    apiRequest<QcGridResponse>(`/api/v1/qc/piece-operations/grid?scProductId=${scProductId}&snapshotStepId=${snapshotStepId}`),

  saveQcGrid: (
    scProductId: string,
    snapshotStepId: string,
    rows: Array<{ pieceOperationId: string; version: number; cells: Array<{ stepParameterId: string; value: unknown }> }>,
  ) =>
    apiRequest<{ savedRowCount: number; savedCellCount: number }>('/api/v1/qc/piece-operations/grid', {
      method: 'PUT',
      body: { scProductId, snapshotStepId, rows },
    }),

  reviewQcOperations: (scProductId: string, snapshotStepId: string, pieceOperationIds: string[]) =>
    apiRequest<{
      completePieces: Array<{ pieceOperationId: string; predictedOutcome: string }>;
      incompletePieces: Array<{ pieceOperationId: string; missingRequiredParameters: string[] }>;
      staticMismatchCount: number;
      outOfToleranceCount: number;
    }>('/api/v1/qc/piece-operations/review', {
      method: 'POST',
      body: { scProductId, snapshotStepId, pieceOperationIds },
    }),

  submitQcOperations: (
    scProductId: string,
    snapshotStepId: string,
    pieceOperations: Array<{ pieceOperationId: string; version: number }>,
    idempotencyKey: string,
  ) =>
    apiRequest<{ submittedCount: number; incompleteCount: number }>('/api/v1/qc/piece-operations/submit', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { scProductId, snapshotStepId, pieceOperations },
    }),

  releaseQcOperations: (
    scProductId: string,
    snapshotStepId: string,
    pieceOperationIds: string[],
    reason: string,
    idempotencyKey: string,
  ) =>
    apiRequest<{ releasedCount: number }>('/api/v1/qc/piece-operations/release', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { scProductId, snapshotStepId, pieceOperationIds, reason },
    }),

  // S6: Exceptions, Dispositions & Replacement Release
  listExceptions: (params?: { status?: string | undefined; scId?: string | undefined; page?: number | undefined; size?: number | undefined }) => {
    const qs = new URLSearchParams();
    if (params?.status) qs.set('status', params.status);
    if (params?.scId) qs.set('scId', params.scId);
    if (params?.page !== undefined) qs.set('page', String(params.page));
    if (params?.size !== undefined) qs.set('size', String(params.size));
    const query = qs.toString();
    return apiRequest<{
      items: Array<{
        exceptionId: string;
        pieceId: string;
        serialNumber: string;
        scNumber: string;
        productName: string;
        operationName: string;
        status: string;
        disposition?: string;
        ecrStatus?: string;
        version: number;
      }>;
      totalElements: number;
    }>(`/api/v1/qc/exceptions${query ? `?${query}` : ''}`);
  },

  getExceptionDetail: (exceptionId: string) =>
    apiRequest<{
      exceptionId: string;
      pieceId: string;
      serialNumber: string;
      status: string;
      disposition?: string;
      reason?: string;
      ecrStatus?: string;
      version: number;
    }>(`/api/v1/qc/exceptions/${exceptionId}`),

  decideDisposition: (
    exceptionId: string,
    payload: { disposition: string; reason: string; expectedVersion: number },
    idempotencyKey: string,
  ) =>
    apiRequest<void>(`/api/v1/qc/exceptions/${exceptionId}/disposition`, {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: payload,
    }),

  executeDisposition: (
    exceptionId: string,
    payload: {
      executionType: 'CONTINUE' | 'EXTRA_PROCESS' | 'RETURN' | 'REJECT_AND_RESTART';
      reason: string;
      extraOperationId?: string | undefined;
      targetSnapshotStepId?: string | undefined;
      expectedVersion: number;
    },
    idempotencyKey: string,
  ) =>
    apiRequest<void>(`/api/v1/qc/exceptions/${exceptionId}/execute`, {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: payload,
    }),

  listAwaitingReplacementRelease: () =>
    apiRequest<Array<{ pieceId: string; serialNumber: string; scNumber: string; productName: string; status: string }>>(
      '/api/v1/qc/exceptions/awaiting-replacement-release',
    ),

  releaseReplacement: (pieceId: string, idempotencyKey: string) =>
    apiRequest<void>(`/api/v1/qc/replacements/${pieceId}/release`, {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
    }),
};
