import { apiRequest } from '@/lib/api/client';

export interface ScOption {
  id: string;
  scNumber: string;
  poNumber: string;
  productCount: number;
  pieceCount: number;
}

export interface ScProductOption {
  scProductId: string;
  productId: string;
  productName: string;
  pieceCount: number;
  stepCount: number;
}

export interface StepOption {
  snapshotStepId: string;
  stepOrder: number;
  nodeType: string;
  operationId: string | null;
  operationName: string;
  operationKind: string;
  extraProcess: boolean;
  bypassableCount: number;
  reopenableCount: number;
  pendingCount: number;
  totalPieceOps: number;
  canResequence: boolean;
}

export interface PieceOption {
  pieceId: string;
  serialNumber: string;
  pieceStatus: string;
  pieceOpId: string | null;
  opStatus: string | null;
  operatorName: string;
}

export interface MasterOpOption {
  id: string;
  code: string;
  name: string;
  kind: string;
}

export interface ScheduledItem {
  pieceOpId: string;
  scId: string;
  scNumber: string;
  productName: string;
  serialNumber: string;
  operationName: string;
  operatorId: string | null;
  operatorName: string;
  machineId: string | null;
  machineName: string;
  status: string;
  scheduledAt: string | null;
}

export interface NamedOption {
  id: string;
  label: string;
}

export interface ReassignOptions {
  operators: NamedOption[];
  machines: NamedOption[];
}

export interface InterventionRow {
  id: string;
  action: string;
  entityType: string;
  entityId: string;
  actorName: string;
  actorRole: string | null;
  detailsJson: string | null;
  createdAt: string;
}

export interface OperationControlResponse {
  controlType: string;
  affectedPieceCount: number;
  affectedPieceIds: string[];
  affectedPieceOperationIds: string[];
  createdStepIds: string[];
  completedPieceIds: string[];
}

export const pmControlsApi = {
  listActiveScs: (): Promise<ScOption[]> =>
    apiRequest<ScOption[]>('/api/v1/pm/controls/scs'),

  listProducts: (scId: string): Promise<ScProductOption[]> =>
    apiRequest<ScProductOption[]>(`/api/v1/pm/controls/scs/${scId}/products`),

  listSteps: (scProductId: string): Promise<StepOption[]> =>
    apiRequest<StepOption[]>(`/api/v1/pm/controls/sc-products/${scProductId}/steps`),

  listPieces: (scProductId: string, snapshotStepId?: string): Promise<PieceOption[]> => {
    const qs = snapshotStepId ? `?snapshotStepId=${encodeURIComponent(snapshotStepId)}` : '';
    return apiRequest<PieceOption[]>(`/api/v1/pm/controls/sc-products/${scProductId}/pieces${qs}`);
  },

  listEligibleOperations: (): Promise<MasterOpOption[]> =>
    apiRequest<MasterOpOption[]>('/api/v1/pm/controls/operations'),

  listScheduled: (scId?: string, operatorId?: string): Promise<ScheduledItem[]> => {
    const sp = new URLSearchParams();
    if (scId) sp.set('scId', scId);
    if (operatorId) sp.set('operatorId', operatorId);
    const qs = sp.toString();
    return apiRequest<ScheduledItem[]>(`/api/v1/pm/controls/scheduled${qs ? `?${qs}` : ''}`);
  },

  listReassignOptions: (): Promise<ReassignOptions> =>
    apiRequest<ReassignOptions>('/api/v1/pm/controls/options'),

  listHistory: (): Promise<InterventionRow[]> =>
    apiRequest<InterventionRow[]>('/api/v1/pm/controls/history'),

  bypass: (payload: {
    pieceIds?: string[] | undefined;
    scProductId?: string | undefined;
    snapshotStepId?: string | undefined;
    reason: string;
  }): Promise<OperationControlResponse> =>
    apiRequest<OperationControlResponse>('/api/v1/operations/bypass', {
      method: 'POST',
      headers: { 'Idempotency-Key': crypto.randomUUID() },
      body: payload,
    }),

  reopen: (payload: {
    pieceIds?: string[] | undefined;
    scProductId?: string | undefined;
    snapshotStepId?: string | undefined;
    reason: string;
  }): Promise<OperationControlResponse> =>
    apiRequest<OperationControlResponse>('/api/v1/operations/reopen', {
      method: 'POST',
      headers: { 'Idempotency-Key': crypto.randomUUID() },
      body: payload,
    }),

  addAdhoc: (payload: {
    pieceIds?: string[] | undefined;
    scProductId?: string | undefined;
    insertPosition: number;
    masterOperationId: string;
    reason: string;
  }): Promise<OperationControlResponse> =>
    apiRequest<OperationControlResponse>('/api/v1/operations/add', {
      method: 'POST',
      headers: { 'Idempotency-Key': crypto.randomUUID() },
      body: {
        ...payload,
        dynamicParameters: [],
      },
    }),

  resequence: (
    scProductId: string,
    orderedStepIds: string[],
    reason: string,
  ): Promise<OperationControlResponse> =>
    apiRequest<OperationControlResponse>(
      `/api/v1/sc-products/${scProductId}/operation-sequence`,
      {
        method: 'PUT',
        headers: { 'Idempotency-Key': crypto.randomUUID() },
        body: { orderedStepIds, reason },
      },
    ),

  unschedule: (
    pieceOperationIds: string[],
    reason: string,
  ): Promise<{ unscheduledCount: number }> =>
    apiRequest<{ unscheduledCount: number }>('/api/v1/pm/waiting-queue/unschedule', {
      method: 'POST',
      body: { pieceOperationIds, reason },
    }),

  reassign: (
    pieceOperationIds: string[],
    operatorId: string,
    machineId: string | undefined,
    reason: string,
  ): Promise<{ reassignedCount: number }> =>
    apiRequest<{ reassignedCount: number }>('/api/v1/pm/waiting-queue/reassign', {
      method: 'POST',
      body: { pieceOperationIds, operatorId, machineId: machineId || null, reason },
    }),
};
