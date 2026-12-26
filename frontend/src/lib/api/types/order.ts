import { apiRequest } from '@/lib/api/client';
import type { PageResult } from './common';

export interface PurchaseOrderDto {
  id: string;
  poNumber: string;
  customerName?: string;
  status: string;
  source?: string;
  sizeCardCount?: number;
}

export interface PurchaseOrderDetailDto extends PurchaseOrderDto {
  cancelReason?: string | null;
  sizeCards: Array<{
    id: string;
    scNumber: string;
    status: string;
    source?: string;
    productCount: number;
  }>;
}

export interface SizeCardDto {
  id: string;
  scNumber: string;
  status: string;
  poId?: string;
}

export const orderApi = {
  listPurchaseOrders: (
    pageOrParams: number | { page?: number; size?: number; status?: string; q?: string } = 0,
    sizeArg = 50,
  ) => {
    const params =
      typeof pageOrParams === 'number'
        ? { page: pageOrParams, size: sizeArg }
        : pageOrParams;
    const qs = new URLSearchParams();
    qs.set('page', String(params.page ?? 0));
    qs.set('size', String(params.size ?? 50));
    if (params.status && params.status !== 'ALL') qs.set('status', params.status);
    if (params.q && params.q.trim()) qs.set('q', params.q.trim());
    return apiRequest<PageResult<PurchaseOrderDto>>(`/api/v1/purchase-orders?${qs.toString()}`);
  },
  getPurchaseOrderDetail: (id: string) =>
    apiRequest<PurchaseOrderDetailDto>(`/api/v1/purchase-orders/${id}`),
  cancelPurchaseOrder: (id: string, reason: string) =>
    apiRequest<PurchaseOrderDetailDto>(`/api/v1/purchase-orders/${id}/cancel`, {
      method: 'POST',
      body: { reason },
    }),
  cancelSizeCard: (scId: string, reason: string) =>
    apiRequest<SizeCardDto>(`/api/v1/size-cards/${scId}/cancel`, {
      method: 'POST',
      body: { reason },
    }),
  createPurchaseOrder: (body: Record<string, unknown>) =>
    apiRequest<PurchaseOrderDto>('/api/v1/purchase-orders', { method: 'POST', body }),
  createPurchaseOrderWithSizeCards: (body: Record<string, unknown>) =>
    apiRequest<{ id: string; poNumber: string; sizeCards?: Array<{ id: string; scNumber: string }> }>(
      '/api/v1/purchase-orders/with-size-cards',
      { method: 'POST', body },
    ),
  listSizeCards: (
    pageOrParams: number | { page?: number; size?: number; status?: string; source?: string; q?: string } = 0,
    sizeArg = 50,
  ) => {
    const params =
      typeof pageOrParams === 'number'
        ? { page: pageOrParams, size: sizeArg }
        : pageOrParams;
    const qs = new URLSearchParams();
    qs.set('page', String(params.page ?? 0));
    qs.set('size', String(params.size ?? 50));
    if (params.status && params.status !== 'ALL') qs.set('status', params.status);
    if (params.source && params.source !== 'ALL') qs.set('source', params.source);
    if (params.q && params.q.trim()) qs.set('q', params.q.trim());
    return apiRequest<PageResult<SizeCardDto>>(`/api/v1/size-cards?${qs.toString()}`);
  },
  getStartReadiness: (scId: string) =>
    apiRequest<{
      scId?: string;
      scNumber?: string;
      status?: string;
      ready: boolean;
      readyToStart?: boolean;
      headerReasons?: string[];
      products?: Array<{
        scProductId: string;
        productName: string;
        templateId?: string | null;
        ready: boolean;
        reasons: string[];
      }>;
    }>(`/api/v1/size-cards/${scId}/start-readiness`),
  getMaterialStatus: (scId: string) =>
    apiRequest<{
      products?: Array<{
        scProductId: string;
        status?: string;
        source?: string;
      }>;
    }>(`/api/v1/size-cards/${scId}/material-status`),
  createSizeCard: (body: Record<string, unknown>) =>
    apiRequest<SizeCardDto>('/api/v1/size-cards', { method: 'POST', body }),
  startProduction: (scId: string, version = 0) =>
    apiRequest<SizeCardDto>(`/api/v1/size-cards/${scId}/start`, { method: 'POST', body: { version } }),
  markMaterialIssued: (scId: string, scProductId: string, reason = 'Manual material issue override') =>
    apiRequest<{ unblocked: number }>(`/api/v1/size-cards/${scId}/products/${scProductId}/material-issued`, {
      method: 'POST',
      headers: { 'Idempotency-Key': crypto.randomUUID() },
      body: { reason },
    }),
  selectTemplate: (scId: string, scProductId: string, templateId: string, version: number) =>
    apiRequest<void>(`/api/v1/size-cards/${scId}/products/${scProductId}/template`, {
      method: 'PUT',
      body: { templateId, version },
    }),
  confirmDesign: (scId: string, scProductId: string) =>
    apiRequest<void>(`/api/v1/size-cards/${scId}/products/${scProductId}/confirm`, {
      method: 'POST',
    }),
  saveDesignDraft: (scId: string, scProductId: string) =>
    apiRequest<void>(`/api/v1/size-cards/${scId}/products/${scProductId}/save-draft`, {
      method: 'POST',
    }),
  confirmAllDesigns: (scId: string) =>
    apiRequest<void>(`/api/v1/size-cards/${scId}/products/confirm`, {
      method: 'POST',
    }),
  saveAllDesignDraft: (scId: string) =>
    apiRequest<void>(`/api/v1/size-cards/${scId}/products/save-draft`, {
      method: 'POST',
    }),
  setProductStock: (scId: string, scProductId: string, isStock: boolean) =>
    apiRequest<void>(`/api/v1/size-cards/${scId}/products/${scProductId}/stock`, {
      method: 'PATCH',
      body: { isStock },
    }),
  listPieces: (scId: string, scProductId: string) =>
    apiRequest<PageResult<unknown>>(`/api/v1/size-cards/${scId}/products/${scProductId}/pieces`),
  rmIntakeStatus: () =>
    apiRequest<{
      intakeEnabled: boolean;
      lastPollSuccessAt?: string | null;
      availableForImportCount?: number;
      importedCount?: number;
      openAttentionCount?: number;
    }>('/api/v1/rm-intake/status'),
  triggerRmSync: () => apiRequest<unknown>('/api/v1/admin/integrations/rm/refresh', { method: 'POST', body: {} }),
  rmIntakeAvailable: (page = 0, size = 50, q = '') => {
    const qs = new URLSearchParams({ page: String(page), size: String(size) });
    if (q.trim()) qs.set('q', q.trim());
    return apiRequest<PageResult<Record<string, unknown>>>(`/api/v1/rm-intake/available?${qs.toString()}`);
  },
  importAvailableRmSc: (rmScId: string) =>
    apiRequest<SizeCardDto>(`/api/v1/rm-intake/available/${rmScId}/import`, { method: 'POST' }),
  rmIntakeAttention: (page = 0, size = 50) =>
    apiRequest<PageResult<Record<string, unknown>>>(`/api/v1/rm-intake/attention?page=${page}&size=${size}`),
  dismissAttention: (id: string) =>
    apiRequest<void>(`/api/v1/rm-intake/attention/${id}/dismiss`, { method: 'POST' }),
  reevaluateAttention: (id: string) =>
    apiRequest<void>(`/api/v1/rm-intake/attention/${id}/re-evaluate`, { method: 'POST' }),
  rmIntakeRevisions: (page = 0, size = 50) =>
    apiRequest<PageResult<Record<string, unknown>>>(`/api/v1/rm-intake/revisions?page=${page}&size=${size}`),
  acknowledgeRevision: (id: string) =>
    apiRequest<void>(`/api/v1/rm-intake/revisions/${id}/acknowledge`, { method: 'POST' }),
  dismissRevision: (id: string) =>
    apiRequest<void>(`/api/v1/rm-intake/revisions/${id}/dismiss`, { method: 'POST' }),
  listDrawings: (scId: string) => apiRequest<unknown[]>(`/api/v1/size-cards/${scId}/drawings`),
  readTolerances: (scId: string, scProductId: string) =>
    apiRequest<unknown>(`/api/v1/size-cards/${scId}/products/${scProductId}/tolerances`),
  getScCompletionOverview: (scId: string) =>
    apiRequest<{
      scId: string;
      scNumber: string;
      lifecycleStage: string;
      totalPieces: number;
      completedPieces: number;
      packedProducts: number;
      totalProducts: number;
    }>(`/api/v1/completion/read/sc/${scId}/overview`),

  getScCompletionPieces: (scId: string) =>
    apiRequest<Array<{
      pieceId: string;
      serialNumber: string;
      productName: string;
      status: string;
      completedOperations: number;
      totalOperations: number;
    }>>(`/api/v1/completion/read/sc/${scId}/pieces`),

  listScStages: (
    params: {
      q?: string;
      stageStatus?: string;
      scStatus?: string;
      stage?: string;
      page?: number;
      size?: number;
    } = {},
  ) => {
    const qs = new URLSearchParams();
    qs.set('page', String(params.page ?? 0));
    qs.set('size', String(params.size ?? 50));
    if (params.q && params.q.trim()) qs.set('q', params.q.trim());
    if (params.stageStatus && params.stageStatus !== 'ALL') qs.set('stageStatus', params.stageStatus);
    if (params.scStatus && params.scStatus !== 'ALL') qs.set('scStatus', params.scStatus);
    if (params.stage && params.stage.trim()) qs.set('stage', params.stage.trim());
    return apiRequest<ScStagePageResponse>(`/api/v1/sc-stages?${qs.toString()}`);
  },

  getScProductStageHistory: (scProductId: string) =>
    apiRequest<ScProductStageHistoryDto>(`/api/v1/sc-stages/${scProductId}/history`),
};

export interface ScStagePieceDto {
  pieceId: string;
  serialNumber: string;
  pieceStatus: string;
  isReplacement: boolean;
  movedAt: string | null;
}

export interface ScStageRowDto {
  rowKey: string;
  scId: string;
  scNumber: string;
  scStatus: string;
  scProductId: string;
  productId: string;
  productName: string;
  stageQty: number;
  productTotalQty: number;
  previousStage: string;
  currentStage: string;
  stageStatus:
    | 'COMPLETED'
    | 'WAITING_HALL'
    | 'QC_PENDING'
    | 'QC_IN_PROGRESS'
    | 'IN_PROGRESS'
    | 'SCHEDULED'
    | 'QC_FAILED'
    | 'AT_VENDOR'
    | 'WAITING_MATERIAL'
    | 'DRAFT_INTAKE'
    | string;
  inWaitingHall: boolean;
  isCompleted: boolean;
  stepsCompleted: number;
  stepsTotal: number;
  movedAt: string | null;
  earliestMovedAt: string | null;
  hasReplacements: boolean;
  pieces: ScStagePieceDto[];
}

export interface ScStageSummaryDto {
  totalLineItems: number;
  totalPieces: number;
  completedPieces: number;
  waitingHallPieces: number;
  atQcPieces: number;
  inProgressPieces: number;
  scheduledPieces: number;
  qcFailedPieces: number;
  atVendorPieces: number;
  draftOrMaterialPieces: number;
}

export interface ScStagePageResponse {
  items: ScStageRowDto[];
  summary: ScStageSummaryDto;
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ScStageHistoryStepDto {
  stepOrder: number;
  stageName: string;
  stageType: 'OPERATION' | 'QC' | string;
  operationKind: string;
  isExtraProcess: boolean;
  waitingHallQty: number;
  scheduledQty: number;
  inProgressQty: number;
  atQcQty: number;
  completedQty: number;
  failedQty: number;
  lastMovedAt: string | null;
}

export interface ScProductStageHistoryDto {
  scId: string;
  scNumber: string;
  scProductId: string;
  productName: string;
  productTotalQty: number;
  steps: ScStageHistoryStepDto[];
}
