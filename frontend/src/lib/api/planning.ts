import { apiRequest } from '@/lib/api/client';

export interface DelaySummary {
  delayedScCount: number;
  delayedPieceOperationCount: number;
  operationsWithoutTargetDays: number;
}

export interface ScDelayRow {
  scId: string;
  scNumber: string;
  customerName: string;
  poNumber: string;
  delayedOperationsCount: number;
  worstOperationName: string;
  maxDaysOver: number;
  oldestWaitingSince: string | null;
}

export interface PieceOpDelayRow {
  scId: string;
  scNumber: string;
  customerName: string;
  poNumber: string;
  scProductId: string;
  productName: string;
  pieceId: string;
  serialNumber: string;
  operationId: string;
  operationName: string;
  routeType: string;
  waitingRoomEnteredAt: string | null;
  scheduledOperatorId: string | null;
  operatorName: string;
  scheduledAt: string | null;
  completedAt: string | null;
  targetDays: number | null;
  daysOver: number;
  delayState: string;
}

export interface PagedDelayResponse {
  items: PieceOpDelayRow[];
  page: number;
  size: number;
  totalElements: number;
}

export async function getDelaySummary(): Promise<DelaySummary> {
  return apiRequest<DelaySummary>('/api/v1/planning/delays/summary');
}

export async function getDelayedScs(params: {
  scId?: string;
  scProductId?: string;
  operationId?: string;
  operatorId?: string;
  status?: string;
  fromDate?: string;
  toDate?: string;
}): Promise<ScDelayRow[]> {
  const qs = new URLSearchParams();
  if (params.scId) qs.set('scId', params.scId);
  if (params.scProductId) qs.set('scProductId', params.scProductId);
  if (params.operationId) qs.set('operationId', params.operationId);
  if (params.operatorId) qs.set('operatorId', params.operatorId);
  if (params.status) qs.set('status', params.status);
  if (params.fromDate) qs.set('fromDate', params.fromDate);
  if (params.toDate) qs.set('toDate', params.toDate);
  return apiRequest<ScDelayRow[]>(`/api/v1/planning/delays/scs?${qs.toString()}`);
}

export async function getDelayedOperations(params: {
  scId?: string;
  status?: string;
  page?: number;
  size?: number;
}): Promise<PagedDelayResponse> {
  const qs = new URLSearchParams();
  if (params.scId) qs.set('scId', params.scId);
  if (params.status) qs.set('status', params.status);
  if (params.page != null) qs.set('page', String(params.page));
  if (params.size != null) qs.set('size', String(params.size));
  return apiRequest<PagedDelayResponse>(`/api/v1/planning/delays/operations?${qs.toString()}`);
}
