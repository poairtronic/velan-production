import { apiRequest } from '@/lib/api/client';
import type { PageResult } from './common';

export interface PurchaseOrderDto {
  id: string;
  poNumber: string;
  customerName: string;
  status: string;
}

export interface SizeCardDto {
  id: string;
  scNumber: string;
  status: string;
  poId?: string;
}

export const orderApi = {
  listPurchaseOrders: (page = 0, size = 50) =>
    apiRequest<PageResult<PurchaseOrderDto>>(`/api/v1/purchase-orders?page=${page}&size=${size}`),
  createPurchaseOrder: (body: Record<string, unknown>) =>
    apiRequest<PurchaseOrderDto>('/api/v1/purchase-orders', { method: 'POST', body }),
  listSizeCards: (page = 0, size = 50) =>
    apiRequest<PageResult<SizeCardDto>>(`/api/v1/size-cards?page=${page}&size=${size}`),
  createSizeCard: (body: Record<string, unknown>) =>
    apiRequest<SizeCardDto>('/api/v1/size-cards', { method: 'POST', body }),
  startProduction: (scId: string) =>
    apiRequest<SizeCardDto>(`/api/v1/size-cards/${scId}/start`, { method: 'POST' }),
  markMaterialIssued: (scId: string, scProductId: string) =>
    apiRequest<{ unblocked: number }>(`/api/v1/size-cards/${scId}/products/${scProductId}/material-issued`, {
      method: 'POST',
    }),
  selectTemplate: (scId: string, scProductId: string, templateId: string) =>
    apiRequest<void>(`/api/v1/size-cards/${scId}/products/${scProductId}/template`, {
      method: 'PUT',
      body: { templateId },
    }),
  listPieces: (scId: string, scProductId: string) =>
    apiRequest<PageResult<unknown>>(`/api/v1/size-cards/${scId}/products/${scProductId}/pieces`),
  rmIntakeStatus: () => apiRequest<{ intakeEnabled: boolean }>('/api/v1/rm-intake/status'),
  rmIntakeAvailable: (page = 0, size = 50) =>
    apiRequest<PageResult<unknown>>(`/api/v1/rm-intake/available?page=${page}&size=${size}`),
  rmIntakeAttention: (page = 0, size = 50) =>
    apiRequest<PageResult<unknown>>(`/api/v1/rm-intake/attention?page=${page}&size=${size}`),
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
};
