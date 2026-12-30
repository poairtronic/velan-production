import { useCallback, useEffect, useMemo, useState } from 'react';
import { getRoles, listUsers, type UserSummaryItem } from '@/lib/api/iam';
import {
  ALL_NOTIFICATION_EVENT_TYPES,
  ALL_NOTIFICATION_PRIORITIES,
  notificationAdminApi,
  type EmailDeliveryStatus,
  type EmailEventSetting,
  type EmailOutboxItem,
  type EmailOutboxStatus,
  type NotificationEventType,
  type NotificationPolicyRule,
  type NotificationPriority,
  type UserNotificationOverride,
} from '@/lib/api/types/notification';

const DEFAULT_ROLES = ['ADMIN', 'PM', 'QC', 'MANAGEMENT', 'OPERATOR', 'DESIGNER'] as const;

const EVENT_META: Record<
  NotificationEventType,
  { label: string; description: string; restrictedRoles?: readonly string[] }
> = {
  QC_PENDING_DISPOSITION: {
    label: 'QC Pending Disposition',
    description: 'QC exceptions awaiting PM disposition.',
  },
  MATERIAL_READY: {
    label: 'Material Ready',
    description: 'RM confirmed material is ready for production.',
  },
  MATERIAL_REDUCED: {
    label: 'Material Reduced',
    description: 'RM reduced issued material quantity (critical alert).',
  },
  VENDOR_DC_ATTENTION: {
    label: 'Vendor DC Attention',
    description: 'Vendor DC anomalies or high-severity reconciliation findings.',
  },
  ECR_DELIVERY_FAILED: {
    label: 'ECR Delivery Failed',
    description: 'ECR outbox reached DEAD_LETTER / AMBIGUOUS_TIMEOUT (or report gen failed).',
  },
  REPLACEMENT_AWAITING_RELEASE: {
    label: 'Replacement Awaiting Release',
    description: 'Replacement piece created after reject & restart awaits release.',
  },
  SC_DELIVERED: {
    label: 'Size Card Delivered',
    description: 'Size Card automatically marked DELIVERED.',
  },
  DAILY_PRIORITY_ASSIGNED: {
    label: 'Daily Priority Assigned',
    description: 'Always sent directly to the assigned operator (role rule optional).',
  },
  DAILY_REPORT_READY: {
    label: 'Daily 9 AM Report Ready',
    description: 'Daily Excel report generated and ready to download.',
    restrictedRoles: ['ADMIN', 'MANAGEMENT'],
  },
  QC_PASSED_OPERATOR_OOT: {
    label: 'QC Passed (Operator OOT)',
    description: 'Piece passed QC, but operator recorded out-of-tolerance values.',
  },
};

const OUTBOX_STATUS_OPTIONS: Array<{ value: EmailOutboxStatus | ''; label: string }> = [
  { value: '', label: 'All statuses' },
  { value: 'PENDING', label: 'PENDING' },
  { value: 'IN_FLIGHT', label: 'IN_FLIGHT' },
  { value: 'SENT', label: 'SENT' },
  { value: 'DEAD_LETTER', label: 'DEAD_LETTER' },
  { value: 'AMBIGUOUS', label: 'AMBIGUOUS' },
];

const OUTBOX_PAGE_SIZE = 20;

function outboxBadgeClass(status: EmailOutboxStatus): string {
  switch (status) {
    case 'SENT':
      return 'bg-emerald-100 text-emerald-800';
    case 'DEAD_LETTER':
      return 'bg-red-100 text-red-800';
    case 'AMBIGUOUS':
      return 'bg-amber-100 text-amber-800';
    case 'IN_FLIGHT':
      return 'bg-blue-100 text-blue-800';
    case 'PENDING':
    default:
      return 'bg-slate-100 text-slate-700';
  }
}

function prioritySelectClass(priority: NotificationPriority): string {
  switch (priority) {
    case 'CRITICAL':
      return 'border-red-300 bg-red-50 text-red-800';
    case 'HIGH':
      return 'border-amber-300 bg-amber-50 text-amber-800';
    case 'NORMAL':
    default:
      return 'border-blue-300 bg-blue-50 text-blue-800';
  }
}

function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleString();
}

export function NotificationPolicyPage(): React.JSX.Element {
  const [roles, setRoles] = useState<string[]>([...DEFAULT_ROLES]);
  const [rules, setRules] = useState<NotificationPolicyRule[]>([]);
  const [eventSearch, setEventSearch] = useState('');
  const [savingRuleKey, setSavingRuleKey] = useState<string | null>(null);

  const [emailStatus, setEmailStatus] = useState<EmailDeliveryStatus | null>(null);
  const [emailSettings, setEmailSettings] = useState<EmailEventSetting[]>([]);
  const [savingEmailEvent, setSavingEmailEvent] = useState<NotificationEventType | null>(null);

  const [outboxItems, setOutboxItems] = useState<EmailOutboxItem[]>([]);
  const [outboxPage, setOutboxPage] = useState(0);
  const [outboxTotal, setOutboxTotal] = useState(0);
  const [outboxTotalPages, setOutboxTotalPages] = useState(0);
  const [outboxStatusFilter, setOutboxStatusFilter] = useState<EmailOutboxStatus | ''>('');

  const [users, setUsers] = useState<UserSummaryItem[]>([]);
  const [userSearch, setUserSearch] = useState('');
  const [selectedUserId, setSelectedUserId] = useState('');
  const [userOverrides, setUserOverrides] = useState<UserNotificationOverride[]>([]);
  const [loadingOverrides, setLoadingOverrides] = useState(false);
  const [savingOverrideEvent, setSavingOverrideEvent] = useState<NotificationEventType | null>(null);

  const [retryTarget, setRetryTarget] = useState<EmailOutboxItem | null>(null);
  const [retryReason, setRetryReason] = useState('');
  const [confirmAmbiguous, setConfirmAmbiguous] = useState(false);
  const [retrying, setRetrying] = useState(false);

  const [testingEmail, setTestingEmail] = useState(false);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [warnings, setWarnings] = useState<string[]>([]);
  const [message, setMessage] = useState<string | null>(null);

  const loadOutbox = useCallback(
    async (page: number, status: EmailOutboxStatus | ''): Promise<void> => {
      const o = await notificationAdminApi.listEmailOutbox({
        page,
        size: OUTBOX_PAGE_SIZE,
        status,
      });
      setOutboxItems(o.items ?? []);
      setOutboxPage(o.page ?? page);
      setOutboxTotal(o.totalElements ?? 0);
      setOutboxTotalPages(o.totalPages ?? 0);
    },
    [],
  );

  const loadAll = useCallback(async (): Promise<void> => {
    setLoading(true);
    setError(null);
    setWarnings([]);
    const nextWarnings: string[] = [];

    const [rulesRes, statusRes, emailSettingsRes, usersRes, rolesRes, outboxRes] =
      await Promise.allSettled([
        notificationAdminApi.listRules(),
        notificationAdminApi.getEmailStatus(),
        notificationAdminApi.listEmailSettings(),
        listUsers({ size: 100, active: true }),
        getRoles(),
        notificationAdminApi.listEmailOutbox({
          page: outboxPage,
          size: OUTBOX_PAGE_SIZE,
          status: outboxStatusFilter,
        }),
      ]);

    if (rulesRes.status === 'fulfilled') {
      setRules(rulesRes.value ?? []);
    } else {
      nextWarnings.push(
        `Policy rules failed to load: ${rulesRes.reason instanceof Error ? rulesRes.reason.message : 'Unknown error'}`,
      );
    }

    if (statusRes.status === 'fulfilled') {
      setEmailStatus(statusRes.value);
    } else {
      setEmailStatus(null);
      nextWarnings.push(
        `Email status unavailable (restart backend if recently updated): ${statusRes.reason instanceof Error ? statusRes.reason.message : 'Unknown error'}`,
      );
    }

    if (emailSettingsRes.status === 'fulfilled') {
      setEmailSettings(emailSettingsRes.value ?? []);
    } else {
      nextWarnings.push(
        `Email event settings failed to load: ${emailSettingsRes.reason instanceof Error ? emailSettingsRes.reason.message : 'Unknown error'}`,
      );
    }

    if (usersRes.status === 'fulfilled') {
      setUsers(usersRes.value.items ?? []);
    } else {
      nextWarnings.push('User directory unavailable for override picker.');
    }

    if (rolesRes.status === 'fulfilled' && rolesRes.value.length > 0) {
      const roleNames = rolesRes.value.map((r) => r.name.toUpperCase());
      const ordered = [
        ...DEFAULT_ROLES.filter((r) => roleNames.includes(r)),
        ...roleNames.filter((r) => !(DEFAULT_ROLES as readonly string[]).includes(r)),
      ];
      setRoles(ordered);
    }

    if (outboxRes.status === 'fulfilled') {
      setOutboxItems(outboxRes.value.items ?? []);
      setOutboxPage(outboxRes.value.page ?? outboxPage);
      setOutboxTotal(outboxRes.value.totalElements ?? 0);
      setOutboxTotalPages(outboxRes.value.totalPages ?? 0);
    } else {
      nextWarnings.push(
        `Email outbox failed to load: ${outboxRes.reason instanceof Error ? outboxRes.reason.message : 'Unknown error'}`,
      );
    }

    setWarnings(nextWarnings);
    setLoading(false);
  }, [outboxPage, outboxStatusFilter]);

  useEffect(() => {
    void loadAll();
    // Initial mount load only; filter/page changes call loadOutbox directly.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const loadOverridesForUser = useCallback(async (userId: string): Promise<void> => {
    if (!userId) {
      setUserOverrides([]);
      return;
    }
    setLoadingOverrides(true);
    setError(null);
    try {
      const rows = await notificationAdminApi.listUserOverrides(userId);
      setUserOverrides(rows ?? []);
    } catch (err) {
      setUserOverrides([]);
      setError(
        err instanceof Error
          ? err.message
          : 'Failed to load user overrides (restart backend if recently updated)',
      );
    } finally {
      setLoadingOverrides(false);
    }
  }, []);

  useEffect(() => {
    void loadOverridesForUser(selectedUserId);
  }, [selectedUserId, loadOverridesForUser]);

  const ruleMap = useMemo(() => {
    const map = new Map<string, NotificationPolicyRule>();
    for (const r of rules) {
      map.set(`${r.eventType}:${r.roleCode.toUpperCase()}`, r);
    }
    return map;
  }, [rules]);

  const emailSettingMap = useMemo(() => {
    const map = new Map<NotificationEventType, EmailEventSetting>();
    for (const s of emailSettings) {
      map.set(s.eventType, s);
    }
    return map;
  }, [emailSettings]);

  const handleRuleUpsert = async (
    eventType: NotificationEventType,
    roleCode: string,
    nextEnabled: boolean,
    nextPriority: NotificationPriority,
  ): Promise<void> => {
    const key = `${eventType}:${roleCode}`;
    setSavingRuleKey(key);
    setError(null);
    setMessage(null);
    try {
      await notificationAdminApi.updateRule({
        eventType,
        roleCode,
        enabled: nextEnabled,
        priority: nextPriority,
      });
      const updatedList = await notificationAdminApi.listRules();
      setRules(updatedList ?? []);
      setMessage(
        `${EVENT_META[eventType].label} → ${roleCode}: ${nextEnabled ? `ON (${nextPriority})` : 'OFF'}.`,
      );
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to update rule');
    } finally {
      setSavingRuleKey(null);
    }
  };

  const handleSetOverride = async (
    eventType: NotificationEventType,
    enabled: boolean,
  ): Promise<void> => {
    if (!selectedUserId) return;
    setSavingOverrideEvent(eventType);
    setError(null);
    setMessage(null);
    try {
      await notificationAdminApi.setUserOverride(selectedUserId, { eventType, enabled });
      await loadOverridesForUser(selectedUserId);
      setMessage(`Set override for ${eventType}: ${enabled ? 'ENABLED' : 'MUTED'}.`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to save user override');
    } finally {
      setSavingOverrideEvent(null);
    }
  };

  const handleClearOverride = async (eventType: NotificationEventType): Promise<void> => {
    if (!selectedUserId) return;
    setSavingOverrideEvent(eventType);
    setError(null);
    setMessage(null);
    try {
      await notificationAdminApi.clearUserOverride(selectedUserId, eventType);
      await loadOverridesForUser(selectedUserId);
      setMessage(`Cleared override for ${eventType} (back to role default).`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to clear user override');
    } finally {
      setSavingOverrideEvent(null);
    }
  };

  const handleEmailSettingToggle = async (
    eventType: NotificationEventType,
    nextEnabled: boolean,
  ): Promise<void> => {
    setSavingEmailEvent(eventType);
    setError(null);
    setMessage(null);
    try {
      await notificationAdminApi.updateEmailSetting(eventType, nextEnabled);
      setEmailSettings((prev) =>
        prev.map((s) =>
          s.eventType === eventType
            ? { ...s, enabled: nextEnabled, updatedAt: new Date().toISOString() }
            : s,
        ),
      );
      setMessage(`Email for ${eventType} ${nextEnabled ? 'enabled' : 'disabled'}.`);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to update email setting');
    } finally {
      setSavingEmailEvent(null);
    }
  };

  const handleOutboxFilterChange = async (nextStatus: EmailOutboxStatus | ''): Promise<void> => {
    setOutboxStatusFilter(nextStatus);
    setError(null);
    try {
      await loadOutbox(0, nextStatus);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load email outbox');
    }
  };

  const handleOutboxPageChange = async (nextPage: number): Promise<void> => {
    setError(null);
    try {
      await loadOutbox(nextPage, outboxStatusFilter);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load email outbox');
    }
  };

  const handleConfirmRetry = async (): Promise<void> => {
    if (!retryTarget) return;
    if (!retryReason.trim()) {
      setError('Retry reason is required.');
      return;
    }
    if (retryTarget.status === 'AMBIGUOUS' && !confirmAmbiguous) {
      setError('Please confirm retrying an AMBIGUOUS email row.');
      return;
    }
    setRetrying(true);
    setError(null);
    setMessage(null);
    try {
      await notificationAdminApi.retryEmailOutbox(
        retryTarget.id,
        retryTarget.status === 'AMBIGUOUS'
          ? { reason: retryReason.trim(), confirmAmbiguous: true }
          : { reason: retryReason.trim() },
      );
      setMessage(`Queued retry for ${retryTarget.toEmail}.`);
      setRetryTarget(null);
      setRetryReason('');
      setConfirmAmbiguous(false);
      await loadOutbox(outboxPage, outboxStatusFilter);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to retry outbox row');
    } finally {
      setRetrying(false);
    }
  };

  const handleTestEmail = async (): Promise<void> => {
    setTestingEmail(true);
    setError(null);
    setMessage(null);
    try {
      const res = await notificationAdminApi.sendTestEmail();
      setMessage(
        `Test email result: ${res.outcome}${res.errorMessage ? ` (${res.errorMessage})` : ''}.`,
      );
      await loadOutbox(0, outboxStatusFilter);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Test email failed');
    } finally {
      setTestingEmail(false);
    }
  };

  const filteredEvents = useMemo(() => {
    const q = eventSearch.trim().toLowerCase();
    if (!q) return ALL_NOTIFICATION_EVENT_TYPES;
    return ALL_NOTIFICATION_EVENT_TYPES.filter((evt) => {
      const meta = EVENT_META[evt];
      return (
        evt.toLowerCase().includes(q) ||
        meta.label.toLowerCase().includes(q) ||
        meta.description.toLowerCase().includes(q)
      );
    });
  }, [eventSearch]);

  const activeRuleCount = useMemo(
    () => rules.filter((r) => r.enabled).length,
    [rules],
  );

  const filteredUsers = useMemo(() => {
    const q = userSearch.trim().toLowerCase();
    if (!q) return users;
    return users.filter(
      (u) =>
        u.name.toLowerCase().includes(q) ||
        u.employeeId.toLowerCase().includes(q) ||
        u.login.toLowerCase().includes(q) ||
        u.role.toLowerCase().includes(q),
    );
  }, [users, userSearch]);

  const overrideMap = useMemo(() => {
    const m = new Map<NotificationEventType, UserNotificationOverride>();
    for (const o of userOverrides) {
      m.set(o.eventType, o);
    }
    return m;
  }, [userOverrides]);

  const selectedUser = users.find((u) => u.id === selectedUserId) ?? null;

  return (
    <div className="p-6 space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">
            Notification Policy &amp; Email Admin
          </h1>
          <p className="text-sm text-slate-500">
            Customize who gets notified, at what priority, per-user overrides, email toggles, and
            outbox retries.
          </p>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => void loadAll()}
            disabled={loading}
            className="px-3 py-2 rounded border border-slate-300 bg-white text-slate-700 text-sm hover:bg-slate-50 disabled:opacity-50"
          >
            Refresh
          </button>
          <button
            type="button"
            onClick={() => void handleTestEmail()}
            disabled={testingEmail}
            className="px-4 py-2 rounded bg-indigo-600 text-white text-sm hover:bg-indigo-700 disabled:opacity-50"
          >
            {testingEmail ? 'Sending...' : 'Send Test Email'}
          </button>
        </div>
      </div>

      {/* Live email mode status banner */}
      {emailStatus ? (
        <div
          className={
            emailStatus.mode === 'LIVE'
              ? 'p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-900 text-sm flex flex-wrap items-center justify-between gap-2'
              : emailStatus.mode === 'FAKE'
                ? 'p-3 rounded bg-amber-50 border border-amber-200 text-amber-900 text-sm flex flex-wrap items-center justify-between gap-2'
                : 'p-3 rounded bg-slate-100 border border-slate-300 text-slate-800 text-sm flex flex-wrap items-center justify-between gap-2'
          }
        >
          <span>
            Email delivery mode: <strong>{emailStatus.mode}</strong>
            {emailStatus.mode === 'LIVE' && !emailStatus.fromConfigured
              ? ' (warning: sender address not configured)'
              : emailStatus.mode === 'FAKE'
                ? ' (simulated locally; no SMTP messages sent)'
                : emailStatus.mode === 'DISABLED'
                  ? ' (outbox enqueue paused until EMAIL_SEND_MODE is enabled)'
                  : ' (SMTP active)'}
          </span>
          <span className="text-xs font-mono opacity-80">
            Batch: {emailStatus.batchSize} · Retention: {emailStatus.retentionDays}d
          </span>
        </div>
      ) : null}

      {warnings.length > 0 && (
        <div className="p-3 rounded bg-amber-50 border border-amber-200 text-amber-900 text-xs space-y-1">
          {warnings.map((w) => (
            <div key={w}>• {w}</div>
          ))}
        </div>
      )}

      {error && (
        <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm flex items-center justify-between">
          <span>{error}</span>
          <button
            type="button"
            onClick={() => setError(null)}
            className="text-xs font-semibold underline ml-4"
          >
            Dismiss
          </button>
        </div>
      )}
      {message && (
        <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm flex items-center justify-between">
          <span>{message}</span>
          <button
            type="button"
            onClick={() => setMessage(null)}
            className="text-xs font-semibold underline ml-4"
          >
            Dismiss
          </button>
        </div>
      )}

      {/* 1. Full Customizable Event x Role Matrix */}
      <section className="bg-white rounded border border-slate-200 overflow-x-auto">
        <div className="px-4 py-3 border-b bg-slate-50 flex flex-wrap items-center justify-between gap-2">
          <div>
            <div className="font-semibold text-sm">
              Event × Role Notification Matrix ({activeRuleCount} active rules)
            </div>
            <div className="text-xs text-slate-500">
              Toggle any role on or off for any event and set its default priority. Changes apply
              immediately to new notifications.
            </div>
          </div>
          <input
            type="search"
            value={eventSearch}
            onChange={(e) => setEventSearch(e.target.value)}
            placeholder="Filter events..."
            className="px-2.5 py-1 text-xs rounded border border-slate-300 bg-white w-56"
          />
        </div>
        {loading ? (
          <div className="p-4 text-sm text-slate-500">Loading policy matrix...</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-xs">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-2.5 text-left min-w-[240px]">Event</th>
                {roles.map((role) => (
                  <th key={role} className="px-2.5 py-2.5 text-center font-mono whitespace-nowrap">
                    {role}
                  </th>
                ))}
                <th className="px-3 py-2.5 text-center whitespace-nowrap">Email</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {filteredEvents.map((eventType) => {
                const meta = EVENT_META[eventType];
                const emailSetting = emailSettingMap.get(eventType);
                const emailBusy = savingEmailEvent === eventType;

                return (
                  <tr key={eventType} className="hover:bg-slate-50/60">
                    <td className="px-4 py-3 align-top">
                      <div className="font-semibold text-slate-900">{meta.label}</div>
                      <div className="font-mono text-[10px] text-slate-400">{eventType}</div>
                      <div className="text-[11px] text-slate-500 mt-0.5">{meta.description}</div>
                    </td>
                    {roles.map((role) => {
                      const restricted =
                        meta.restrictedRoles && !meta.restrictedRoles.includes(role);
                      const ruleKey = `${eventType}:${role}`;
                      const existing = ruleMap.get(ruleKey);
                      const enabled = existing?.enabled ?? false;
                      const priority: NotificationPriority = existing?.defaultPriority ?? 'NORMAL';
                      const busy = savingRuleKey === ruleKey;

                      if (restricted) {
                        return (
                          <td
                            key={role}
                            className="px-2 py-3 text-center align-middle text-slate-300"
                            title={`Restricted to ${meta.restrictedRoles?.join(' & ')}`}
                          >
                            —
                          </td>
                        );
                      }

                      return (
                        <td key={role} className="px-2 py-3 text-center align-middle">
                          <div className="inline-flex flex-col items-center gap-1">
                            <button
                              type="button"
                              disabled={busy}
                              onClick={() =>
                                void handleRuleUpsert(eventType, role, !enabled, priority)
                              }
                              className={
                                enabled
                                  ? 'px-2.5 py-0.5 rounded font-semibold bg-emerald-100 text-emerald-800 hover:bg-emerald-200 disabled:opacity-50'
                                  : 'px-2.5 py-0.5 rounded font-semibold bg-slate-100 text-slate-500 hover:bg-slate-200 disabled:opacity-50'
                              }
                            >
                              {busy ? '...' : enabled ? 'ON' : 'OFF'}
                            </button>
                            {enabled && (
                              <select
                                value={priority}
                                disabled={busy}
                                aria-label={`Priority for ${eventType} ${role}`}
                                onChange={(e) =>
                                  void handleRuleUpsert(
                                    eventType,
                                    role,
                                    true,
                                    e.target.value as NotificationPriority,
                                  )
                                }
                                className={`px-1 py-0.5 text-[10px] font-semibold rounded border disabled:opacity-50 ${prioritySelectClass(priority)}`}
                              >
                                {ALL_NOTIFICATION_PRIORITIES.map((p) => (
                                  <option key={p} value={p}>
                                    {p}
                                  </option>
                                ))}
                              </select>
                            )}
                          </div>
                        </td>
                      );
                    })}
                    <td className="px-3 py-3 text-center align-middle">
                      {emailSetting ? (
                        <button
                          type="button"
                          disabled={emailBusy}
                          onClick={() =>
                            void handleEmailSettingToggle(eventType, !emailSetting.enabled)
                          }
                          className={
                            emailSetting.enabled
                              ? 'px-2.5 py-0.5 rounded font-semibold bg-indigo-100 text-indigo-800 hover:bg-indigo-200 disabled:opacity-50'
                              : 'px-2.5 py-0.5 rounded font-semibold bg-slate-100 text-slate-500 hover:bg-slate-200 disabled:opacity-50'
                          }
                        >
                          {emailBusy ? '...' : emailSetting.enabled ? 'ON' : 'OFF'}
                        </button>
                      ) : (
                        <span className="text-slate-300">—</span>
                      )}
                    </td>
                  </tr>
                );
              })}
              {filteredEvents.length === 0 && (
                <tr>
                  <td colSpan={roles.length + 2} className="px-4 py-6 text-center text-slate-500">
                    No matching events.
                  </td>
                </tr>
              )}
            </tbody>
          </table>
        )}
      </section>

      {/* 2. Per-User Notification Overrides */}
      <section className="bg-white rounded border border-slate-200 overflow-x-auto">
        <div className="px-4 py-3 border-b bg-slate-50 flex flex-wrap items-center justify-between gap-2">
          <div>
            <div className="font-semibold text-sm">Per-User Notification Overrides</div>
            <div className="text-xs text-slate-500">
              Enable or mute any event for an individual user regardless of their role default.
            </div>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <input
              type="search"
              value={userSearch}
              onChange={(e) => setUserSearch(e.target.value)}
              placeholder="Search users..."
              className="px-2.5 py-1 text-xs rounded border border-slate-300 bg-white w-44"
            />
            <select
              value={selectedUserId}
              onChange={(e) => setSelectedUserId(e.target.value)}
              aria-label="Select user for notification overrides"
              className="px-2.5 py-1 text-xs rounded border border-slate-300 bg-white min-w-[240px]"
            >
              <option value="">Select a user...</option>
              {filteredUsers.map((u) => (
                <option key={u.id} value={u.id}>
                  {u.name} ({u.employeeId} · {u.role})
                </option>
              ))}
            </select>
          </div>
        </div>

        {!selectedUserId ? (
          <div className="p-4 text-sm text-slate-500">
            Select a user above to inspect or edit their per-event notification overrides.
          </div>
        ) : loadingOverrides ? (
          <div className="p-4 text-sm text-slate-500">Loading overrides...</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-4 py-2 text-left">
                  Event ({selectedUser?.name ?? selectedUserId})
                </th>
                <th className="px-4 py-2 text-left">Status</th>
                <th className="px-4 py-2 text-left">Actions</th>
                <th className="px-4 py-2 text-left">Updated</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {ALL_NOTIFICATION_EVENT_TYPES.map((eventType) => {
                const override = overrideMap.get(eventType);
                const busy = savingOverrideEvent === eventType;
                return (
                  <tr key={eventType} className={busy ? 'opacity-60' : ''}>
                    <td className="px-4 py-2">
                      <div className="text-xs font-semibold text-slate-800">
                        {EVENT_META[eventType].label}
                      </div>
                      <div className="font-mono text-[10px] text-slate-400">{eventType}</div>
                    </td>
                    <td className="px-4 py-2 text-xs">
                      {override ? (
                        <span
                          className={
                            override.enabled
                              ? 'px-2 py-0.5 rounded font-semibold bg-emerald-100 text-emerald-800'
                              : 'px-2 py-0.5 rounded font-semibold bg-red-100 text-red-800'
                          }
                        >
                          {override.enabled ? 'OVERRIDE: ENABLED' : 'OVERRIDE: MUTED'}
                        </span>
                      ) : (
                        <span className="text-slate-500">Role default</span>
                      )}
                    </td>
                    <td className="px-4 py-2">
                      <div className="flex items-center gap-1.5">
                        <button
                          type="button"
                          disabled={busy}
                          onClick={() => void handleSetOverride(eventType, true)}
                          className="px-2 py-1 rounded text-xs font-semibold border border-emerald-300 text-emerald-800 bg-emerald-50 hover:bg-emerald-100 disabled:opacity-50"
                        >
                          Enable
                        </button>
                        <button
                          type="button"
                          disabled={busy}
                          onClick={() => void handleSetOverride(eventType, false)}
                          className="px-2 py-1 rounded text-xs font-semibold border border-red-300 text-red-800 bg-red-50 hover:bg-red-100 disabled:opacity-50"
                        >
                          Mute
                        </button>
                        {override && (
                          <button
                            type="button"
                            disabled={busy}
                            onClick={() => void handleClearOverride(eventType)}
                            className="px-2 py-1 rounded text-xs font-semibold border border-slate-300 text-slate-700 bg-white hover:bg-slate-100 disabled:opacity-50"
                          >
                            Reset
                          </button>
                        )}
                      </div>
                    </td>
                    <td className="px-4 py-2 text-xs text-slate-500">
                      {override ? formatDateTime(override.updatedAt) : '—'}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </section>

      {/* 3. Email Outbox & Dead-Letter Retry */}
      <section className="bg-white rounded border border-slate-200 overflow-x-auto">
        <div className="px-4 py-3 border-b bg-slate-50 flex flex-wrap items-center justify-between gap-2">
          <div className="font-semibold text-sm">Email Outbox ({outboxTotal})</div>
          <select
            value={outboxStatusFilter}
            onChange={(e) =>
              void handleOutboxFilterChange(e.target.value as EmailOutboxStatus | '')
            }
            aria-label="Filter email outbox by status"
            className="px-2.5 py-1 text-xs rounded border border-slate-300 bg-white"
          >
            {OUTBOX_STATUS_OPTIONS.map((opt) => (
              <option key={opt.label} value={opt.value}>
                {opt.label}
              </option>
            ))}
          </select>
        </div>
        <table className="min-w-full divide-y divide-slate-200 text-sm">
          <thead className="bg-slate-50">
            <tr>
              <th className="px-4 py-2 text-left">Recipient</th>
              <th className="px-4 py-2 text-left">Subject</th>
              <th className="px-4 py-2 text-left">Status</th>
              <th className="px-4 py-2 text-left">Attempts</th>
              <th className="px-4 py-2 text-left">Last Error</th>
              <th className="px-4 py-2 text-left">Created / Sent</th>
              <th className="px-4 py-2 text-left">Action</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-200">
            {outboxItems.map((o) => {
              const canRetry = o.status === 'DEAD_LETTER' || o.status === 'AMBIGUOUS';
              return (
                <tr key={o.id}>
                  <td className="px-4 py-2 font-mono text-xs">{o.toEmail}</td>
                  <td className="px-4 py-2 text-xs max-w-xs truncate" title={o.subject}>
                    {o.subject}
                  </td>
                  <td className="px-4 py-2">
                    <span
                      className={`px-2 py-0.5 rounded text-xs font-semibold ${outboxBadgeClass(o.status)}`}
                    >
                      {o.status}
                    </span>
                  </td>
                  <td className="px-4 py-2 text-xs font-mono">{o.attempts}</td>
                  <td
                    className="px-4 py-2 text-xs text-red-700 max-w-xs truncate"
                    title={o.lastError ?? undefined}
                  >
                    {o.lastError ?? '—'}
                  </td>
                  <td className="px-4 py-2 text-xs text-slate-500">
                    <div>{formatDateTime(o.createdAt)}</div>
                    {o.sentAt && (
                      <div className="text-emerald-700">Sent: {formatDateTime(o.sentAt)}</div>
                    )}
                  </td>
                  <td className="px-4 py-2">
                    {canRetry ? (
                      <button
                        type="button"
                        onClick={() => {
                          setRetryTarget(o);
                          setRetryReason('');
                          setConfirmAmbiguous(false);
                        }}
                        className="px-2.5 py-1 rounded text-xs font-semibold bg-indigo-600 text-white hover:bg-indigo-700"
                      >
                        Retry
                      </button>
                    ) : (
                      <span className="text-xs text-slate-400">—</span>
                    )}
                  </td>
                </tr>
              );
            })}
            {outboxItems.length === 0 && (
              <tr>
                <td colSpan={7} className="px-4 py-6 text-center text-slate-500">
                  No email outbox rows in this view.
                </td>
              </tr>
            )}
          </tbody>
        </table>
        {outboxTotalPages > 1 && (
          <div className="px-4 py-3 border-t bg-slate-50 flex items-center justify-between text-xs">
            <span className="text-slate-600">
              Page {outboxPage + 1} of {outboxTotalPages}
            </span>
            <div className="flex items-center gap-2">
              <button
                type="button"
                disabled={outboxPage <= 0}
                onClick={() => void handleOutboxPageChange(outboxPage - 1)}
                className="px-2.5 py-1 rounded border border-slate-300 bg-white disabled:opacity-50"
              >
                Previous
              </button>
              <button
                type="button"
                disabled={outboxPage + 1 >= outboxTotalPages}
                onClick={() => void handleOutboxPageChange(outboxPage + 1)}
                className="px-2.5 py-1 rounded border border-slate-300 bg-white disabled:opacity-50"
              >
                Next
              </button>
            </div>
          </div>
        )}
      </section>

      {/* Retry modal */}
      {retryTarget && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4"
          role="dialog"
          aria-modal="true"
          aria-label="Retry email outbox row"
        >
          <div className="bg-white rounded-lg shadow-xl max-w-md w-full p-5 space-y-4">
            <div>
              <h2 className="text-base font-semibold text-slate-900">
                Retry Email ({retryTarget.status})
              </h2>
              <p className="text-xs text-slate-500 mt-1">
                Recipient: <span className="font-mono">{retryTarget.toEmail}</span>
              </p>
            </div>
            <div className="space-y-1">
              <label
                htmlFor="email-retry-reason"
                className="block text-xs font-semibold text-slate-700"
              >
                Reason (required)
              </label>
              <textarea
                id="email-retry-reason"
                rows={3}
                value={retryReason}
                onChange={(e) => setRetryReason(e.target.value)}
                placeholder="e.g. SMTP outage resolved"
                className="w-full px-3 py-2 text-sm rounded border border-slate-300"
              />
            </div>
            {retryTarget.status === 'AMBIGUOUS' && (
              <label className="flex items-start gap-2 text-xs text-amber-900 bg-amber-50 border border-amber-200 rounded p-2.5">
                <input
                  type="checkbox"
                  checked={confirmAmbiguous}
                  onChange={(e) => setConfirmAmbiguous(e.target.checked)}
                  className="mt-0.5"
                />
                <span>
                  I confirm this email may have already been delivered and want to retry anyway
                  (risk of duplicate email).
                </span>
              </label>
            )}
            <div className="flex items-center justify-end gap-2">
              <button
                type="button"
                disabled={retrying}
                onClick={() => setRetryTarget(null)}
                className="px-3 py-1.5 rounded border border-slate-300 text-sm text-slate-700 hover:bg-slate-50"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={retrying}
                onClick={() => void handleConfirmRetry()}
                className="px-3 py-1.5 rounded bg-indigo-600 text-white text-sm hover:bg-indigo-700 disabled:opacity-50"
              >
                {retrying ? 'Retrying...' : 'Confirm Retry'}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
