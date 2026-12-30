import { apiRequest } from '@/lib/api/client';

export type RmAvailabilityState = 'AVAILABLE' | 'DISABLED' | 'FAILED';

export interface RmVendorDto {
  id: string | null;
  code: string | null;
  name: string | null;
  active: boolean;
}

export interface RmVendorsResponse {
  available: boolean;
  state: RmAvailabilityState | string;
  message: string | null;
  totalCount: number;
  items: RmVendorDto[];
}

export interface MatchingRequestCandidate {
  markId: string;
  requestId: string;
  operationName: string;
  vendorName: string;
  pendingQty: number;
}

export interface RmDcLineDto {
  lineId: string | null;
  dcItemId: string | null;
  requestId: string | null;
  scId: string | null;
  scNumber: string | null;
  productName: string | null;
  setHalf?: string | null;
  qtySent: number;
  qtyReceived: number;
  actualReceivedQty: number;
  qcPassedQty: number;
  qcRejectedQty: number;
  unlinkedProductionProduct?: boolean;
  matchingRequests?: MatchingRequestCandidate[];
}

export interface RmDcDto {
  id: string | null;
  dcNumber: string | null;
  type: string | null;
  date: string | null;
  status: string | null;
  vendorId: string | null;
  vendorName: string | null;
  processName: string | null;
  items: RmDcLineDto[];
}

export interface RmDcsResponse {
  available: boolean;
  state: RmAvailabilityState | string;
  message: string | null;
  totalCount: number;
  items: RmDcDto[];
}

export const rmReadApi = {
  listVendors: (params?: { q?: string; active?: boolean }): Promise<RmVendorsResponse> => {
    const qs = new URLSearchParams();
    if (params?.q?.trim()) qs.set('q', params.q.trim());
    if (params?.active !== undefined) qs.set('active', String(params.active));
    const query = qs.toString();
    return apiRequest<RmVendorsResponse>(`/api/v1/rm/vendors${query ? `?${query}` : ''}`);
  },

  listDcs: (params?: { q?: string; status?: string }): Promise<RmDcsResponse> => {
    const qs = new URLSearchParams();
    if (params?.q?.trim()) qs.set('q', params.q.trim());
    if (params?.status && params.status !== 'ALL') qs.set('status', params.status);
    const query = qs.toString();
    return apiRequest<RmDcsResponse>(`/api/v1/rm/dcs${query ? `?${query}` : ''}`);
  },
};
