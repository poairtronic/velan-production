export type EmailDeliveryFrequency = 'INSTANT' | 'DAILY_DIGEST' | 'OFF';

export interface EmailPreferenceCategory {
  id: string;
  title: string;
  description: string;
  items: {
    key: string;
    label: string;
    description: string;
    defaultEnabled: boolean;
  }[];
}

export interface UserEmailPreferences {
  frequency: EmailDeliveryFrequency;
  enabledKeys: Record<string, boolean>;
  updatedAt: string | null;
}

export const EMAIL_PREFERENCE_CATEGORIES: readonly EmailPreferenceCategory[] = [
  {
    id: 'orders',
    title: 'Orders & Size Cards',
    description: 'Size card intake, releases, and raw material readiness alerts.',
    items: [
      {
        key: 'sc_released',
        label: 'Size Card Released',
        description: 'When a size card moves from intake to active production.',
        defaultEnabled: true,
      },
      {
        key: 'sc_delivered',
        label: 'Size Card Delivered',
        description: 'When a size card completes delivery lifecycle.',
        defaultEnabled: true,
      },
      {
        key: 'rm_status_change',
        label: 'Raw Material Status Updates',
        description: 'Material shortage, receipt, or manual issue changes.',
        defaultEnabled: false,
      },
    ],
  },
  {
    id: 'shop_floor',
    title: 'Shop Floor & Priorities',
    description: 'Daily priority assignments and scheduling changes.',
    items: [
      {
        key: 'daily_priority_assigned',
        label: 'Daily Priority Assigned',
        description: 'When work is assigned to you or your section.',
        defaultEnabled: true,
      },
      {
        key: 'schedule_changes',
        label: 'Schedule & Route Changes',
        description: 'Operation bypasses, resequencing, or reopen events.',
        defaultEnabled: false,
      },
    ],
  },
  {
    id: 'quality',
    title: 'Quality & QC',
    description: 'Inspection findings, out-of-tolerance flags, and rework.',
    items: [
      {
        key: 'qc_pending_disposition',
        label: 'QC Pending Disposition',
        description: 'Failed QC items awaiting PM disposition.',
        defaultEnabled: true,
      },
      {
        key: 'qc_oot_alert',
        label: 'Out-of-Tolerance Alert',
        description: 'Operator notified when QC flags a measurement.',
        defaultEnabled: true,
      },
      {
        key: 'replacement_release',
        label: 'Replacement Awaiting Release',
        description: 'Replacement piece queued for manual release.',
        defaultEnabled: false,
      },
    ],
  },
  {
    id: 'vendor',
    title: 'Vendor & Delivery Challans',
    description: 'Outward DC tracking, return receipts, and overdue items.',
    items: [
      {
        key: 'vendor_dc_attention',
        label: 'Vendor DC Attention Required',
        description: 'Overdue DCs, mismatches, or return exceptions.',
        defaultEnabled: true,
      },
      {
        key: 'ecr_delivery_failed',
        label: 'ECR Delivery Failure',
        description: 'Failed ECR synchronization or dispatch alerts.',
        defaultEnabled: true,
      },
    ],
  },
  {
    id: 'system',
    title: 'System & Account',
    description: 'Account security and administrative digest summaries.',
    items: [
      {
        key: 'security_alerts',
        label: 'Account Security Alerts',
        description: 'Role updates, lockouts, and password reset notices.',
        defaultEnabled: true,
      },
      {
        key: 'morning_report',
        label: '9:00 AM Summary Report',
        description: 'Automated morning production snapshot digest.',
        defaultEnabled: false,
      },
    ],
  },
];

const STORAGE_PREFIX = 'velan.emailPrefs.';

export function buildDefaultEmailPreferences(): UserEmailPreferences {
  const enabledKeys: Record<string, boolean> = {};
  for (const cat of EMAIL_PREFERENCE_CATEGORIES) {
    for (const item of cat.items) {
      enabledKeys[item.key] = item.defaultEnabled;
    }
  }
  return {
    frequency: 'DAILY_DIGEST',
    enabledKeys,
    updatedAt: null,
  };
}

// TODO: Replace with GET /api/v1/users/{userId}/email-preferences once email backend is wired.
export function getEmailPreferences(userId: string): UserEmailPreferences {
  const defaults = buildDefaultEmailPreferences();
  try {
    const raw = window.localStorage.getItem(`${STORAGE_PREFIX}${userId}`);
    if (!raw) return defaults;
    const parsed = JSON.parse(raw) as Partial<UserEmailPreferences>;
    return {
      frequency: parsed.frequency ?? defaults.frequency,
      enabledKeys: { ...defaults.enabledKeys, ...(parsed.enabledKeys ?? {}) },
      updatedAt: parsed.updatedAt ?? null,
    };
  } catch {
    return defaults;
  }
}

// TODO: Replace with PUT /api/v1/users/{userId}/email-preferences once email backend is wired.
export function saveEmailPreferences(
  userId: string,
  prefs: Omit<UserEmailPreferences, 'updatedAt'>,
): UserEmailPreferences {
  const saved: UserEmailPreferences = {
    frequency: prefs.frequency,
    enabledKeys: { ...prefs.enabledKeys },
    updatedAt: new Date().toISOString(),
  };
  try {
    window.localStorage.setItem(`${STORAGE_PREFIX}${userId}`, JSON.stringify(saved));
  } catch {
    // Ignore storage quota errors in preview mode.
  }
  return saved;
}
