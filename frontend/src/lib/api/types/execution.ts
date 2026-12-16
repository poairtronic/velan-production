import { apiRequest } from '@/lib/api/client';

export const executionApi = {
  unschedule: (pieceOperationIds: string[], reason: string) =>
    apiRequest<{ unscheduledCount: number }>('/api/v1/pm/waiting-queue/unschedule', {
      method: 'POST',
      body: { pieceOperationIds, reason },
    }),
  reassign: (pieceOperationIds: string[], operatorId: string, machineId: string | null, reason: string) =>
    apiRequest<{ reassignedCount: number }>('/api/v1/pm/waiting-queue/reassign', {
      method: 'POST',
      body: { pieceOperationIds, operatorId, machineId, reason },
    }),
};
