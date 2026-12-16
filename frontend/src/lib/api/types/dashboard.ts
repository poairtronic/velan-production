import { apiRequest } from '@/lib/api/client';

export interface DashboardSummary {
  scope?: string;
  metrics?: Record<string, number>;
}

export const dashboardApi = {
  summary: () => apiRequest<DashboardSummary>('/api/v1/dashboard/summary'),
};
