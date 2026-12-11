export interface ScOverview {
  scId: string;
  scNumber: string;
  scStatus: string;
  lifecycleStage: string;
  totalSets: number;
  completedSets: number;
  pendingSets: number;
  productionCompletedAt: string | null;
}

export interface ProductBreakdown {
  scProductId: string;
  productId: string;
  productName: string;
  orderedQty: number;
  completedPieces: number;
  pendingPieces: number;
}

export interface ScOverviewResponse {
  overview: ScOverview;
  products: ProductBreakdown[];
}

export interface SetWorklistRow {
  setDefinitionId: string;
  setCode: string;
  setName: string;
  independentProduct: boolean;
  orderedSetQty: number;
  completedSetQty: number;
  pendingSetQty: number;
  complete: boolean;
}

export interface PieceWorklistItem {
  pieceId: string;
  serialNumber: string;
  scProductId: string;
  productName: string;
  status: string;
  replacement: boolean;
  totalRequiredOps: number;
  acceptedTerminalOps: number;
  openQcExceptions: number;
  openVendorTrackers: number;
  productionComplete: boolean;
  blockedReason: string;
}

export interface PackingRecord {
  id: string;
  scId: string;
  packingNumber: string;
  status: string;
  createdAt: string;
  confirmedAt: string | null;
}

export interface DispatchRecord {
  id: string;
  scId: string;
  dispatchNumber: string;
  status: string;
  transporterName: string | null;
  vehicleNumber: string | null;
  createdAt: string;
  confirmedAt: string | null;
}

export interface DeliveryRecord {
  id: string;
  scId: string;
  deliveryNumber: string;
  status: string;
  receiverName: string | null;
  receivedAt: string | null;
  deliveryReference: string | null;
  createdAt: string;
  confirmedAt: string | null;
}

async function request<T>(url: string, init?: RequestInit): Promise<T> {
  const token = localStorage.getItem('velan_access_token');
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...(token ? { Authorization: `Bearer ${token}` } : {}),
  };
  const res = await fetch(url, { ...init, headers });
  if (!res.ok) {
    const text = await res.text();
    throw new Error(text || `Request failed (${res.status})`);
  }
  if (res.status === 204) {
    return undefined as T;
  }
  return res.json() as Promise<T>;
}

export const completionApi = {
  getScOverview: (scId: string) =>
    request<ScOverviewResponse>(`/api/v1/completion/read/sc/${scId}/overview`),

  getSetWorklist: (scId: string, completeOnly?: boolean, page = 0, size = 50) => {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (completeOnly !== undefined) params.set('completeOnly', String(completeOnly));
    return request<SetWorklistRow[]>(`/api/v1/completion/read/sc/${scId}/sets?${params}`);
  },

  getPieceWorklist: (scId: string, blockedReason?: string, page = 0, size = 50) => {
    const params = new URLSearchParams({ page: String(page), size: String(size) });
    if (blockedReason) params.set('blockedReason', blockedReason);
    return request<PieceWorklistItem[]>(`/api/v1/completion/read/sc/${scId}/pieces?${params}`);
  },

  submitFinalQc: (scId: string, decision: 'PASSED' | 'FAILED', notes: string) =>
    request(`/api/v1/final-qc/sc/${scId}`, {
      method: 'POST',
      body: JSON.stringify({ decision, notes }),
    }),

  listPacking: (scId: string) => request<PackingRecord[]>(`/api/v1/packing/sc/${scId}`),
  confirmPacking: (packingId: string) =>
    request<PackingRecord>(`/api/v1/packing/${packingId}/confirm`, { method: 'POST' }),

  listDispatch: (scId: string) => request<DispatchRecord[]>(`/api/v1/dispatch/sc/${scId}`),
  confirmDispatch: (dispatchId: string) =>
    request<DispatchRecord>(`/api/v1/dispatch/${dispatchId}/confirm`, { method: 'POST' }),

  listDelivery: (scId: string) => request<DeliveryRecord[]>(`/api/v1/delivery/sc/${scId}`),
  confirmDelivery: (deliveryId: string) =>
    request<DeliveryRecord>(`/api/v1/delivery/${deliveryId}/confirm`, { method: 'POST' }),
  cancelDelivery: (deliveryId: string) =>
    request<void>(`/api/v1/delivery/${deliveryId}/cancel`, { method: 'POST' }),
};
