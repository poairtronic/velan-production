import { apiRequest, ApiError, buildApiUrl, getAccessToken, NetworkError, tryRefreshToken } from '@/lib/api/client';

export type TraceExportFormat = 'xlsx' | 'csv' | 'pdf';
export type TraceExportScope = 'piece' | 'product' | 'sc';

export interface ScTraceSummary {
  id: string;
  scNumber: string;
  poNumber: string | null;
  status: string;
  source: string;
  productCount: number;
  pieceCount: number;
  completedPieces: number;
  failedOrHoldPieces: number;
  issuePieces: number;
  createdAt: string | null;
}

export interface ScTraceSummaryPage {
  items: ScTraceSummary[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface ProductTraceSummary {
  scProductId: string;
  productId: string;
  productName: string;
  quantity: number;
  pieceCount: number;
  stepCount: number;
  completedPieces: number;
  inProgressPieces: number;
  failedOrHoldPieces: number;
  scrappedPieces: number;
  replacementPieces: number;
  issueCount: number;
}

export interface ScTraceDetail {
  sc: ScTraceSummary;
  products: ProductTraceSummary[];
}

export interface PieceTraceSummary {
  pieceId: string;
  serialNumber: string;
  displayLabel: string;
  status: string;
  stageStatus?: string | null;
  stageLabel?: string | null;
  isReplacement: boolean;
  currentStepName: string | null;
  currentOpStatus: string | null;
  completedSteps: number;
  totalSteps: number;
  hasFail: boolean;
  hasOot: boolean;
  hasException: boolean;
  hasRework: boolean;
  hasExtraOrAdhoc: boolean;
  hasDynamicSpecs: boolean;
  hasQcValues: boolean;
  lastActivityAt: string | null;
}

export interface ReplacementLink {
  pieceId: string;
  serialNumber: string;
  status: string;
  lineageDepth: number;
}

export interface ParameterTraceRow {
  stepParameterId: string;
  paramOrder: number;
  code: string;
  name: string;
  description: string | null;
  kind: string;
  dataType: string;
  unit: string | null;
  hasDynamicSpec: boolean;
  targetValue: number | null;
  minValue: number | null;
  maxValue: number | null;
  expectedDisplay: string | null;
  operatorStatus: string | null;
  operatorValue: string | null;
  operatorResult: string | null;
  operatorFileId: string | null;
  operatorFileName: string | null;
  operatorSubmittedBy: string | null;
  operatorSubmittedAt: string | null;
  operatorOot: boolean;
  qcStatus: string | null;
  qcValue: string | null;
  qcResult: string | null;
  qcFileId: string | null;
  qcFileName: string | null;
  qcRecordedBy: string | null;
  qcRecordedAt: string | null;
}

export interface PmDispositionTraceItem {
  id: string;
  disposition: string;
  reason: string | null;
  decidedBy: string | null;
  decidedAt: string | null;
}

export interface QcExceptionTraceItem {
  id: string;
  exceptionType: string;
  reason: string | null;
  status: string;
  attemptNo: number;
  ecrStatus: string | null;
  ecrReference: string | null;
  replacementPieceId: string | null;
  replacementPieceSerial: string | null;
  raisedBy: string | null;
  raisedAt: string | null;
  dispositions: PmDispositionTraceItem[];
}

export interface VendorReworkTraceItem {
  id: string;
  cycleNo: number;
  origin: string;
  qcMode: string;
  status: string;
  vendorName: string | null;
  dcNumber: string | null;
  quantity: number;
  remarks: string | null;
  pieceVerdict: string | null;
  pieceRemark: string | null;
  decidedBy: string | null;
  dispatchedAt: string | null;
  decidedAt: string | null;
  createdAt: string | null;
}

export interface StepTraceItem {
  snapshotStepId: string;
  stepOrder: number;
  nodeType: string;
  operationName: string;
  operationCode: string | null;
  operationKind: string;
  isExtraProcess: boolean;
  isPieceScopedAdhoc: boolean;
  isUpcoming: boolean;
  pieceOperationId: string | null;
  attemptNo: number;
  status: string;
  routeType: string | null;
  operatorName: string | null;
  machineName: string | null;
  startedAt: string | null;
  completedAt: string | null;
  qcInspectorName: string | null;
  qcDecision: string | null;
  qcNotes: string | null;
  qcInspectedAt: string | null;
  vendorName: string | null;
  vendorDcNumber: string | null;
  vendorDcStatus: string | null;
  vendorVerdict: string | null;
  vendorApplyStatus: string | null;
  vendorDiffersFromRm: boolean;
  vendorRemark: string | null;
  parameters: ParameterTraceRow[];
  exceptions: QcExceptionTraceItem[];
  reworkCycles: VendorReworkTraceItem[];
}

export interface PieceEventTraceItem {
  id: string;
  pieceOperationId: string | null;
  eventType: string;
  fromStatus: string | null;
  toStatus: string | null;
  actorName: string | null;
  occurredAt: string | null;
  note: string | null;
}

export interface PieceTraceDetail {
  scId: string;
  scNumber: string;
  poNumber: string | null;
  scStatus: string;
  scSource: string;
  scProductId: string;
  productId: string;
  productName: string;
  productQuantity: number;
  pieceId: string;
  serialNumber: string;
  displayLabel: string;
  pieceStatus: string;
  isReplacement: boolean;
  originalPiece: ReplacementLink | null;
  replacementPieces: ReplacementLink[];
  hasFail: boolean;
  hasOot: boolean;
  hasException: boolean;
  hasRework: boolean;
  hasExtraOrAdhoc: boolean;
  completedSteps: number;
  totalSteps: number;
  steps: StepTraceItem[];
  events: PieceEventTraceItem[];
}

export function buildExportPath(scope: TraceExportScope, id: string, format: TraceExportFormat): string {
  const safeId = encodeURIComponent(id);
  const safeFmt = encodeURIComponent(format);
  if (scope === 'piece') return `/api/v1/traceability/pieces/${safeId}/export?format=${safeFmt}`;
  if (scope === 'product') return `/api/v1/traceability/sc-products/${safeId}/export?format=${safeFmt}`;
  return `/api/v1/traceability/scs/${safeId}/export?format=${safeFmt}`;
}

export function extractFilenameFromDisposition(header: string | null, fallback: string): string {
  if (!header) return fallback;
  const utf8Match = header.match(/filename\*=UTF-8''([^;]+)/i);
  if (utf8Match?.[1]) {
    try {
      return decodeURIComponent(utf8Match[1].trim().replace(/^"|"$/g, ''));
    } catch {
      return utf8Match[1].trim().replace(/^"|"$/g, '');
    }
  }
  const plainMatch = header.match(/filename="?([^";]+)"?/i);
  if (plainMatch?.[1]) {
    return plainMatch[1].trim();
  }
  return fallback;
}

async function fetchAuthorizedBlob(path: string): Promise<{ blob: Blob; filename: string | null }> {
  const doFetch = async (): Promise<Response> => {
    const token = getAccessToken();
    const headers: Record<string, string> = {};
    if (token) headers.Authorization = `Bearer ${token}`;
    return fetch(buildApiUrl(path), { method: 'GET', headers });
  };

  let res: Response;
  try {
    res = await doFetch();
  } catch {
    throw new NetworkError('Cannot reach the server');
  }

  if (res.status === 401) {
    const refreshed = await tryRefreshToken();
    if (refreshed) {
      res = await doFetch();
    }
  }

  if (!res.ok) {
    let message = res.statusText || 'Download failed';
    try {
      const data = (await res.json()) as { message?: string };
      if (typeof data.message === 'string' && data.message) message = data.message;
    } catch {
      // Non-JSON error
    }
    throw new ApiError(res.status, `HTTP_${res.status}`, message);
  }

  const blob = await res.blob();
  const filename = res.headers.get('content-disposition');
  return { blob, filename };
}

function triggerBrowserDownload(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export const traceabilityApi = {
  listScs(params: { q?: string; status?: string; source?: string; page?: number; size?: number } = {}): Promise<ScTraceSummaryPage> {
    const sp = new URLSearchParams();
    if (params.q && params.q.trim()) sp.set('q', params.q.trim());
    if (params.status && params.status !== 'ALL') sp.set('status', params.status);
    if (params.source && params.source !== 'ALL') sp.set('source', params.source);
    sp.set('page', String(params.page ?? 0));
    sp.set('size', String(params.size ?? 30));
    return apiRequest<ScTraceSummaryPage>(`/api/v1/traceability/scs?${sp.toString()}`);
  },

  getScDetail(scId: string): Promise<ScTraceDetail> {
    return apiRequest<ScTraceDetail>(`/api/v1/traceability/scs/${encodeURIComponent(scId)}`);
  },

  listPieces(
    scProductId: string,
    params: { q?: string; status?: string; issuesOnly?: boolean } = {},
  ): Promise<PieceTraceSummary[]> {
    const sp = new URLSearchParams();
    if (params.q && params.q.trim()) sp.set('q', params.q.trim());
    if (params.status && params.status !== 'ALL') sp.set('status', params.status);
    if (params.issuesOnly) sp.set('issuesOnly', 'true');
    const qs = sp.toString();
    return apiRequest<PieceTraceSummary[]>(
      `/api/v1/traceability/sc-products/${encodeURIComponent(scProductId)}/pieces${qs ? `?${qs}` : ''}`,
    );
  },

  getPieceTrace(pieceId: string): Promise<PieceTraceDetail> {
    return apiRequest<PieceTraceDetail>(`/api/v1/traceability/pieces/${encodeURIComponent(pieceId)}`);
  },

  async downloadExport(
    scope: TraceExportScope,
    id: string,
    format: TraceExportFormat,
    fallbackFilename: string,
  ): Promise<void> {
    const path = buildExportPath(scope, id, format);
    const { blob, filename } = await fetchAuthorizedBlob(path);
    const resolved = extractFilenameFromDisposition(filename, `${fallbackFilename}.${format}`);
    triggerBrowserDownload(blob, resolved);
  },

  async downloadFile(fileId: string, fallbackFilename: string): Promise<void> {
    const { blob, filename } = await fetchAuthorizedBlob(`/api/v1/traceability/files/${encodeURIComponent(fileId)}`);
    const resolved = extractFilenameFromDisposition(filename, fallbackFilename);
    triggerBrowserDownload(blob, resolved);
  },
};
