import { apiRequest } from '@/lib/api/client';

export interface VendorDcSummary {
  id: string;
  dcNumber: string;
  scId: string;
  scCode?: string;
  scProductId: string;
  productName?: string;
  snapshotStepId: string;
  operationName?: string;
  vendorId: string;
  vendorName?: string;
  quantitySent: number;
  quantityReceived: number;
  status: 'OPEN' | 'PARTIAL' | 'RECEIVED' | 'SHORT_CLOSED' | string;
  createdAt?: string;
}

export interface VendorDcPageResponse {
  content: VendorDcSummary[];
  totalElements: number;
}

export interface InwardCandidate {
  pieceId: string;
  serialNumber: string;
  pieceOperationId: string;
  status: string;
}

export interface VendorAttentionItem {
  id: string;
  attentionType: string;
  dcNumber?: string;
  scCode?: string;
  productName?: string;
  message?: string;
  status?: string;
}

export const vendorApi = {
  listDcs: (params?: { status?: string; page?: number; size?: number }) => {
    const qs = new URLSearchParams();
    if (params?.status) qs.set('status', params.status);
    if (params?.page !== undefined) qs.set('page', String(params.page));
    if (params?.size !== undefined) qs.set('size', String(params.size));
    const query = qs.toString();
    return apiRequest<VendorDcPageResponse>(`/api/v1/vendor-dcs${query ? `?${query}` : ''}`);
  },

  getDcDetail: (dcId: string) => apiRequest<VendorDcSummary>(`/api/v1/vendor-dcs/${dcId}`),

  createDc: (
    payload: {
      scId: string;
      scProductId: string;
      snapshotStepId: string;
      vendorId: string;
      dcNumber: string;
      quantitySent: number;
    },
    idempotencyKey: string,
  ) =>
    apiRequest<VendorDcSummary>('/api/v1/vendor-dcs', {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: payload,
    }),

  shortCloseDc: (dcId: string, reason: string, idempotencyKey: string) =>
    apiRequest<VendorDcSummary>(`/api/v1/vendor-dcs/${dcId}/short-close`, {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { reason },
    }),

  getInwardCandidates: (dcId: string) =>
    apiRequest<InwardCandidate[]>(`/api/v1/vendor-dcs/${dcId}/inward-candidates`),

  inwardTagSerials: (dcId: string, pieceIds: string[], idempotencyKey: string) =>
    apiRequest<VendorDcSummary>(`/api/v1/vendor-dcs/${dcId}/inward`, {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { pieceIds },
    }),

  getAttention: () => apiRequest<VendorAttentionItem[]>('/api/v1/vendor-dcs/attention'),

  dismissAttention: (attentionId: string, note: string, idempotencyKey: string) =>
    apiRequest<void>(`/api/v1/vendor-dcs/attention/${attentionId}/dismiss`, {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: { note },
    }),

  reEvaluateAttention: (attentionId: string, idempotencyKey: string) =>
    apiRequest<void>(`/api/v1/vendor-dcs/attention/${attentionId}/re-evaluate`, {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
    }),
};
