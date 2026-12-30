import { apiRequest, buildApiUrl } from '@/lib/api/client';

export type NotificationPriority = 'CRITICAL' | 'HIGH' | 'NORMAL';

export type NotificationEventType =
  | 'QC_PENDING_DISPOSITION'
  | 'MATERIAL_READY'
  | 'MATERIAL_REDUCED'
  | 'VENDOR_DC_ATTENTION'
  | 'ECR_DELIVERY_FAILED'
  | 'REPLACEMENT_AWAITING_RELEASE'
  | 'SC_DELIVERED'
  | 'DAILY_PRIORITY_ASSIGNED'
  | 'DAILY_REPORT_READY'
  | 'QC_PASSED_OPERATOR_OOT';

export interface NotificationItem {
  id: string;
  eventType: NotificationEventType;
  priority: NotificationPriority;
  title: string;
  body: string;
  linkType: string | null;
  linkTargetId: string | null;
  metadataJson: string | null;
  isRead: boolean;
  readAt: string | null;
  createdAt: string;
}

export interface NotificationInboxPage {
  items: NotificationItem[];
  totalElements: number;
  page: number;
  size: number;
}

export interface NotificationListParams {
  page?: number;
  size?: number;
  unreadOnly?: boolean;
  priority?: NotificationPriority;
  eventType?: NotificationEventType;
}

export interface NotificationUpdateResult {
  updated: number;
}

export interface NotificationUnreadCount {
  unreadCount: number;
}

export interface MyAlertSetting {
  eventType: NotificationEventType;
  roleEnabled: boolean;
  overridden: boolean;
  effectiveEnabled: boolean;
  priority: NotificationPriority;
  emailEnabled: boolean;
}

export type EmailMode = 'DISABLED' | 'FAKE' | 'LIVE';

export type EmailOutboxStatus =
  | 'PENDING'
  | 'IN_FLIGHT'
  | 'SENT'
  | 'DEAD_LETTER'
  | 'AMBIGUOUS';

export interface NotificationPolicyRule {
  id: string;
  eventType: NotificationEventType;
  roleCode: string;
  enabled: boolean;
  defaultPriority: NotificationPriority;
  updatedAt: string;
}

export interface UpdatePolicyRuleRequest {
  eventType: NotificationEventType;
  roleCode: string;
  enabled: boolean;
  priority: NotificationPriority;
}

export interface UserNotificationOverride {
  eventType: NotificationEventType;
  enabled: boolean;
  updatedAt: string;
}

export interface EmailEventSetting {
  eventType: NotificationEventType;
  enabled: boolean;
  updatedAt: string;
}

export interface EmailDeliveryStatus {
  mode: EmailMode;
  fromConfigured: boolean;
  batchSize: number;
  retentionDays: number;
}

export interface EmailOutboxItem {
  id: string;
  notificationId: string | null;
  recipientUserId: string | null;
  toEmail: string;
  subject: string;
  status: EmailOutboxStatus;
  attempts: number;
  nextAttemptAt: string;
  lastError: string | null;
  sentAt: string | null;
  createdAt: string;
  updatedAt: string;
}

export interface EmailOutboxPage {
  items: EmailOutboxItem[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface MailSendResult {
  outcome: string;
  errorMessage: string | null;
}

export const ALL_NOTIFICATION_EVENT_TYPES: readonly NotificationEventType[] = [
  'QC_PENDING_DISPOSITION',
  'MATERIAL_READY',
  'MATERIAL_REDUCED',
  'VENDOR_DC_ATTENTION',
  'ECR_DELIVERY_FAILED',
  'REPLACEMENT_AWAITING_RELEASE',
  'SC_DELIVERED',
  'DAILY_PRIORITY_ASSIGNED',
  'DAILY_REPORT_READY',
  'QC_PASSED_OPERATOR_OOT',
] as const;

export const ALL_NOTIFICATION_PRIORITIES: readonly NotificationPriority[] = [
  'CRITICAL',
  'HIGH',
  'NORMAL',
] as const;

function idempotencyHeaders(): Record<string, string> {
  return { 'Idempotency-Key': crypto.randomUUID() };
}

export const notificationApi = {
  list: (params: NotificationListParams = {}): Promise<NotificationInboxPage> => {
    const search = new URLSearchParams();
    search.set('page', String(params.page ?? 0));
    search.set('size', String(params.size ?? 20));
    if (params.unreadOnly !== undefined) {
      search.set('unreadOnly', String(params.unreadOnly));
    }
    if (params.priority) {
      search.set('priority', params.priority);
    }
    if (params.eventType) {
      search.set('eventType', params.eventType);
    }
    return apiRequest<NotificationInboxPage>(`/api/v1/notifications?${search.toString()}`);
  },
  unreadCount: (): Promise<NotificationUnreadCount> =>
    apiRequest<NotificationUnreadCount>('/api/v1/notifications/unread-count'),
  mySettings: (): Promise<MyAlertSetting[]> =>
    apiRequest<MyAlertSetting[]>('/api/v1/notifications/my-settings'),
  markRead: (id: string): Promise<NotificationUpdateResult> =>
    apiRequest<NotificationUpdateResult>(`/api/v1/notifications/${id}/read`, { method: 'PATCH' }),
  markReadBatch: (notificationIds: string[]): Promise<NotificationUpdateResult> =>
    apiRequest<NotificationUpdateResult>('/api/v1/notifications/read-batch', {
      method: 'POST',
      body: notificationIds,
    }),
  markAllRead: (): Promise<NotificationUpdateResult> =>
    apiRequest<NotificationUpdateResult>('/api/v1/notifications/read-all', { method: 'POST' }),
  dismiss: (id: string): Promise<NotificationUpdateResult> =>
    apiRequest<NotificationUpdateResult>(`/api/v1/notifications/${id}/dismiss`, { method: 'PATCH' }),
  dismissBatch: (notificationIds: string[]): Promise<NotificationUpdateResult> =>
    apiRequest<NotificationUpdateResult>('/api/v1/notifications/dismiss-batch', {
      method: 'POST',
      body: notificationIds,
    }),
  streamTicket: (): Promise<{ ticket: string }> =>
    apiRequest<{ ticket: string }>('/api/v1/notifications/stream-ticket', { method: 'POST' }),
  streamUrl: (ticket: string): string =>
    buildApiUrl(`/api/v1/notifications/stream?ticket=${encodeURIComponent(ticket)}`),
};

export const notificationAdminApi = {
  listRules: (): Promise<NotificationPolicyRule[]> =>
    apiRequest<NotificationPolicyRule[]>('/api/v1/admin/notification-policy'),
  updateRule: (request: UpdatePolicyRuleRequest): Promise<void> =>
    apiRequest<void>('/api/v1/admin/notification-policy', {
      method: 'PUT',
      headers: idempotencyHeaders(),
      body: request,
    }),
  listUserOverrides: (userId: string): Promise<UserNotificationOverride[]> =>
    apiRequest<UserNotificationOverride[]>(
      `/api/v1/admin/users/${encodeURIComponent(userId)}/notification-overrides`,
    ),
  setUserOverride: (
    userId: string,
    request: { eventType: NotificationEventType; enabled: boolean },
  ): Promise<void> =>
    apiRequest<void>(
      `/api/v1/admin/users/${encodeURIComponent(userId)}/notification-overrides`,
      {
        method: 'PUT',
        headers: idempotencyHeaders(),
        body: request,
      },
    ),
  clearUserOverride: (userId: string, eventType: NotificationEventType): Promise<void> =>
    apiRequest<void>(
      `/api/v1/admin/users/${encodeURIComponent(userId)}/notification-overrides/${encodeURIComponent(eventType)}`,
      {
        method: 'DELETE',
        headers: idempotencyHeaders(),
      },
    ),
  getEmailStatus: (): Promise<EmailDeliveryStatus> =>
    apiRequest<EmailDeliveryStatus>('/api/v1/admin/notifications/email/status'),
  listEmailSettings: (): Promise<EmailEventSetting[]> =>
    apiRequest<EmailEventSetting[]>('/api/v1/admin/notifications/email/settings'),
  updateEmailSetting: (eventType: NotificationEventType, enabled: boolean): Promise<void> =>
    apiRequest<void>(
      `/api/v1/admin/notifications/email/settings/${encodeURIComponent(eventType)}`,
      {
        method: 'PUT',
        body: { enabled },
      },
    ),
  listEmailOutbox: (params: {
    page?: number;
    size?: number;
    status?: EmailOutboxStatus | '';
  } = {}): Promise<EmailOutboxPage> => {
    const search = new URLSearchParams();
    search.set('page', String(params.page ?? 0));
    search.set('size', String(params.size ?? 20));
    if (params.status) {
      search.set('status', params.status);
    }
    return apiRequest<EmailOutboxPage>(
      `/api/v1/admin/notifications/email/outbox?${search.toString()}`,
    );
  },
  retryEmailOutbox: (
    id: string,
    payload: { reason: string; confirmAmbiguous?: boolean },
  ): Promise<void> =>
    apiRequest<void>(
      `/api/v1/admin/notifications/email/outbox/${encodeURIComponent(id)}/retry`,
      {
        method: 'POST',
        headers: idempotencyHeaders(),
        body: payload,
      },
    ),
  sendTestEmail: (): Promise<MailSendResult> =>
    apiRequest<MailSendResult>('/api/v1/admin/notifications/email/test', {
      method: 'POST',
      headers: idempotencyHeaders(),
    }),
};
