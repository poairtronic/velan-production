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
  assignedToMeCount?: number;
  assignedPieceCount?: number;
  assignedUserId?: string | null;
  assignedUserName?: string | null;
}

export interface EligibleQcUser {
  id: string;
  name: string;
  employeeId?: string;
}

export interface QcParameterSpec {
  parameterId: string;
  code?: string;
  name?: string;
  parameterCode?: string;
  parameterName?: string;
  kind: 'STATIC' | 'DYNAMIC' | string;
  dataType: 'NUMERIC' | 'YES_NO' | 'BOOLEAN' | 'TEXT' | 'SINGLE_SELECT' | 'DROPDOWN' | 'IMAGE' | 'SIGNATURE' | string;
  unit?: string;
  min?: number | null;
  max?: number | null;
  target?: number | null;
  minValue?: number | null;
  maxValue?: number | null;
  targetValue?: number | null;
  staticValue?: number | null;
  staticText?: string | null;
  expectedBool?: boolean | null;
  expectedOptionCode?: string | null;
  expectedOptionLabel?: string | null;
  missing?: boolean;
  isOptional?: boolean;
}

export interface QcOperatorCellValue {
  valNumeric?: number | null;
  valBool?: boolean | null;
  valText?: string | null;
  valOptionCode?: string | null;
  valOptionLabel?: string | null;
  valFileId?: string | null;
  result?: string | null;
  toleranceFlag?: string | null;
  submittedAt?: string | null;
  submittedBy?: string | null;
}

export interface QcGridCell {
  stepParameterId: string;
  operatorValue?: QcOperatorCellValue | null;
  qcValue?: {
    status?: string;
    valNumeric?: number | null;
    valBool?: boolean | null;
    valText?: string | null;
    valOptionCode?: string | null;
    valOptionLabel?: string | null;
    valFileId?: string | null;
    result?: string | null;
    toleranceFlag?: string | null;
  } | null;
}

export interface QcGridRow {
  pieceOperationId: string;
  pieceId: string;
  serialNumber: string;
  status: string;
  qcStartedAt?: string | null;
  qcStartedBy?: string | null;
  version: number;
  dcNumber?: string | null;
  vendorName?: string | null;
  qcAssignedTo?: string | null;
  qcAssignedToName?: string | null;
  qcDecidedAt?: string | null;
  qcDecidedBy?: string | null;
  qcRemark?: string | null;
  vendorRouted?: boolean;
  verificationMode?: string | null;
  vendorVerdictStatus?: string | null;
  vendorVerdict?: string | null;
  differsFromRm?: boolean;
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
    rows: Array<{
      pieceOperationId: string;
      version: number;
      cells: Array<{ stepParameterId: string; value: unknown }>;
      remark?: string;
    }>,
  ) =>
    apiRequest<{ savedRowCount: number; savedCellCount: number; rows: Array<{ pieceOperationId: string; version: number }> }>(
      '/api/v1/qc/piece-operations/grid',
      {
        method: 'PUT',
        body: { scProductId, snapshotStepId, rows },
      },
    ),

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
    pieceOperations: Array<{
      pieceOperationId: string;
      version: number;
      remark?: string;
      cells?: Array<{ stepParameterId: string; value: unknown }>;
      verdict?: 'PASS' | 'FAIL';
    }>,
    idempotencyKey: string,
  ) =>
    apiRequest<{
      submittedCount: number;
      incompleteCount: number;
      submittedPieces: Array<{ pieceOperationId: string; serialNumber: string; status: string }>;
      incompletePieces: Array<{
        pieceOperationId: string;
        serialNumber: string;
        predictedOutcome: string;
        reason?: string;
        missingRequiredParameters?: Array<{ name: string; code: string }>;
      }>;
    }>('/api/v1/qc/piece-operations/submit', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { scProductId, snapshotStepId, pieceOperations },
    }),

  getEligibleQcUsers: (sectionId: string) =>
    apiRequest<{ users: EligibleQcUser[] }>(`/api/v1/qc/piece-operations/eligible-users?sectionId=${sectionId}`),

  assignQcOperations: (payload: {
    scProductId: string;
    snapshotStepId: string;
    assigneeUserId: string | null;
    pieceOperationIds?: string[];
  }) =>
    apiRequest<{ assignedCount: number; assigneeUserId: string | null }>('/api/v1/qc/piece-operations/assign', {
      method: 'PUT',
      body: payload,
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
    apiRequest<{
      items?: Array<{
        exceptionId: string;
        scId: string;
        scNumber: string;
        poNumber?: string;
        scProductId: string;
        productName: string;
        rejectedPieceId: string;
        rejectedSerialNumber: string;
        replacementPieceId: string;
        replacementSerialNumber: string;
        lineageDepth: number;
        executedAt?: string;
      }>;
      content?: Array<{
        exceptionId: string;
        scId: string;
        scNumber: string;
        poNumber?: string;
        scProductId: string;
        productName: string;
        rejectedPieceId: string;
        rejectedSerialNumber: string;
        replacementPieceId: string;
        replacementSerialNumber: string;
        lineageDepth: number;
        executedAt?: string;
      }>;
    } | Array<{ pieceId: string; serialNumber: string; scNumber: string; productName: string; status: string }>>(
      '/api/v1/qc/exceptions/awaiting-replacement-release?page=0&size=200',
    ),

  releaseReplacement: (pieceId: string, idempotencyKey: string) =>
    apiRequest<void>(`/api/v1/qc/replacements/${pieceId}/release`, {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
    }),

  // S6: Attention & RM for Rejection
  listAttention: (status?: string) => {
    const qs = new URLSearchParams();
    if (status) qs.set('status', status);
    qs.set('size', '200');
    return apiRequest<AttentionItem[]>(`/api/v1/qc/exceptions/attention?${qs.toString()}`);
  },

  getAttentionOptions: (scProductId: string, snapshotStepId: string) =>
    apiRequest<{
      earlierOperations: Array<{
        snapshot_step_id: string;
        step_order: number;
        operation_id: string;
        operation_code: string;
        operation_name: string;
        operation_kind: string;
      }>;
      extraOperations: Array<{
        operation_id: string;
        operation_code: string;
        operation_name: string;
        operation_kind: string;
      }>;
    }>(`/api/v1/qc/exceptions/attention-options?scProductId=${scProductId}&snapshotStepId=${snapshotStepId}`),

  decideAndExecute: (
    payload: {
      exceptions: Array<{ exceptionId: string; expectedVersion: number }>;
      action: 'CONTINUE' | 'EXTRA_PROCESS' | 'RETURN' | 'REJECT_AND_RESTART';
      reason?: string;
      extraOperationId?: string;
      customToleranceRows?: Array<{
        parameterName: string;
        minValue: number;
        maxValue: number;
        targetValue: number;
      }>;
      targetSnapshotStepId?: string;
      returnMode?: 'RANGE' | 'SINGLE_SKIP' | 'SINGLE_PLUS_FAILED';
    },
    idempotencyKey: string,
  ) =>
    apiRequest<{ action: string; processedCount: number }>('/api/v1/qc/exceptions/decide-and-execute', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: payload,
    }),

  previewReplacementTolerance: async (pieceIds: string[], file: File) => {
    const form = new FormData();
    pieceIds.forEach((id) => form.append('pieceIds', id));
    form.append('file', file);
    const { buildApiUrl, getAccessToken } = await import('@/lib/api/client');
    const token = getAccessToken();
    const res = await fetch(buildApiUrl('/api/v1/qc/replacements/tolerance-preview'), {
      method: 'POST',
      headers: token ? { Authorization: `Bearer ${token}` } : {},
      body: form,
    });
    if (!res.ok) {
      const txt = await res.text();
      throw new Error(txt || `HTTP ${res.status}`);
    }
    return (await res.json()) as {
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
      operationsWithoutTolerance?: Array<{
        stepOrder: number;
        operationCode: string;
        operationName: string;
      }>;
    };
  },

  releaseReplacementsWithTolerance: async (
    pieceIds: string[],
    mode: 'SAME' | 'UPLOAD_NEW',
    note: string,
    file: File | null,
    idempotencyKey: string,
  ) => {
    const form = new FormData();
    pieceIds.forEach((id) => form.append('pieceIds', id));
    form.append('mode', mode);
    if (note.trim()) form.append('note', note.trim());
    if (mode === 'UPLOAD_NEW' && file) form.append('file', file);
    const { buildApiUrl, getAccessToken } = await import('@/lib/api/client');
    const token = getAccessToken();
    const res = await fetch(buildApiUrl('/api/v1/qc/replacements/release-with-tolerance'), {
      method: 'POST',
      headers: {
        'Idempotency-Key': idempotencyKey,
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: form,
    });
    if (!res.ok) {
      const txt = await res.text();
      throw new Error(txt || `HTTP ${res.status}`);
    }
    return (await res.json()) as { mode: string; releasedCount: number };
  },
};

export interface AttentionFailedValue {
  stepParameterId: string;
  parameterName: string;
  kind: string;
  dataType: string;
  unit?: string | null;
  minValue?: number | null;
  maxValue?: number | null;
  targetValue?: number | null;
  operatorValue?: string | null;
  qcValue?: string | null;
  operatorResult?: string | null;
  qcResult?: string | null;
}

export interface AttentionItem {
  exceptionId: string;
  scId: string;
  scNumber: string;
  scProductId: string;
  productName: string;
  snapshotStepId: string;
  stepOrder: number;
  operationId: string;
  operationName: string;
  pieceId: string;
  serialNumber: string;
  pieceOperationId: string;
  attemptNo: number;
  status: string;
  currentDisposition?: string | null;
  failDescription?: string | null;
  raisedBy?: string | null;
  raisedByName?: string | null;
  raisedAt?: string | null;
  version: number;
  values: AttentionFailedValue[];
}
