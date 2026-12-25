import React, { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { orderApi, type SizeCardDto } from '@/lib/api/types/order';
import { ApiError, NetworkError } from '@/lib/api/client';

type TabKey = 'attention' | 'available' | 'revisions';

export function RmIntakeAttentionPage(): React.JSX.Element {
  const [activeTab, setActiveTab] = useState<TabKey>('attention');
  const [status, setStatus] = useState<{
    intakeEnabled: boolean;
    lastPollSuccessAt?: string | null;
    availableForImportCount?: number;
    importedCount?: number;
    openAttentionCount?: number;
  } | null>(null);

  const [syncedScs, setSyncedScs] = useState<SizeCardDto[]>([]);
  const [attentionItems, setAttentionItems] = useState<Record<string, unknown>[]>([]);
  const [availableItems, setAvailableItems] = useState<Record<string, unknown>[]>([]);
  const [revisionItems, setRevisionItems] = useState<Record<string, unknown>[]>([]);
  const [availableSearch, setAvailableSearch] = useState('');

  const [loading, setLoading] = useState(true);
  const [syncing, setSyncing] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const loadAll = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      const [statusRes, syncedRes, attRes, availRes] = await Promise.all([
        orderApi.rmIntakeStatus().catch(() => null),
        orderApi.listSizeCards({ page: 0, size: 50, source: 'RM' }).catch(() => ({ items: [] })),
        orderApi.rmIntakeAttention(0, 50).catch(() => ({ items: [] })),
        orderApi.rmIntakeAvailable(0, 50, availableSearch).catch(() => ({ items: [] })),
      ]);
      const revRes = { items: [] as Record<string, unknown>[] };
      setStatus(statusRes);
      setSyncedScs(syncedRes.items ?? []);
      setAttentionItems(attRes.items ?? []);
      setAvailableItems(availRes.items ?? []);
      setRevisionItems(revRes.items ?? []);
    } catch (err) {
      if (err instanceof NetworkError) setError('Cannot reach the server');
      else setError(err instanceof ApiError ? err.message : 'Failed to load RM Intake data');
    } finally {
      setLoading(false);
    }
  }, [availableSearch]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const handleSync = async (): Promise<void> => {
    setSyncing(true);
    setNotice(null);
    setError(null);
    try {
      await orderApi.triggerRmSync();
      const availAfterSync = await orderApi.rmIntakeAvailable(0, 100, '').catch(() => ({ items: [] }));
      const toImport = (availAfterSync.items ?? [])
        .map((item) => String(item.rmScId ?? '').trim())
        .filter((id) => id.length > 0);
      let importedNow = 0;
      const failed: string[] = [];
      for (const rmScId of toImport) {
        try {
          await orderApi.importAvailableRmSc(rmScId);
          importedNow++;
        } catch (err) {
          failed.push(err instanceof ApiError ? err.message : rmScId);
        }
      }
      await loadAll();
      if (failed.length > 0) {
        setError(`Synced, imported ${importedNow}/${toImport.length}. Failed: ${failed.slice(0, 3).join('; ')}`);
      } else if (importedNow > 0) {
        setNotice(`RM Requisitions synced and ${importedNow} Size Card(s) auto-imported.`);
      } else {
        setNotice('RM Requisitions synced.');
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'RM sync failed');
    } finally {
      setSyncing(false);
    }
  };

  const handleImport = async (rmScId: string): Promise<void> => {
    setNotice(null);
    setError(null);
    try {
      await orderApi.importAvailableRmSc(rmScId);
      setNotice(`Imported ${rmScId} into Size Cards.`);
      await loadAll();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : `Failed to import ${rmScId}`);
    }
  };

  const handleAttentionAction = async (id: string, action: 'dismiss' | 're-evaluate'): Promise<void> => {
    setNotice(null);
    setError(null);
    try {
      if (action === 'dismiss') await orderApi.dismissAttention(id);
      else await orderApi.reevaluateAttention(id);
      setNotice(`Attention item ${action}d.`);
      await loadAll();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : `Failed to ${action} item`);
    }
  };

  const handleRevisionAction = async (id: string, action: 'acknowledge' | 'dismiss'): Promise<void> => {
    setNotice(null);
    setError(null);
    try {
      if (action === 'acknowledge') await orderApi.acknowledgeRevision(id);
      else await orderApi.dismissRevision(id);
      setNotice(`Revision ${action}d.`);
      await loadAll();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : `Failed to ${action} revision`);
    }
  };

  return (
    <div className="w-full p-6 space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <p className="text-[11px] font-bold uppercase tracking-wider text-primary">
            2. Intake &amp; Orders • RM Integration
          </p>
          <h1 className="text-2xl font-bold text-on-surface">RM Intake &amp; Attention</h1>
        </div>
        <button
          type="button"
          disabled={syncing}
          onClick={() => void handleSync()}
          className="px-4 py-2 rounded-lg bg-primary-container text-on-primary text-xs font-semibold disabled:opacity-50"
        >
          {syncing ? 'Syncing...' : 'Sync RM Requisitions'}
        </button>
      </div>

      {/* Sync Status Bar */}
      {status && (
        <div className="px-4 py-2.5 rounded-xl border border-outline-variant/40 bg-surface-container-low flex flex-wrap items-center justify-between gap-2 text-xs">
          <div className="flex items-center gap-2">
            <span
              className={`px-2 py-0.5 rounded-full font-semibold ${
                status.intakeEnabled
                  ? 'bg-secondary-container text-on-secondary-container'
                  : 'bg-surface-container-high text-on-surface-variant'
              }`}
            >
              RM Intake: {status.intakeEnabled ? 'ENABLED' : 'DISABLED'}
            </span>
            <span className="text-on-surface-variant">
              Last Sync:{' '}
              {status.lastPollSuccessAt ? new Date(status.lastPollSuccessAt).toLocaleString() : 'Never'}
            </span>
          </div>
          <div className="flex items-center gap-3 text-on-surface-variant">
            <span>Imported: <strong className="text-on-surface">{status.importedCount ?? 0}</strong></span>
            <span>Available: <strong className="text-on-surface">{status.availableForImportCount ?? 0}</strong></span>
            <span>Attention: <strong className="text-on-surface">{status.openAttentionCount ?? 0}</strong></span>
          </div>
        </div>
      )}

      {notice && (
        <div className="p-3 rounded-lg bg-secondary-container text-on-secondary-container text-xs font-medium">
          {notice}
        </div>
      )}
      {error && (
        <div className="p-3 rounded-lg bg-error-container text-on-error-container text-xs font-medium">{error}</div>
      )}

      {/* Main List: Synced RM Size Cards */}
      <div className="p-4 rounded-xl border border-outline-variant/40 bg-surface-container-lowest space-y-3">
        <div className="flex items-center justify-between">
          <h2 className="text-sm font-bold text-on-surface">Synced RM Size Cards ({syncedScs.length})</h2>
          <Link to="/orders/size-cards" className="text-xs font-semibold text-primary hover:underline">
            View All Size Cards
          </Link>
        </div>
        {loading ? (
          <div className="text-xs text-on-surface-variant">Loading synced RM Size Cards...</div>
        ) : syncedScs.length === 0 ? (
          <div className="text-xs text-on-surface-variant">No RM Size Cards synced yet.</div>
        ) : (
          <div className="grid grid-cols-1 md:grid-cols-2 gap-2">
            {syncedScs.map((sc) => (
              <div
                key={sc.id}
                className="p-3 rounded-lg border border-outline-variant/30 bg-surface-container-low flex items-center justify-between"
              >
                <div>
                  <span className="font-bold text-sm text-on-surface">{sc.scNumber}</span>
                  <span className="ml-2 px-2 py-0.5 rounded-full text-[10px] font-semibold bg-secondary-container text-on-secondary-container">
                    {sc.status}
                  </span>
                </div>
                <Link
                  to={`/orders/size-cards/details?scId=${sc.id}`}
                  className="px-2.5 py-1 rounded bg-surface-container-high text-xs font-semibold"
                >
                  Open SC
                </Link>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* 3 Exception Tabs */}
      <div className="flex flex-wrap gap-2 border-b border-outline-variant/40 pb-2">
        <button
          type="button"
          onClick={() => setActiveTab('attention')}
          className={`px-4 py-2 rounded-lg text-xs font-semibold ${
            activeTab === 'attention'
              ? 'bg-primary-container text-on-primary'
              : 'bg-surface-container-low text-on-surface-variant'
          }`}
        >
          1. Needs Attention ({attentionItems.length})
        </button>
        <button
          type="button"
          onClick={() => setActiveTab('available')}
          className={`px-4 py-2 rounded-lg text-xs font-semibold ${
            activeTab === 'available'
              ? 'bg-primary-container text-on-primary'
              : 'bg-surface-container-low text-on-surface-variant'
          }`}
        >
          2. Available in RM ({availableItems.length})
        </button>
        <button
          type="button"
          onClick={() => setActiveTab('revisions')}
          className={`px-4 py-2 rounded-lg text-xs font-semibold ${
            activeTab === 'revisions'
              ? 'bg-primary-container text-on-primary'
              : 'bg-surface-container-low text-on-surface-variant'
          }`}
        >
          3. RM Changes After Start ({revisionItems.length})
        </button>
      </div>

      {/* Tab 1: Needs Attention */}
      {activeTab === 'attention' && (
        <div className="space-y-2">
          {attentionItems.length === 0 ? (
            <div className="p-6 rounded-xl border border-outline-variant/40 bg-surface-container-lowest text-xs text-on-surface-variant">
              No items need attention.
            </div>
          ) : (
            attentionItems.map((item) => {
              const id = String(item.id ?? '');
              return (
                <div
                  key={id}
                  className="p-4 rounded-xl border border-outline-variant/40 bg-surface-container-lowest flex flex-wrap items-center justify-between gap-3"
                >
                  <div className="text-xs space-y-0.5">
                    <div className="font-bold text-sm text-on-surface">
                      {String(item.scNumber ?? item.rmScId ?? id)} — {String(item.reasonCode ?? item.reason ?? item.attentionType ?? 'Attention')}
                    </div>
                    {Boolean(item.message) && <div className="text-on-surface-variant">{String(item.message)}</div>}
                  </div>
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => void handleAttentionAction(id, 're-evaluate')}
                      className="px-3 py-1.5 rounded-lg bg-secondary-container text-on-secondary-container text-xs font-semibold"
                    >
                      Re-evaluate
                    </button>
                    <button
                      type="button"
                      onClick={() => void handleAttentionAction(id, 'dismiss')}
                      className="px-3 py-1.5 rounded-lg bg-surface-container-high text-xs font-semibold"
                    >
                      Dismiss
                    </button>
                  </div>
                </div>
              );
            })
          )}
        </div>
      )}

      {/* Tab 2: Available in RM */}
      {activeTab === 'available' && (
        <div className="space-y-3">
          <input
            type="text"
            value={availableSearch}
            onChange={(e) => setAvailableSearch(e.target.value)}
            placeholder="Search available RM Size Cards..."
            className="w-full md:w-80 h-9 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs"
          />
          {availableItems.length === 0 ? (
            <div className="p-6 rounded-xl border border-outline-variant/40 bg-surface-container-lowest text-xs text-on-surface-variant">
              No unimported RM Size Cards available.
            </div>
          ) : (
            availableItems.map((item) => {
              const rmScId = String(item.rmScId ?? item.id ?? '');
              return (
                <div
                  key={rmScId}
                  className="p-4 rounded-xl border border-outline-variant/40 bg-surface-container-lowest flex flex-wrap items-center justify-between gap-3"
                >
                  <div className="text-xs space-y-0.5">
                    <div className="font-bold text-sm text-on-surface">
                      {String(item.scNumber ?? rmScId)} • PO: {String(item.poNumber ?? '—')}
                    </div>
                    <div className="text-on-surface-variant">
                      RM Status: {String(item.rmStatus ?? '—')}
                    </div>
                  </div>
                  <button
                    type="button"
                    onClick={() => void handleImport(rmScId)}
                    className="px-3 py-1.5 rounded-lg bg-primary-container text-on-primary text-xs font-semibold"
                  >
                    Import Now
                  </button>
                </div>
              );
            })
          )}
        </div>
      )}

      {/* Tab 3: RM Changes After Start */}
      {activeTab === 'revisions' && (
        <div className="space-y-2">
          {revisionItems.length === 0 ? (
            <div className="p-6 rounded-xl border border-outline-variant/40 bg-surface-container-lowest text-xs text-on-surface-variant">
              No post-start RM revisions pending review.
            </div>
          ) : (
            revisionItems.map((item) => {
              const id = String(item.id ?? '');
              return (
                <div
                  key={id}
                  className="p-4 rounded-xl border border-outline-variant/40 bg-surface-container-lowest flex flex-wrap items-center justify-between gap-3"
                >
                  <div className="text-xs space-y-0.5">
                    <div className="font-bold text-sm text-on-surface">
                      {String(item.scNumber ?? id)} — {String(item.summary ?? 'Post-start RM revision')}
                    </div>
                  </div>
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => void handleRevisionAction(id, 'acknowledge')}
                      className="px-3 py-1.5 rounded-lg bg-primary-container text-on-primary text-xs font-semibold"
                    >
                      Acknowledge
                    </button>
                    <button
                      type="button"
                      onClick={() => void handleRevisionAction(id, 'dismiss')}
                      className="px-3 py-1.5 rounded-lg bg-surface-container-high text-xs font-semibold"
                    >
                      Dismiss
                    </button>
                  </div>
                </div>
              );
            })
          )}
        </div>
      )}
    </div>
  );
}
