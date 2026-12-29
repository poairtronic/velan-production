import { apiRequest } from '@/lib/api/client';

export interface TrackingFilterParams {
  fromDate?: string | undefined;
  toDate?: string | undefined;
  scId?: string | undefined;
  productId?: string | undefined;
  operationId?: string | undefined;
  operatorId?: string | undefined;
  vendorId?: string | undefined;
}

export interface CountPair {
  pieces: number;
  ops: number;
}

export interface StageTotals {
  assignedPieces: number;
  assignedOps: number;
  completedPieces: number;
  completedOps: number;
  leftOverPieces: number;
  leftOverOps: number;
}

export interface VendorTotals {
  dispatchedUnreturnedQty: number;
  waitingForDcQty: number;
  activeMarks: number;
  rmQcPendingQty: number;
}

export interface OperationBreakdownRow {
  operationId: string;
  operationName: string;
  assignedPieces: number;
  assignedOps: number;
  completedOps: number;
  leftOverOps: number;
  waitingHallPieces: number;
  waitingHallOps: number;
  sentToVendorQty: number;
  vendorQcPending: number;
}

export interface TrackingOverview {
  fromDate: string;
  toDate: string;
  operatorTotals: StageTotals;
  waitingHall: CountPair;
  vendorTotals: VendorTotals;
  vendorQcPieceOps: CountPair;
  operationBreakdown: OperationBreakdownRow[];
}

export interface DateWiseRow {
  workDate: string;
  operatorCount: number;
  assignedPieces: number;
  assignedOps: number;
  completedPieces: number;
  completedOps: number;
  leftOverPieces: number;
  leftOverOps: number;
  completionPct: number;
}

export interface OperatorWiseRow {
  operatorId: string;
  operatorName: string;
  departmentName: string;
  assignedPieces: number;
  assignedOps: number;
  completedPieces: number;
  completedOps: number;
  leftOverPieces: number;
  leftOverOps: number;
  completionPct: number;
}

export interface WeeklyWiseRow {
  weekStart: string;
  weekEnd: string;
  label: string;
  operatorCount: number;
  assignedPieces: number;
  assignedOps: number;
  completedPieces: number;
  completedOps: number;
  leftOverPieces: number;
  leftOverOps: number;
  completionPct: number;
}

export interface AssignedDetailRow {
  pieceOpId: string;
  scId: string;
  scNumber: string;
  productName: string;
  serialNumber: string;
  operationName: string;
  operatorName: string;
  workDate: string;
  status: string;
  bucket: 'COMPLETED' | 'LEFT_OVER';
}

export interface WaitingHallRow {
  pieceOpId: string;
  scId: string;
  scNumber: string;
  productName: string;
  serialNumber: string;
  operationName: string;
  waitingSince: string | null;
  daysWaiting: number;
}

export interface VendorTrackingRow {
  vendorMarkId: string;
  scId: string;
  scNumber: string;
  productName: string;
  vendorName: string;
  operationName: string;
  status: string;
  totalQty: number;
  dispatchedUnreturnedQty: number;
  waitingForDcQty: number;
  returnedQty: number;
  createdAt: string;
}

export interface VendorQcPieceRow {
  pieceOpId: string;
  scId: string;
  scNumber: string;
  productName: string;
  serialNumber: string;
  operationName: string;
  vendorName: string;
  status: string;
  waitingSince: string | null;
}

export interface VendorQcMarkRow {
  vendorMarkId: string;
  scId: string;
  scNumber: string;
  productName: string;
  vendorName: string;
  operationName: string;
  rmQcPendingQty: number;
  returnedQty: number;
  status: string;
}

export interface VendorQcResponse {
  pieceOperations: VendorQcPieceRow[];
  rmPendingMarks: VendorQcMarkRow[];
}

export interface FacetOption {
  id: string;
  label: string;
}

export interface TrackingFacets {
  scs: FacetOption[];
  products: FacetOption[];
  operations: FacetOption[];
  operators: FacetOption[];
  vendors: FacetOption[];
}

function qs(params: TrackingFilterParams & { workDate?: string | undefined; weekStart?: string | undefined; drillOperatorId?: string | undefined }): string {
  const sp = new URLSearchParams();
  if (params.fromDate) sp.set('fromDate', params.fromDate);
  if (params.toDate) sp.set('toDate', params.toDate);
  if (params.scId) sp.set('scId', params.scId);
  if (params.productId) sp.set('productId', params.productId);
  if (params.operationId) sp.set('operationId', params.operationId);
  if (params.operatorId) sp.set('operatorId', params.operatorId);
  if (params.vendorId) sp.set('vendorId', params.vendorId);
  if (params.workDate) sp.set('workDate', params.workDate);
  if (params.weekStart) sp.set('weekStart', params.weekStart);
  if (params.drillOperatorId) sp.set('drillOperatorId', params.drillOperatorId);
  const str = sp.toString();
  return str ? `?${str}` : '';
}

export function getTrackingOverview(params: TrackingFilterParams): Promise<TrackingOverview> {
  return apiRequest<TrackingOverview>(`/api/v1/planning/tracking/overview${qs(params)}`);
}

export function getTrackingDateWise(params: TrackingFilterParams): Promise<DateWiseRow[]> {
  return apiRequest<DateWiseRow[]>(`/api/v1/planning/tracking/date-wise${qs(params)}`);
}

export function getTrackingOperatorWise(params: TrackingFilterParams): Promise<OperatorWiseRow[]> {
  return apiRequest<OperatorWiseRow[]>(`/api/v1/planning/tracking/operator-wise${qs(params)}`);
}

export function getTrackingWeeklyWise(params: TrackingFilterParams): Promise<WeeklyWiseRow[]> {
  return apiRequest<WeeklyWiseRow[]>(`/api/v1/planning/tracking/weekly-wise${qs(params)}`);
}

export function getTrackingAssignedDetails(
  params: TrackingFilterParams & {
    workDate?: string | undefined;
    weekStart?: string | undefined;
    drillOperatorId?: string | undefined;
  },
): Promise<AssignedDetailRow[]> {
  return apiRequest<AssignedDetailRow[]>(`/api/v1/planning/tracking/assigned-details${qs(params)}`);
}

export function getTrackingWaitingHall(params: TrackingFilterParams): Promise<WaitingHallRow[]> {
  return apiRequest<WaitingHallRow[]>(`/api/v1/planning/tracking/waiting-hall${qs(params)}`);
}

export function getTrackingVendor(params: TrackingFilterParams): Promise<VendorTrackingRow[]> {
  return apiRequest<VendorTrackingRow[]>(`/api/v1/planning/tracking/vendor${qs(params)}`);
}

export function getTrackingVendorQc(params: TrackingFilterParams): Promise<VendorQcResponse> {
  return apiRequest<VendorQcResponse>(`/api/v1/planning/tracking/vendor-qc${qs(params)}`);
}

export function getTrackingFacets(): Promise<TrackingFacets> {
  return apiRequest<TrackingFacets>('/api/v1/planning/tracking/facets');
}

export function exportRowsToCsv(
  filename: string,
  headers: string[],
  rows: (string | number | null | undefined)[][],
): void {
  const esc = (v: string | number | null | undefined): string => {
    const s = v === null || v === undefined ? '' : String(v);
    if (s.includes(',') || s.includes('"') || s.includes('\n')) {
      return `"${s.replace(/"/g, '""')}"`;
    }
    return s;
  };
  const csv = [headers.map(esc).join(','), ...rows.map((r) => r.map(esc).join(','))].join('\n');
  const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  URL.revokeObjectURL(url);
}
