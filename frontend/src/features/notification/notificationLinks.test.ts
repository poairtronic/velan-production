import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import {
  NOTIFICATION_LINK_TYPES,
  resolveNotificationRoute,
} from './notificationLinks.ts';

describe('resolveNotificationRoute', () => {
  it('maps SIZE_CARD to details route with scId query param', () => {
    assert.equal(
      resolveNotificationRoute({
        linkType: NOTIFICATION_LINK_TYPES.SIZE_CARD,
        linkTargetId: 'sc-123',
      }),
      '/orders/size-cards/details?scId=sc-123',
    );
    assert.equal(
      resolveNotificationRoute({
        linkType: 'size_card',
        metadataJson: JSON.stringify({ scId: 'sc-meta' }),
      }),
      '/orders/size-cards/details?scId=sc-meta',
    );
    assert.equal(
      resolveNotificationRoute({ linkType: 'SIZE_CARD' }),
      '/orders/size-cards',
    );
  });

  it('maps PIECE_OPERATION to QC operation when metadata has scProductId & snapshotStepId', () => {
    assert.equal(
      resolveNotificationRoute({
        linkType: NOTIFICATION_LINK_TYPES.PIECE_OPERATION,
        linkTargetId: 'po-1',
        metadataJson: JSON.stringify({
          scId: 'sc-1',
          scProductId: 'scp-1',
          snapshotStepId: 'step-9',
        }),
      }),
      '/quality/qc-queue/operation?scProductId=scp-1&snapshotStepId=step-9',
    );
  });

  it('falls back cleanly for PIECE_OPERATION without full metadata', () => {
    assert.equal(
      resolveNotificationRoute({
        linkType: 'PIECE_OPERATION',
        metadataJson: JSON.stringify({ scId: 'sc-fallback' }),
      }),
      '/orders/size-cards/details?scId=sc-fallback',
    );
    assert.equal(
      resolveNotificationRoute({
        linkType: 'PIECE_OPERATION',
        metadataJson: '{not-valid-json',
      }),
      '/quality/qc-queue',
    );
  });

  it('maps RECONCILIATION_RUN with runId', () => {
    assert.equal(
      resolveNotificationRoute({
        linkType: NOTIFICATION_LINK_TYPES.RECONCILIATION_RUN,
        linkTargetId: 'run-42',
      }),
      '/reconciliation?runId=run-42',
    );
    assert.equal(
      resolveNotificationRoute({ linkType: 'RECONCILIATION_RUN' }),
      '/reconciliation',
    );
  });

  it('maps DAILY_REPORT with reportDate metadata', () => {
    assert.equal(
      resolveNotificationRoute({
        linkType: NOTIFICATION_LINK_TYPES.DAILY_REPORT,
        metadataJson: JSON.stringify({ reportDate: '2026-12-30' }),
      }),
      '/reports?reportDate=2026-12-30',
    );
    assert.equal(
      resolveNotificationRoute({ linkType: 'DAILY_REPORT' }),
      '/reports',
    );
  });

  it('maps DAILY_PRIORITY to my-work operation with entryId fallback', () => {
    assert.equal(
      resolveNotificationRoute({
        linkType: NOTIFICATION_LINK_TYPES.DAILY_PRIORITY,
        linkTargetId: 'entry-7',
      }),
      '/execution/my-work/operation?entryId=entry-7',
    );
    assert.equal(
      resolveNotificationRoute({ linkType: 'DAILY_PRIORITY' }),
      '/execution/my-work',
    );
  });

  it('maps VENDOR_DC, INTEGRATIONS, and returns null for missing or unknown link types', () => {
    assert.equal(
      resolveNotificationRoute({ linkType: NOTIFICATION_LINK_TYPES.VENDOR_DC }),
      '/vendor/dc-tracking',
    );
    assert.equal(
      resolveNotificationRoute({ linkType: NOTIFICATION_LINK_TYPES.INTEGRATIONS }),
      '/admin/integrations',
    );
    assert.equal(resolveNotificationRoute({ linkType: null }), null);
    assert.equal(resolveNotificationRoute({ linkType: 'UNKNOWN_TYPE' }), null);
  });
});
