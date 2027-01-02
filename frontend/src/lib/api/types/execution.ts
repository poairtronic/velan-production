import { apiRequest } from '@/lib/api/client';

export interface WaitingQueuePieceRef {
  pieceOperationId: string;
  pieceId: string;
  serialNumber: string;
  status: string;
}

export interface WaitingQueueGroupItem {
  groupKey: string;
  scId: string;
  scNumber: string;
  poNumber: string;
  scProductId: string;
  productId: string;
  productName: string;
  operationFamilyId?: string;
  operationFamilyName?: string;
  snapshotStepId: string;
  operationId: string;
  operationName: string;
  sectionId: string;
  operationKind: string;
  stepsCompleted: number;
  stepsTotal: number;
  lastCompletedOperation?: string;
  quantity: number;
  pieces: WaitingQueuePieceRef[];
}

export interface WaitingQueuePageResponse {
  items: WaitingQueueGroupItem[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface DailyPriorityEntry {
  id: string;
  entryId?: string;
  priorityDate: string;
  operatorId: string;
  operatorName?: string;
  assigneeInactive?: boolean;
  scId: string;
  scNumber?: string;
  scCode?: string;
  scProductId: string;
  productName?: string;
  productQuantity?: number;
  snapshotStepId: string;
  stepOrder?: number;
  operationId: string;
  operationCode?: string;
  operationName?: string;
  sectionId?: string;
  priorityRank: number;
  targetQuantity: number;
  completedQuantity?: number;
  pmNote?: string | null;
  status: string;
  removalReason?: string | null;
  closedReason?: string | null;
  version: number;
  createdAt?: string;
  updatedAt?: string;
}

export interface DailyPriorityCandidate {
  scId: string;
  scNumber: string;
  scProductId: string;
  productName: string;
  productQuantity: number;
  snapshotStepId: string;
  stepOrder: number;
  operationId: string;
  operationCode: string;
  operationName: string;
  operationKind: string;
  sectionId: string;
  readyPieceCount: number;
  startedPieceCount: number;
  availableCount: number;
  addable: boolean;
  blockedReason?: string | null;
  alreadyPrioritized: boolean;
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
  listWaitingQueue: (params?: {
    operationFamilyId?: string | undefined;
    operationId?: string | undefined;
    productId?: string | undefined;
    scNumber?: string | undefined;
    poNumber?: string | undefined;
    page?: number | undefined;
    size?: number | undefined;
  }) => {
    const qs = new URLSearchParams();
    if (params?.operationFamilyId) qs.set('operationFamilyId', params.operationFamilyId);
    if (params?.operationId) qs.set('operationId', params.operationId);
    if (params?.productId) qs.set('productId', params.productId);
    if (params?.scNumber) qs.set('scNumber', params.scNumber);
    if (params?.poNumber) qs.set('poNumber', params.poNumber);
    if (params?.page !== undefined) qs.set('page', String(params.page));
    if (params?.size !== undefined) qs.set('size', String(params.size));
    const query = qs.toString();
    return apiRequest<WaitingQueuePageResponse>(`/api/v1/pm/waiting-queue${query ? `?${query}` : ''}`);
  },

  scheduleAllocations: (allocations: Array<{
    scId: string;
    scProductId: string;
    snapshotStepId: string;
    operationId: string;
    type: 'IN_HOUSE' | 'VENDOR';
    quantity: number;
    userId?: string | null;
    date?: string | null;
    vendorId?: string | null;
    rmVendorId?: string | null;
    rmVendorCode?: string | null;
    rmVendorName?: string | null;
  }>) =>
    apiRequest<{
      totalScheduled: number;
      byUser: Array<{ userId: string; userName: string; scheduledCount: number }>;
      byVendor: Array<{ vendorId: string; vendorName: string; markedCount: number }>;
    }>('/api/v1/pm/waiting-queue/schedule-allocations', {
      method: 'POST',
      body: { allocations },
    }),

  listEligibleUsers: (sectionId: string, operationKind?: string) => {
    const qs = new URLSearchParams({ sectionId });
    if (operationKind) qs.set('operationKind', operationKind);
    return apiRequest<Array<{ id: string; name: string }>>(`/api/v1/pm/waiting-queue/eligible-users?${qs.toString()}`);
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

  getDailyPriorityCandidates: (priorityDate: string, operatorId: string) => {
    const qs = new URLSearchParams({ priorityDate, operatorId });
    return apiRequest<DailyPriorityCandidate[]>(`/api/v1/daily-priority/candidates?${qs.toString()}`);
  },

  createDailyPriority: (payload: {
    priorityDate: string;
    operatorId: string;
    scId: string;
    scProductId: string;
    snapshotStepId: string;
    operationId: string;
    targetQuantity: number;
    pmNote?: string;
  }) =>
    apiRequest<DailyPriorityEntry>('/api/v1/daily-priority', {
      method: 'POST',
      body: payload,
    }),

  reorderDailyPriorities: (priorityDate: string, operatorId: string, items: Array<{ id: string; version: number }>) =>
    apiRequest<DailyPriorityListResponse>('/api/v1/daily-priority/reorder', {
      method: 'PUT',
      body: { priorityDate, operatorId, items },
    }),

  removeDailyPriority: (entryId: string, reason: string, version = 0) =>
    apiRequest<DailyPriorityEntry>(`/api/v1/daily-priority/entries/${entryId}/remove`, {
      method: 'POST',
      body: { reason, version },
    }),

  reassignDailyPriority: (entryId: string, newOperatorId: string, reason: string, version = 0) =>
    apiRequest<DailyPriorityEntry>(`/api/v1/daily-priority/entries/${entryId}/reassign`, {
      method: 'POST',
      body: { newOperatorId, reason, version },
    }),

  reassignFromInactive: (fromOperatorId: string, toOperatorId: string, priorityDate: string, reason: string) =>
    apiRequest<{ reassignedCount: number }>('/api/v1/daily-priority/reassign-from-inactive', {
      method: 'POST',
      body: { fromOperatorId, toOperatorId, priorityDate, reason },
    }),

  // Two-step Work Release ("Assign Work")
  getUnreleasedWork: (params?: { operatorId?: string; sectionId?: string }) => {
    const qs = new URLSearchParams();
    if (params?.operatorId) qs.set('operatorId', params.operatorId);
    if (params?.sectionId) qs.set('sectionId', params.sectionId);
    const query = qs.toString();
    return apiRequest<{
      totalCount: number;
      oldestCreatedAt: string | null;
      oldestAgeHours: number | null;
      items: Array<{
        id: string;
        scId: string;
        scNumber: string;
        scProductId: string;
        productName: string;
        snapshotStepId: string;
        stepOrder: number;
        operationId: string;
        operationCode: string;
        operationName: string;
        sectionId: string | null;
        sectionName: string | null;
        operatorId: string;
        operatorName: string;
        assigneeInactive: boolean;
        targetQuantity: number;
        pieceCount: number;
        assignedDate: string;
        assignedBy: string | null;
        assignedByName: string | null;
        createdAt: string;
        version: number;
      }>;
    }>(`/api/v1/daily-priority/unreleased${query ? `?${query}` : ''}`);
  },

  releaseWork: (releaseDate: string, lines: Array<{ entryId: string; quantity: number }>) =>
    apiRequest<{
      releaseDate: string;
      totalReleasedPieces: number;
      entriesProcessed: number;
    }>('/api/v1/daily-priority/release', {
      method: 'POST',
      body: { releaseDate, lines },
    }),

  pullBackWork: (entryId: string) =>
    apiRequest<{
      sourceEntryId: string;
      targetEntryId: string;
      pulledBackPieces: number;
      merged: boolean;
    }>(`/api/v1/daily-priority/entries/${entryId}/pull-back`, {
      method: 'POST',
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

  getOperatorActiveEntries: () =>
    apiRequest<{
      entries: Array<{
        entryId: string;
        priorityDate: string;
        priorityRank: number;
        scId: string;
        scNumber: string;
        scProductId: string;
        productName: string;
        snapshotStepId: string;
        stepOrder: number;
        operationId: string;
        operationCode: string;
        operationName: string;
        activePieceCount: number;
      }>;
    }>('/api/v1/worklists/operator/active-entries'),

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
      scNumber?: string;
      poNumber?: string;
      productName?: string;
      operationName?: string;
      entryQuantity?: number;
      parameters: Array<{
        parameterId: string;
        parameterCode: string;
        parameterName: string;
        kind: string;
        dataType: string;
        options?: Array<string | { code?: string; label?: string }>;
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
          status?: string;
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
    apiRequest<{
      submittedCount: number;
      incompleteCount: number;
      submittedPieces?: Array<{ pieceOperationId: string; serialNumber: string; status: string }>;
      incompletePieces?: Array<{
        pieceOperationId: string;
        serialNumber: string;
        missingRequiredParameters: Array<{ name: string; code: string }>;
      }>;
    }>('/api/v1/piece-operations/submit', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { entryId, pieceOperations },
    }),

  // S8: Planning Schedule, Forecast & Capacity
  getPlanningSchedule: (fromDate?: string, toDate?: string) => {
    const qs = new URLSearchParams();
    if (fromDate) qs.set('fromDate', fromDate);
    if (toDate) qs.set('toDate', toDate);
    const q = qs.toString();
    return apiRequest<Array<{ date: string; productCount: number; scheduledPieces: number; completedPieces: number; pendingPieces: number }>>(
      `/api/v1/planning/schedule${q ? `?${q}` : ''}`,
    );
  },

  getPlanningForecast: (dailyCapacityPieces = 50) =>
    apiRequest<Array<{ scId: string; scNumber: string; remainingOps: number; estimatedDays: number; forecastCompletionDate: string }>>(
      `/api/v1/planning/forecast?dailyCapacityPieces=${dailyCapacityPieces}`,
    ),

  getPlanningCapacity: (date?: string, dailyCapacityPieces = 50) =>
    apiRequest<Array<{ operatorId: string; operatorName: string; scheduledPieces: number; dailyCapacityPieces: number; overCapacity: boolean }>>(
      `/api/v1/planning/capacity?dailyCapacityPieces=${dailyCapacityPieces}${date ? `&date=${date}` : ''}`,
    ),
};
