import { apiRequest } from '@/lib/api/client';
import type { PageResult } from './common';

export interface MasterDataItem {
  id: string;
  code: string;
  name: string;
  active: boolean;
  usageCount?: number;
}

export interface ProcessTemplateDto {
  id: string;
  name: string;
  status: string;
  version: number;
  stepCount?: number;
}

export const engineeringApi = {
  listUnits: (page = 0, size = 50) =>
    apiRequest<PageResult<MasterDataItem>>(`/api/v1/units?page=${page}&size=${size}`),
  listParameters: (page = 0, size = 50) =>
    apiRequest<PageResult<MasterDataItem>>(`/api/v1/parameters?page=${page}&size=${size}`),
  listChecklists: (page = 0, size = 50) =>
    apiRequest<PageResult<MasterDataItem>>(`/api/v1/checklists?page=${page}&size=${size}`),
  listOperations: (page = 0, size = 50) =>
    apiRequest<PageResult<MasterDataItem>>(`/api/v1/operations?page=${page}&size=${size}`),
  listMachines: (page = 0, size = 50) =>
    apiRequest<PageResult<MasterDataItem>>(`/api/v1/machines?page=${page}&size=${size}`),
  listVendors: (page = 0, size = 50) =>
    apiRequest<PageResult<MasterDataItem>>(`/api/v1/vendors?page=${page}&size=${size}`),
  listTemplates: (page = 0, size = 50) =>
    apiRequest<PageResult<ProcessTemplateDto>>(`/api/v1/process-templates?page=${page}&size=${size}`),
  activateTemplate: (id: string) =>
    apiRequest<void>(`/api/v1/process-templates/${id}/activate`, { method: 'POST' }),
  deactivateTemplate: (id: string) =>
    apiRequest<void>(`/api/v1/process-templates/${id}/deactivate`, { method: 'POST' }),
  cloneTemplate: (id: string) =>
    apiRequest<ProcessTemplateDto>(`/api/v1/process-templates/${id}/clone`, { method: 'POST' }),
};
