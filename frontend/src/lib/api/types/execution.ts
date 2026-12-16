import { apiRequest } from '@/lib/api/client';

export interface WaitingQueueItem {
  pieceOperationId: string;
  pieceId: string;
  serialNumber: string;
  scId: string;
  productName: string;
  operationId: string;
  operationName: string;
  status: string;
  effectiveRoute: 'IN_HOUSE' | 'VENDOR' | 'QC' | string;
}

export interface DailyPriorityEntry {
  entryId: string;
  priorityDate: string;
  operatorId: string;
  operatorName?: string;
  assigneeInactive?: boolean;
  scId: string;
  scCode?: string;
  scProductId: string;
  productName?: string;
  snapshotStepId: string;
  operationId: string;
  operationName?: string;
  priorityRank: number;
  targetQuantity: number;
  completedQuantity?: number;
  pmNote?: string | null;
  status: string;
}

export interface DailyPriorityListResponse {
  priorityDate: string;
  entries: DailyPriorityEntry[];
}

export interface BoardStepSummary {
  sectionId: string;
  sectionCode?: string;
  sectionName?: string;
  operationId: string;
  operationCode?: string;
  operationName?: string;
  waitingCount?: number;
  readyCount?: number;
  inProgressCount?: number;
  qcPendingCount?: number;
  completedCount?: number;
}

export interface BoardPieceItem {
  pieceOperationId: string;
  pieceId: string;
  serialNumber: string;
  scId: string;
  scCode?: string;
  productName?: string;
  operationName?: string;
  status: string;
  effectiveRoute?: string;
  operatorName?: string;
  assigneeInactive?: boolean;
}

export const executionApi = {
  // Waiting Hall
  listWaitingQueue: (params?: { sectionId?: string | undefined; operationId?: string | undefined; productId?: string | undefined }) => {
    const qs = new URLSearchParams();
    if (params?.sectionId) qs.set('sectionId', params.sectionId);
    if (params?.operationId) qs.set('operationId', params.operationId);
    if (params?.productId) qs.set('productId', params.productId);
    const query = qs.toString();
    return apiRequest<WaitingQueueItem[]>(`/api/v1/pm/waiting-queue${query ? `?${query}` : ''}`);
  },

  scheduleToPending: (pieceOperationIds: string[], machineId: string | null, operatorId: string) =>
    apiRequest<{ scheduledCount: number }>('/api/v1/pm/waiting-queue/schedule', {
      method: 'POST',
      body: { pieceOperationIds, machineId, operatorId },
    }),

  unschedule: (pieceOperationIds: string[], reason: string) =>
    apiRequest<{ unscheduledCount: number }>('/api/v1/pm/waiting-queue/unschedule', {
      method: 'POST',
      body: { pieceOperationIds, reason },
    }),

  reassign: (pieceOperationIds: string[], operatorId: string, machineId: string | null, reason: string) =>
    apiRequest<{ reassignedCount: number }>('/api/v1/pm/waiting-queue/reassign', {
      method: 'POST',
      body: { pieceOperationIds, operatorId, machineId, reason },
    }),

  setPieceOperationRoute: (pieceOperationId: string, routeType: 'IN_HOUSE' | 'VENDOR') =>
    apiRequest<void>(`/api/v1/pm/piece-operations/${pieceOperationId}/route`, {
      method: 'POST',
      body: { routeType },
    }),

  // Daily Priorities (C3 Option A)
  listDailyPriorities: (priorityDate: string, operatorId?: string) => {
    const qs = new URLSearchParams({ priorityDate });
    if (operatorId) qs.set('operatorId', operatorId);
    return apiRequest<DailyPriorityListResponse>(`/api/v1/daily-priority?${qs.toString()}`);
  },

  reorderDailyPriorities: (priorityDate: string, operatorId: string, entryIds: string[]) =>
    apiRequest<DailyPriorityListResponse>('/api/v1/daily-priority/reorder', {
      method: 'PUT',
      body: { priorityDate, operatorId, entryIds },
    }),

  removeDailyPriority: (entryId: string, reason: string) =>
    apiRequest<DailyPriorityEntry>(`/api/v1/daily-priority/entries/${entryId}/remove`, {
      method: 'POST',
      body: { reason },
    }),

  reassignDailyPriority: (entryId: string, newOperatorId: string, reason: string) =>
    apiRequest<DailyPriorityEntry>(`/api/v1/daily-priority/entries/${entryId}/reassign`, {
      method: 'POST',
      body: { newOperatorId, reason },
    }),

  reassignFromInactive: (fromOperatorId: string, toOperatorId: string, priorityDate: string, reason: string) =>
    apiRequest<{ reassignedCount: number }>('/api/v1/daily-priority/reassign-from-inactive', {
      method: 'POST',
      body: { fromOperatorId, toOperatorId, priorityDate, reason },
    }),

  // PM Board & Operation Controls
  getSectionBoard: (date?: string, sectionId?: string) => {
    const qs = new URLSearchParams();
    if (date) qs.set('date', date);
    if (sectionId) qs.set('sectionId', sectionId);
    const query = qs.toString();
    return apiRequest<BoardStepSummary[]>(`/api/v1/worklists/board${query ? `?${query}` : ''}`);
  },

  getBoardPieces: (params: { date?: string; sectionId?: string; operationId?: string; status?: string; page?: number; size?: number }) => {
    const qs = new URLSearchParams();
    if (params.date) qs.set('date', params.date);
    if (params.sectionId) qs.set('sectionId', params.sectionId);
    if (params.operationId) qs.set('operationId', params.operationId);
    if (params.status) qs.set('status', params.status);
    if (params.page !== undefined) qs.set('page', String(params.page));
    if (params.size !== undefined) qs.set('size', String(params.size));
    return apiRequest<{ content: BoardPieceItem[]; totalElements: number }>(`/api/v1/worklists/board/pieces?${qs.toString()}`);
  },

  bypassOperations: (pieceIds: string[], snapshotStepId: string, reason: string, idempotencyKey: string) =>
    apiRequest<void>('/api/v1/operations/bypass', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { pieceIds, snapshotStepId, reason },
    }),

  reopenOperations: (pieceIds: string[], snapshotStepId: string, reason: string, idempotencyKey: string) =>
    apiRequest<void>('/api/v1/operations/reopen', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { pieceIds, snapshotStepId, reason },
    }),

  addAdhocOperation: (
    payload: { scProductId: string; operationId: string; afterStepId?: string | null; reason: string },
    idempotencyKey: string,
  ) =>
    apiRequest<void>('/api/v1/operations/add', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: payload,
    }),

  resequenceOperations: (scProductId: string, stepIds: string[], reason: string, idempotencyKey: string) =>
    apiRequest<void>(`/api/v1/sc-products/${scProductId}/operation-sequence`, {
      method: 'PUT',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { stepIds, reason },
    }),

  // Operator Execution (S5)
  getOperatorWorklist: (params?: { date?: string | undefined; operatorId?: string | undefined; page?: number | undefined; size?: number | undefined }) => {
    const qs = new URLSearchParams();
    if (params?.date) qs.set('date', params.date);
    if (params?.operatorId) qs.set('operatorId', params.operatorId);
    if (params?.page !== undefined) qs.set('page', String(params.page));
    if (params?.size !== undefined) qs.set('size', String(params.size));
    const query = qs.toString();
    return apiRequest<{
      priorityDate: string;
      operatorId: string;
      totalElements: number;
      entries: Array<{
        entryId: string;
        priorityRank: number;
        scId: string;
        scNumber: string;
        scProductId: string;
        productName: string;
        snapshotStepId: string;
        operationId: string;
        operationCode: string;
        operationName: string;
        targetQuantity?: number;
        pmNote?: string;
        readyCount: number;
        openedCount: number;
      }>;
      items: Array<{
        pieceOperationId: string;
        pieceId: string;
        serialNumber: string;
        operationStatus: string;
        scNumber: string;
        productName: string;
        operationName: string;
        entryId: string;
        version: number;
      }>;
    }>(`/api/v1/worklists/operator${query ? `?${query}` : ''}`);
  },

  openPieceOperations: (entryId: string, pieceOperationIds: string[], idempotencyKey: string) =>
    apiRequest<{ openedCount: number; alreadyOpenedCount: number }>('/api/v1/piece-operations/open', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { entryId, pieceOperationIds },
    }),

  getOperatorGrid: (entryId: string) =>
    apiRequest<{
      entryId: string;
      scId: string;
      scProductId: string;
      snapshotStepId: string;
      operationId: string;
      parameters: Array<{
        parameterId: string;
        parameterCode: string;
        parameterName: string;
        kind: string;
        dataType: string;
        required?: boolean;
        unit?: string;
        minValue?: number;
        maxValue?: number;
      }>;
      rows: Array<{
        pieceOperationId: string;
        pieceId: string;
        serialNumber: string;
        status: string;
        version: number;
        cells: Array<{
          stepParameterId: string;
          valNumeric?: number;
          valBool?: boolean;
          valText?: string;
          valOptionCode?: string;
          result?: string;
          toleranceFlag?: string;
        }>;
      }>;
    }>(`/api/v1/piece-operations/grid?entryId=${entryId}`),

  saveOperatorGrid: (
    entryId: string,
    rows: Array<{ pieceOperationId: string; version: number; cells: Array<{ stepParameterId: string; value: unknown }> }>,
  ) =>
    apiRequest<{ savedRowCount: number; savedCellCount: number }>('/api/v1/piece-operations/grid', {
      method: 'PUT',
      body: { entryId, rows },
    }),

  applyToAllOperatorGrid: (
    entryId: string,
    sourcePieceOperationId: string,
    targets: Array<{ pieceOperationId: string; version: number }>,
    overwrite = true,
  ) =>
    apiRequest<{ savedRowCount: number }>('/api/v1/piece-operations/grid/apply-to-all', {
      method: 'POST',
      body: { entryId, sourcePieceOperationId, targets, overwrite },
    }),

  reviewOperatorOperations: (entryId: string, pieceOperationIds: string[]) =>
    apiRequest<{
      completePieces: Array<{ pieceOperationId: string }>;
      incompletePieces: Array<{ pieceOperationId: string; missingRequiredParameters: string[] }>;
      staticMismatchCount: number;
      outOfToleranceCount: number;
    }>('/api/v1/piece-operations/review', {
      method: 'POST',
      body: { entryId, pieceOperationIds },
    }),

  submitOperatorOperations: (
    entryId: string,
    pieceOperations: Array<{ pieceOperationId: string; version: number }>,
    idempotencyKey: string,
  ) =>
    apiRequest<{ submittedCount: number; incompleteCount: number }>('/api/v1/piece-operations/submit', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { entryId, pieceOperations },
    }),

  // S8: Planning Schedule, Forecast & Capacity
  getPlanningSchedule: (date?: string) =>
    apiRequest<Array<{ operatorId: string; operatorName: string; machineId?: string; machineName: string; operationName: string; pieceCount: number }>>(
      `/api/v1/planning/schedule${date ? `?date=${date}` : ''}`,
    ),

  getPlanningForecast: (dailyCapacityPieces = 50) =>
    apiRequest<Array<{ scId: string; scNumber: string; remainingOps: number; estimatedDays: number; forecastCompletionDate: string }>>(
      `/api/v1/planning/forecast?dailyCapacityPieces=${dailyCapacityPieces}`,
    ),

  getPlanningCapacity: (date?: string, dailyCapacityPieces = 50) =>
    apiRequest<Array<{ operatorId: string; operatorName: string; scheduledPieces: number; dailyCapacityPieces: number; overCapacity: boolean }>>(
      `/api/v1/planning/capacity?dailyCapacityPieces=${dailyCapacityPieces}${date ? `&date=${date}` : ''}`,
    ),
};
