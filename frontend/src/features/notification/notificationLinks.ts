export const NOTIFICATION_LINK_TYPES = {
  SIZE_CARD: 'SIZE_CARD',
  PIECE_OPERATION: 'PIECE_OPERATION',
  RECONCILIATION_RUN: 'RECONCILIATION_RUN',
  DAILY_REPORT: 'DAILY_REPORT',
  DAILY_PRIORITY: 'DAILY_PRIORITY',
  VENDOR_DC: 'VENDOR_DC',
  INTEGRATIONS: 'INTEGRATIONS',
} as const;

export type NotificationLinkType =
  (typeof NOTIFICATION_LINK_TYPES)[keyof typeof NOTIFICATION_LINK_TYPES];

export interface NotificationLinkTarget {
  linkType?: string | null;
  linkTargetId?: string | null;
  metadataJson?: string | null;
}

function parseMetadata(metadataJson?: string | null): Record<string, unknown> {
  if (!metadataJson) return {};
  try {
    const parsed: unknown = JSON.parse(metadataJson);
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      return parsed as Record<string, unknown>;
    }
  } catch {
    // Ignore malformed metadata JSON and fall back to base route.
  }
  return {};
}

function stringField(meta: Record<string, unknown>, key: string): string | null {
  const value = meta[key];
  return typeof value === 'string' && value.trim().length > 0 ? value.trim() : null;
}

function withQuery(path: string, params: Record<string, string | null | undefined>): string {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value && value.trim().length > 0) {
      search.set(key, value.trim());
    }
  }
  const qs = search.toString();
  return qs ? `${path}?${qs}` : path;
}

/**
 * Maps backend notification {@code linkType} + {@code linkTargetId} + {@code metadataJson}
 * to an application route. Mirror contract: {@code NotificationLinkType.java}.
 */
export function resolveNotificationRoute(target: NotificationLinkTarget): string | null {
  const linkType = target.linkType?.trim().toUpperCase();
  if (!linkType) return null;

  const meta = parseMetadata(target.metadataJson);
  const targetId = target.linkTargetId?.trim() || null;

  switch (linkType) {
    case NOTIFICATION_LINK_TYPES.SIZE_CARD: {
      const scId = targetId ?? stringField(meta, 'scId');
      return scId
        ? withQuery('/orders/size-cards/details', { scId })
        : '/orders/size-cards';
    }
    case NOTIFICATION_LINK_TYPES.PIECE_OPERATION: {
      const scProductId = stringField(meta, 'scProductId');
      const snapshotStepId = stringField(meta, 'snapshotStepId');
      if (scProductId && snapshotStepId) {
        return withQuery('/quality/qc-queue/operation', { scProductId, snapshotStepId });
      }
      const scId = stringField(meta, 'scId');
      if (scId) {
        return withQuery('/orders/size-cards/details', { scId });
      }
      return '/quality/qc-queue';
    }
    case NOTIFICATION_LINK_TYPES.RECONCILIATION_RUN: {
      const runId = targetId ?? stringField(meta, 'runId');
      return withQuery('/reconciliation', { runId });
    }
    case NOTIFICATION_LINK_TYPES.DAILY_REPORT: {
      const reportDate = stringField(meta, 'reportDate');
      return withQuery('/reports', { reportDate });
    }
    case NOTIFICATION_LINK_TYPES.DAILY_PRIORITY: {
      const entryId = targetId ?? stringField(meta, 'entryId');
      return entryId
        ? withQuery('/execution/my-work/operation', { entryId })
        : '/execution/my-work';
    }
    case NOTIFICATION_LINK_TYPES.VENDOR_DC:
      return '/vendor/dc-tracking';
    case NOTIFICATION_LINK_TYPES.INTEGRATIONS:
      return '/admin/integrations';
    default:
      return null;
  }
}
