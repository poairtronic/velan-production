import { apiRequest } from '@/lib/api/client';

export type InwardReceiptCondition = 'GOOD' | 'DAMAGED' | 'INCOMPLETE';

export interface VendorDcSummary {
  id: string;
  dcNumber: string;
  scId: string;
  scCode?: string;
  scNumber?: string;
  scProductId: string;
  productName?: string;
  snapshotStepId: string;
  operationName?: string;
  stepName?: string;
  vendorId: string;
  vendorName?: string;
  quantitySent: number;
  quantityReceived: number;
  outstanding?: number;
  status: 'OPEN' | 'NOT_RECEIVED' | 'PARTIAL' | 'RECEIVED' | 'SHORT_CLOSED' | string;
  createdAt?: string;
  closedReason?: string | null;
}

export interface VendorDcPageResponse {
  items?: VendorDcSummary[];
  content?: VendorDcSummary[];
  totalElements: number;
}

export interface InwardCandidate {
  pieceId: string;
  serialNumber: string;
  pieceOperationId: string;
  status?: string;
  pieceStatus?: string;
}

export interface InwardCandidatesResponse {
  dcId: string;
  remainingCapacity: number;
  candidates: InwardCandidate[];
}

export interface InwardReceiptItemResponse {
  pieceId: string;
  serialNumber?: string | null;
  pieceCondition: InwardReceiptCondition | string;
  pieceRemarks?: string | null;
}

export interface InwardReceiptResponse {
  id: string;
  vendorDcTrackerId: string;
  vendorChallanNumber: string;
  receivedDate: string;
  receiptCondition: InwardReceiptCondition | string;
  conditionRemarks?: string | null;
  carrierOrGateEntryRef?: string | null;
  pieceCount: number;
  receivedBy: string;
  receivedByName?: string | null;
  receivedAt: string;
  items: InwardReceiptItemResponse[];
}

export interface InwardTagPayload {
  pieceIds: string[];
  vendorChallanNumber: string;
  receivedDate: string;
  receiptCondition: InwardReceiptCondition;
  conditionRemarks?: string;
  carrierOrGateEntryRef?: string;
  itemOverrides?: Array<{
    pieceId: string;
    pieceCondition: InwardReceiptCondition;
    pieceRemarks?: string;
  }>;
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
  listDcs: (params?: { status?: string | undefined; page?: number | undefined; size?: number | undefined }) => {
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

  getInwardCandidates: async (dcId: string): Promise<InwardCandidate[]> => {
    const res = await apiRequest<InwardCandidatesResponse | InwardCandidate[]>(
      `/api/v1/vendor-dcs/${dcId}/inward-candidates`,
    );
    return Array.isArray(res) ? res : res.candidates || [];
  },

  getInwardReceipts: (dcId: string) =>
    apiRequest<InwardReceiptResponse[]>(`/api/v1/vendor-dcs/${dcId}/inward-receipts`),

  inwardTagSerials: (
    dcId: string,
    payload: InwardTagPayload | string[],
    idempotencyKey: string,
  ) =>
    apiRequest<VendorDcSummary>(`/api/v1/vendor-dcs/${dcId}/inward`, {
      method: 'POST',
      headers: { 'Idempotency-Key': idempotencyKey },
      body: Array.isArray(payload) ? { pieceIds: payload } : payload,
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
