import { apiRequest, unwrapList, type PageResult } from '@/lib/api/client';

export interface MasterDataListParams {
  page?: number;
  size?: number;
  sort?: string;
  active?: boolean;
  q?: string;
  operationFamilyId?: string;
}

export interface UnitDto {
  id: string;
  code: string;
  name: string;
  active: boolean;
  createdAt?: string;
  updatedAt?: string;
}

export interface UnitCreateInput {
  code: string;
  name: string;
}

export interface UnitUpdateInput {
  name: string;
}

export interface MasterDataStatusInput {
  active: boolean;
  reason?: string;
}

export interface SectionDto {
  id: string;
  code: string;
  name: string;
  active: boolean;
  operationCount?: number;
  createdAt?: string;
  updatedAt?: string;
}

export interface SectionUpsertInput {
  code: string;
  name: string;
}

export interface MachineDto {
  id: string;
  code: string;
  name: string;
  sectionId?: string | null;
  active: boolean;
  assignedOperations?: string[];
  createdAt?: string;
  updatedAt?: string;
}

export interface MachineCreateInput {
  code: string;
  name: string;
  sectionId?: string | null;
}

export interface MachineUpdateInput {
  name: string;
  sectionId?: string | null;
}

export interface VendorDto {
  id: string;
  code: string;
  name: string;
  active: boolean;
  createdAt?: string;
  updatedAt?: string;
}

export interface VendorCreateInput {
  code: string;
  name: string;
}

export interface VendorUpdateInput {
  name: string;
}

export type ParameterDataType = 'NUMERIC' | 'YES_NO' | 'SINGLE_SELECT' | 'TEXT' | 'IMAGE' | 'SIGNATURE';
export type ParameterKind = 'STATIC' | 'DYNAMIC';

export interface ParameterDto {
  id: string;
  code: string;
  name: string;
  description?: string | null;
  operationFamilyId?: string | null;
  operationFamilyName?: string | null;
  kind: ParameterKind;
  dataType: ParameterDataType;
  unit?: string | null;
  active: boolean;
  usageCount?: number;
  isOptional?: boolean;
}

export interface ParameterCreateInput {
  code: string;
  name: string;
  description?: string | null;
  operationFamilyId?: string | null;
  kind: ParameterKind;
  dataType: ParameterDataType;
  unit?: string | null;
}

export interface ParameterUpdateInput {
  name: string;
  description?: string | null;
  operationFamilyId?: string | null;
  kind: ParameterKind;
  dataType: ParameterDataType;
  unit?: string | null;
}

export interface OperationFamilyDto {
  id: string;
  code: string;
  name: string;
  active: boolean;
}

export interface ProcessTemplateStepDto {
  id: string;
  position: number;
  operationId: string;
  operationCode: string;
  operationName: string;
  sectionName: string;
  operationActive: boolean;
}

export interface ProcessTemplateDto {
  id: string;
  code: string;
  name: string;
  description?: string | null;
  status: 'DRAFT' | 'ACTIVE' | 'INACTIVE';
  active: boolean;
  version: number;
  stepCount: number;
  usageCount: number;
}

export interface ProcessTemplateDetailDto extends ProcessTemplateDto {
  steps: ProcessTemplateStepDto[];
}

export interface ParameterOptionDto {
  id: string;
  code: string;
  label: string;
  active: boolean;
  sortOrder?: number;
}

export interface ChecklistDto {
  id: string;
  code: string;
  name: string;
  description?: string | null;
  active: boolean;
  usageCount: number;
  parameterCount: number;
}

export interface ChecklistParameterDto {
  parameterId: string;
  code: string;
  name: string;
  dataType: ParameterDataType;
  unit?: string | null;
  position: number;
}

export interface OperationDto {
  id: string;
  code: string;
  name: string;
  sectionId: string;
  sectionName: string;
  kind: 'IN_HOUSE' | 'VENDOR';
  active: boolean;
  usageCount: number;
  checklistCount: number;
  directParameterCount: number;
  effectiveParameterCount: number;
  machineCount: number;
  operationFamilyId?: string | null;
  operationFamilyName?: string | null;
}

export interface OperationChecklistLinkDto {
  checklistId: string;
  code: string;
  name: string;
  position: number;
}

export interface OperationParameterLinkDto {
  parameterId: string;
  code: string;
  name: string;
  dataType: ParameterDataType;
  position: number;
}

export interface OperationMachineLinkDto {
  machineId: string;
  code: string;
  name: string;
}

function buildQuery(params?: MasterDataListParams): string {
  if (!params) return '';
  const qs = new URLSearchParams();
  if (params.page !== undefined) qs.set('page', String(params.page));
  if (params.size !== undefined) qs.set('size', String(params.size));
  if (params.sort) qs.set('sort', params.sort);
  if (params.active !== undefined) qs.set('active', String(params.active));
  if (params.q && params.q.trim()) qs.set('q', params.q.trim());
  if (params.operationFamilyId) qs.set('operationFamilyId', params.operationFamilyId);
  const str = qs.toString();
  return str ? `?${str}` : '';
}

export const engineeringApi = {
  units: {
    list: async (params?: MasterDataListParams): Promise<UnitDto[]> => {
      const res = await apiRequest<UnitDto[] | PageResult<UnitDto>>(
        `/api/v1/units${buildQuery({ size: 100, ...params })}`,
      );
      return unwrapList(res);
    },
    create: (body: UnitCreateInput): Promise<UnitDto> =>
      apiRequest<UnitDto>('/api/v1/units', {
        method: 'POST',
        body,
      }),
    update: (id: string, body: UnitUpdateInput): Promise<UnitDto> =>
      apiRequest<UnitDto>(`/api/v1/units/${id}`, {
        method: 'PUT',
        body,
      }),
    updateStatus: (id: string, body: MasterDataStatusInput): Promise<UnitDto> =>
      apiRequest<UnitDto>(`/api/v1/units/${id}/status`, {
        method: 'PATCH',
        body,
      }),
  },
  sections: {
    list: async (params?: MasterDataListParams): Promise<SectionDto[]> => {
      const res = await apiRequest<SectionDto[] | PageResult<SectionDto>>(
        `/api/v1/sections${buildQuery({ size: 100, ...params })}`,
      );
      return unwrapList(res);
    },
    create: (body: SectionUpsertInput): Promise<SectionDto> =>
      apiRequest<SectionDto>('/api/v1/sections', {
        method: 'POST',
        body,
      }),
    update: (id: string, body: SectionUpsertInput): Promise<SectionDto> =>
      apiRequest<SectionDto>(`/api/v1/sections/${id}`, {
        method: 'PUT',
        body,
      }),
    updateStatus: (id: string, body: MasterDataStatusInput): Promise<SectionDto> =>
      apiRequest<SectionDto>(`/api/v1/sections/${id}/status`, {
        method: 'PATCH',
        body,
      }),
  },
  machines: {
    list: async (params?: MasterDataListParams): Promise<MachineDto[]> => {
      const res = await apiRequest<MachineDto[] | PageResult<MachineDto>>(
        `/api/v1/machines${buildQuery({ size: 100, ...params })}`,
      );
      return unwrapList(res);
    },
    create: (body: MachineCreateInput): Promise<MachineDto> =>
      apiRequest<MachineDto>('/api/v1/machines', {
        method: 'POST',
        body,
      }),
    update: (id: string, body: MachineUpdateInput): Promise<MachineDto> =>
      apiRequest<MachineDto>(`/api/v1/machines/${id}`, {
        method: 'PUT',
        body,
      }),
    updateStatus: (id: string, body: MasterDataStatusInput): Promise<MachineDto> =>
      apiRequest<MachineDto>(`/api/v1/machines/${id}/status`, {
        method: 'PATCH',
        body,
      }),
  },
  vendors: {
    list: async (params?: MasterDataListParams): Promise<VendorDto[]> => {
      const res = await apiRequest<VendorDto[] | PageResult<VendorDto>>(
        `/api/v1/vendors${buildQuery({ size: 100, ...params })}`,
      );
      return unwrapList(res);
    },
    create: (body: VendorCreateInput): Promise<VendorDto> =>
      apiRequest<VendorDto>('/api/v1/vendors', {
        method: 'POST',
        body,
      }),
    update: (id: string, body: VendorUpdateInput): Promise<VendorDto> =>
      apiRequest<VendorDto>(`/api/v1/vendors/${id}`, {
        method: 'PUT',
        body,
      }),
    updateStatus: (id: string, body: MasterDataStatusInput): Promise<VendorDto> =>
      apiRequest<VendorDto>(`/api/v1/vendors/${id}/status`, {
        method: 'PATCH',
        body,
      }),
  },
  parameters: {
    list: async (params?: MasterDataListParams & { dataType?: ParameterDataType }): Promise<ParameterDto[]> => {
      const res = await apiRequest<ParameterDto[] | PageResult<ParameterDto>>(
        `/api/v1/parameters${buildQuery({ size: 100, ...params })}`,
      );
      return unwrapList(res);
    },
    create: (body: ParameterCreateInput): Promise<ParameterDto> =>
      apiRequest<ParameterDto>('/api/v1/parameters', {
        method: 'POST',
        body,
      }),
    update: (id: string, body: ParameterUpdateInput): Promise<ParameterDto> =>
      apiRequest<ParameterDto>(`/api/v1/parameters/${id}`, {
        method: 'PUT',
        body,
      }),
    updateStatus: (id: string, body: MasterDataStatusInput): Promise<ParameterDto> =>
      apiRequest<ParameterDto>(`/api/v1/parameters/${id}/status`, {
        method: 'PATCH',
        body,
      }),
    options: {
      list: (parameterId: string): Promise<ParameterOptionDto[]> =>
        apiRequest<ParameterOptionDto[]>(`/api/v1/parameters/${parameterId}/options`),
      create: (parameterId: string, body: { code: string; label: string }): Promise<ParameterOptionDto> =>
        apiRequest<ParameterOptionDto>(`/api/v1/parameters/${parameterId}/options`, {
          method: 'POST',
          body,
        }),
      updateLabel: (parameterId: string, optionId: string, body: { label: string }): Promise<ParameterOptionDto> =>
        apiRequest<ParameterOptionDto>(`/api/v1/parameters/${parameterId}/options/${optionId}`, {
          method: 'PUT',
          body,
        }),
      updateStatus: (
        parameterId: string,
        optionId: string,
        body: MasterDataStatusInput,
      ): Promise<ParameterOptionDto> =>
        apiRequest<ParameterOptionDto>(`/api/v1/parameters/${parameterId}/options/${optionId}/status`, {
          method: 'PATCH',
          body,
        }),
      reorder: (parameterId: string, optionIds: string[]): Promise<ParameterOptionDto[]> =>
        apiRequest<ParameterOptionDto[]>(`/api/v1/parameters/${parameterId}/options/reorder`, {
          method: 'PUT',
          body: { optionIds },
        }),
    },
  },
  checklists: {
    list: async (params?: MasterDataListParams): Promise<ChecklistDto[]> => {
      const res = await apiRequest<ChecklistDto[] | PageResult<ChecklistDto>>(
        `/api/v1/checklists${buildQuery({ size: 100, ...params })}`,
      );
      return unwrapList(res);
    },
    create: (body: { code: string; name: string; description?: string | null }): Promise<ChecklistDto> =>
      apiRequest<ChecklistDto>('/api/v1/checklists', {
        method: 'POST',
        body,
      }),
    update: (id: string, body: { name: string; description?: string | null }): Promise<ChecklistDto> =>
      apiRequest<ChecklistDto>(`/api/v1/checklists/${id}`, {
        method: 'PUT',
        body,
      }),
    updateStatus: (id: string, body: MasterDataStatusInput): Promise<ChecklistDto> =>
      apiRequest<ChecklistDto>(`/api/v1/checklists/${id}/status`, {
        method: 'PATCH',
        body,
      }),
    parameters: {
      list: (checklistId: string): Promise<ChecklistParameterDto[]> =>
        apiRequest<ChecklistParameterDto[]>(`/api/v1/checklists/${checklistId}/parameters`),
      add: (checklistId: string, parameterId: string): Promise<ChecklistParameterDto> =>
        apiRequest<ChecklistParameterDto>(`/api/v1/checklists/${checklistId}/parameters`, {
          method: 'POST',
          body: { parameterId },
        }),
      remove: (checklistId: string, parameterId: string): Promise<void> =>
        apiRequest<void>(`/api/v1/checklists/${checklistId}/parameters/${parameterId}`, {
          method: 'DELETE',
        }),
      reorder: (checklistId: string, parameterIds: string[]): Promise<ChecklistParameterDto[]> =>
        apiRequest<ChecklistParameterDto[]>(`/api/v1/checklists/${checklistId}/parameters/reorder`, {
          method: 'PUT',
          body: { parameterIds },
        }),
    },
  },
  operations: {
    list: async (params?: MasterDataListParams): Promise<OperationDto[]> => {
      const res = await apiRequest<OperationDto[] | PageResult<OperationDto>>(
        `/api/v1/operations${buildQuery({ size: 100, ...params })}`,
      );
      return unwrapList(res);
    },
    create: (body: {
      code: string;
      name: string;
      sectionId: string;
      kind: 'IN_HOUSE';
      operationFamilyId?: string | null;
    }): Promise<OperationDto> =>
      apiRequest<OperationDto>('/api/v1/operations', {
        method: 'POST',
        body,
      }),
    update: (
      id: string,
      body: {
        name: string;
        sectionId: string;
        kind: 'IN_HOUSE';
        operationFamilyId?: string | null;
      },
    ): Promise<OperationDto> =>
      apiRequest<OperationDto>(`/api/v1/operations/${id}`, {
        method: 'PUT',
        body,
      }),
    updateStatus: (id: string, body: MasterDataStatusInput): Promise<OperationDto> =>
      apiRequest<OperationDto>(`/api/v1/operations/${id}/status`, {
        method: 'PATCH',
        body,
      }),
    checklists: {
      list: (operationId: string): Promise<OperationChecklistLinkDto[]> =>
        apiRequest<OperationChecklistLinkDto[]>(`/api/v1/operations/${operationId}/checklists`),
      add: (operationId: string, checklistId: string): Promise<OperationChecklistLinkDto> =>
        apiRequest<OperationChecklistLinkDto>(`/api/v1/operations/${operationId}/checklists`, {
          method: 'POST',
          body: { checklistId },
        }),
      remove: (operationId: string, checklistId: string): Promise<void> =>
        apiRequest<void>(`/api/v1/operations/${operationId}/checklists/${checklistId}`, {
          method: 'DELETE',
        }),
      reorder: (operationId: string, checklistIds: string[]): Promise<OperationChecklistLinkDto[]> =>
        apiRequest<OperationChecklistLinkDto[]>(`/api/v1/operations/${operationId}/checklists/reorder`, {
          method: 'PUT',
          body: { checklistIds },
        }),
    },
    parameters: {
      list: (operationId: string): Promise<OperationParameterLinkDto[]> =>
        apiRequest<OperationParameterLinkDto[]>(`/api/v1/operations/${operationId}/parameters`),
      add: (operationId: string, parameterId: string): Promise<OperationParameterLinkDto> =>
        apiRequest<OperationParameterLinkDto>(`/api/v1/operations/${operationId}/parameters`, {
          method: 'POST',
          body: { parameterId },
        }),
      remove: (operationId: string, parameterId: string): Promise<void> =>
        apiRequest<void>(`/api/v1/operations/${operationId}/parameters/${parameterId}`, {
          method: 'DELETE',
        }),
      reorder: (operationId: string, parameterIds: string[]): Promise<OperationParameterLinkDto[]> =>
        apiRequest<OperationParameterLinkDto[]>(`/api/v1/operations/${operationId}/parameters/reorder`, {
          method: 'PUT',
          body: { parameterIds },
        }),
    },
    machines: {
      list: (operationId: string): Promise<OperationMachineLinkDto[]> =>
        apiRequest<OperationMachineLinkDto[]>(`/api/v1/operations/${operationId}/machines`),
      add: (operationId: string, machineId: string): Promise<OperationMachineLinkDto> =>
        apiRequest<OperationMachineLinkDto>(`/api/v1/operations/${operationId}/machines`, {
          method: 'POST',
          body: { machineId },
        }),
      remove: (operationId: string, machineId: string): Promise<void> =>
        apiRequest<void>(`/api/v1/operations/${operationId}/machines/${machineId}`, {
          method: 'DELETE',
        }),
    },
  },
  operationFamilies: {
    list: async (params?: MasterDataListParams): Promise<OperationFamilyDto[]> => {
      const res = await apiRequest<OperationFamilyDto[] | PageResult<OperationFamilyDto>>(
        `/api/v1/operation-families${buildQuery({ size: 100, ...params })}`,
      );
      return unwrapList(res);
    },
    create: (body: { code: string; name: string }): Promise<OperationFamilyDto> =>
      apiRequest<OperationFamilyDto>('/api/v1/operation-families', {
        method: 'POST',
        body,
      }),
    update: (id: string, body: { name: string }): Promise<OperationFamilyDto> =>
      apiRequest<OperationFamilyDto>(`/api/v1/operation-families/${id}`, {
        method: 'PUT',
        body,
      }),
    updateStatus: (id: string, body: MasterDataStatusInput): Promise<OperationFamilyDto> =>
      apiRequest<OperationFamilyDto>(`/api/v1/operation-families/${id}/status`, {
        method: 'PATCH',
        body,
      }),
  },
  processTemplates: {
    list: async (params?: MasterDataListParams): Promise<ProcessTemplateDto[]> => {
      const res = await apiRequest<ProcessTemplateDto[] | PageResult<ProcessTemplateDto>>(
        `/api/v1/process-templates${buildQuery({ size: 100, ...params })}`,
      );
      return unwrapList(res);
    },
    getById: (id: string): Promise<ProcessTemplateDetailDto> =>
      apiRequest<ProcessTemplateDetailDto>(`/api/v1/process-templates/${id}`),
    create: (body: { code: string; name: string; description?: string | null }): Promise<ProcessTemplateDto> =>
      apiRequest<ProcessTemplateDto>('/api/v1/process-templates', {
        method: 'POST',
        body,
      }),
    update: (id: string, body: { name: string; description?: string | null; version: number }): Promise<ProcessTemplateDto> =>
      apiRequest<ProcessTemplateDto>(`/api/v1/process-templates/${id}`, {
        method: 'PUT',
        body,
      }),
    activate: (id: string, version: number): Promise<ProcessTemplateDto> =>
      apiRequest<ProcessTemplateDto>(`/api/v1/process-templates/${id}/activate`, {
        method: 'POST',
        body: { version },
      }),
    deactivate: (id: string, version: number): Promise<ProcessTemplateDto> =>
      apiRequest<ProcessTemplateDto>(`/api/v1/process-templates/${id}/deactivate`, {
        method: 'POST',
        body: { version },
      }),
    reactivate: (id: string, version: number): Promise<ProcessTemplateDto> =>
      apiRequest<ProcessTemplateDto>(`/api/v1/process-templates/${id}/reactivate`, {
        method: 'POST',
        body: { version },
      }),
    clone: (id: string, body?: { code?: string; name?: string }): Promise<ProcessTemplateDto> =>
      apiRequest<ProcessTemplateDto>(`/api/v1/process-templates/${id}/clone`, {
        method: 'POST',
        body: body ?? {},
      }),
    steps: {
      add: (templateId: string, operationId: string, version: number): Promise<ProcessTemplateStepDto> =>
        apiRequest<ProcessTemplateStepDto>(`/api/v1/process-templates/${templateId}/steps`, {
          method: 'POST',
          body: { operationId, version },
        }),
      remove: (templateId: string, stepId: string, version: number): Promise<void> =>
        apiRequest<void>(`/api/v1/process-templates/${templateId}/steps/${stepId}?version=${version}`, {
          method: 'DELETE',
        }),
      reorder: (templateId: string, stepIds: string[], version: number): Promise<ProcessTemplateStepDto[]> =>
        apiRequest<ProcessTemplateStepDto[]>(`/api/v1/process-templates/${templateId}/steps/reorder`, {
          method: 'PUT',
          body: { version, stepIds },
        }),
    },
  },
};
