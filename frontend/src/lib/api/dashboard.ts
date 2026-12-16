import { apiRequest } from '@/lib/api/client';

export interface StageCount {
  stageLabel: string;
  count: number;
}

export interface AppDashboardResponse {
  generatedAt: string;
  waitingQueueCount: number;
  rmIntakeAttentionCount: number;
  actToday: {
    overdueJobs: number;
    waitingForMaterial: number;
    quarantinedPieces: number;
    overdueVendorDcs: number;
  };
  cards: {
    activeScs: number;
    waitingMaterialPieces: number;
    waitingHallCount: number;
    topStages: StageCount[];
    avgSchedToSubmitHours: number;
    schedToSubmitSamples: number;
    qcPassRate: number;
    openExceptions: number;
    vendorAtVendor: number;
    overdueVendorDcs: number;
    packedToday: number;
    deliveredToday: number;
    deliveredTotal: number;
  };
  pipeline: {
    inProductionScs: number;
    packedScs: number;
    deliveredScs: number;
  };
}

export interface ScProgressRow {
  scId: string;
  scNumber: string;
  customerName: string;
  poNumber: string;
  completedPieces: number;
  totalPieces: number;
  progressPercent: number;
  delayed: boolean;
}

export interface PagedScProgressResponse {
  items: ScProgressRow[];
  page: number;
  size: number;
  totalElements: number;
}

export interface DrillRow {
  scId: string;
  scNumber: string;
  customerName: string;
  poNumber: string;
  productName: string;
  pieceSerial: string;
  operationLabel: string;
  status: string;
  sinceAt: string | null;
  detail: string;
}

export interface PagedDrillResponse {
  metricKey: string;
  items: DrillRow[];
  page: number;
  size: number;
  totalElements: number;
}

export async function getAppDashboard(refresh = false): Promise<AppDashboardResponse> {
  return apiRequest<AppDashboardResponse>(`/api/v1/dashboard/app?refresh=${refresh}`);
}

export async function getAppScProgress(page = 0, size = 10): Promise<PagedScProgressResponse> {
  return apiRequest<PagedScProgressResponse>(`/api/v1/dashboard/app/sc-progress?page=${page}&size=${size}`);
}

export async function getAppDrill(metricKey: string, page = 0, size = 25): Promise<PagedDrillResponse> {
  return apiRequest<PagedDrillResponse>(`/api/v1/dashboard/app/drill/${encodeURIComponent(metricKey)}?page=${page}&size=${size}`);
}
