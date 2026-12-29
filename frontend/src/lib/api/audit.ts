import { apiRequest, buildApiUrl, getAccessToken, type PageResult } from '@/lib/api/client';

export interface AuditRecord {
  id: string;
  scId: string | null;
  requestId: string | null;
  actorId: string | null;
  actorRole: string | null;
  actorName: string | null;
  actorLogin: string | null;
  departmentId: string | null;
  departmentCode: string | null;
  departmentName: string | null;
  action: string;
  entityType: string;
  entityId: string;
  detailsJson: string | null;
  createdAt: string;
}

export interface AuditStats {
  total: number;
  last24Hours: number;
  activeActors24h: number;
  olderThan30Days: number;
  retentionDays: number;
}

export interface DepartmentFacet {
  id: string;
  code: string;
  name: string;
}

export interface AuditFacets {
  entityTypes: string[];
  actions: string[];
  departments: DepartmentFacet[];
}

export interface AuditQueryParams {
  entityType?: string | undefined;
  entityId?: string | undefined;
  departmentId?: string | undefined;
  action?: string | undefined;
  q?: string | undefined;
  from?: string | undefined;
  to?: string | undefined;
  page?: number | undefined;
  size?: number | undefined;
  sort?: string | undefined;
}

export interface PurgeAuditResult {
  deletedCount: number;
  cutoff: string;
  retentionDays: number;
}

function buildQueryString(params: AuditQueryParams): string {
  const sp = new URLSearchParams();
  if (params.entityType?.trim()) sp.set('entityType', params.entityType.trim());
  if (params.entityId?.trim()) sp.set('entityId', params.entityId.trim());
  if (params.departmentId?.trim()) sp.set('departmentId', params.departmentId.trim());
  if (params.action?.trim()) sp.set('action', params.action.trim());
  if (params.q?.trim()) sp.set('q', params.q.trim());
  if (params.from) sp.set('from', params.from);
  if (params.to) sp.set('to', params.to);
  if (params.page !== undefined) sp.set('page', String(params.page));
  if (params.size !== undefined) sp.set('size', String(params.size));
  if (params.sort) sp.set('sort', params.sort);
  return sp.toString();
}

export async function listAuditLogs(params: AuditQueryParams = {}): Promise<PageResult<AuditRecord>> {
  const qs = buildQueryString(params);
  return apiRequest<PageResult<AuditRecord>>(`/api/v1/admin/audit-logs${qs ? `?${qs}` : ''}`);
}

export async function getAuditStats(): Promise<AuditStats> {
  return apiRequest<AuditStats>('/api/v1/admin/audit-logs/stats');
}

export async function getAuditFacets(): Promise<AuditFacets> {
  return apiRequest<AuditFacets>('/api/v1/admin/audit-logs/facets');
}

export async function purgeExpiredAuditLogs(
  olderThanDays = 30,
  reason?: string,
): Promise<PurgeAuditResult> {
  const sp = new URLSearchParams({ olderThanDays: String(olderThanDays) });
  if (reason?.trim()) sp.set('reason', reason.trim());
  return apiRequest<PurgeAuditResult>(`/api/v1/admin/audit-logs/expired?${sp.toString()}`, {
    method: 'DELETE',
  });
}

export async function downloadAuditCsv(params: AuditQueryParams = {}): Promise<void> {
  const qs = buildQueryString({ ...params, page: undefined, size: undefined, sort: undefined });
  const token = getAccessToken();
  const res = await fetch(buildApiUrl(`/api/v1/admin/audit-logs/export${qs ? `?${qs}` : ''}`), {
    headers: token ? { Authorization: `Bearer ${token}` } : {},
  });
  if (!res.ok) {
    throw new Error(`CSV export failed (HTTP ${res.status})`);
  }
  const blob = await res.blob();
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = `audit-logs-${new Date().toISOString().slice(0, 10)}.csv`;
  document.body.appendChild(a);
  a.click();
  a.remove();
  URL.revokeObjectURL(url);
}
