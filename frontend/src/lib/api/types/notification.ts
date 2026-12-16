import { apiRequest } from '@/lib/api/client';

export interface NotificationItem {
  id: string;
  title: string;
  body: string;
  readAt: string | null;
  createdAt: string;
}

export const notificationApi = {
  list: (page = 0, size = 20) =>
    apiRequest<{ items: NotificationItem[]; unreadCount: number }>(`/api/v1/notifications?page=${page}&size=${size}`),
  markRead: (id: string) => apiRequest<void>(`/api/v1/notifications/${id}/read`, { method: 'POST' }),
  markAllRead: () => apiRequest<void>('/api/v1/notifications/read-all', { method: 'POST' }),
  dismiss: (id: string) => apiRequest<void>(`/api/v1/notifications/${id}/dismiss`, { method: 'POST' }),
  streamTicket: () => apiRequest<{ ticket: string }>('/api/v1/notifications/stream-ticket', { method: 'POST' }),
};
