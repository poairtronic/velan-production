import { apiRequest } from '@/lib/api/client';

export interface OperationItem {
  id: string;
  code: string;
  name: string;
  sectionId: string;
  sectionName: string;
  kind: 'IN_HOUSE' | 'VENDOR' | 'QC';
  active: boolean;
  targetDays: number | null;
}

export async function updateOperationTargetDays(
  id: string,
  targetDays: number | null,
): Promise<OperationItem> {
  return apiRequest<OperationItem>(`/api/v1/operations/${id}/target-days`, {
    method: 'PATCH',
    body: JSON.stringify({ targetDays }),
  });
}

export async function bulkUpdateOperationTargetDays(
  operationIds: string[],
  targetDays: number | null,
): Promise<{ updatedCount: number }> {
  return apiRequest<{ updatedCount: number }>('/api/v1/operations/target-days/bulk', {
    method: 'PATCH',
    body: JSON.stringify({ operationIds, targetDays }),
  });
}
