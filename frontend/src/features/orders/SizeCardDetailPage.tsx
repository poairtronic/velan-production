import React, { useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { apiRequest, ApiError, NetworkError } from '@/lib/api/client';
import { orderApi } from '@/lib/api/types/order';
import { engineeringApi, type ProcessTemplateDto } from '@/lib/api/types/engineering';

interface ScProductRow {
  id: string;
  productName: string;
  quantity: number;
  templateId?: string | null;
  materialIssued?: boolean;
}

interface ScDetailDto {
  id: string;
  scNumber: string;
  status: string;
  products?: ScProductRow[];
  scProducts?: ScProductRow[];
  lines?: ScProductRow[];
}

export function SizeCardDetailPage(): React.JSX.Element {
  const [searchParams] = useSearchParams();
  const scId = searchParams.get('scId') ?? '';
  const [sc, setSc] = useState<ScDetailDto | null>(null);
  const [templates, setTemplates] = useState<ProcessTemplateDto[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const load = async (): Promise<void> => {
    if (!scId) {
      setError('Missing scId query parameter');
      setLoading(false);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      const [scRes, tplRes] = await Promise.all([
        apiRequest<ScDetailDto>(`/api/v1/size-cards/${scId}`),
        engineeringApi.listTemplates(0, 50),
      ]);
      setSc(scRes);
      setTemplates(tplRes.items ?? []);
    } catch (err) {
      if (err instanceof NetworkError) setError('Cannot reach the server');
      else setError(err instanceof ApiError ? err.message : 'Failed to load Size Card details');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void load();
  }, [scId]);

  const handleSelectTemplate = async (scProductId: string, templateId: string): Promise<void> => {
    if (!templateId) return;
    setNotice(null);
    try {
      await orderApi.selectTemplate(scId, scProductId, templateId);
      setNotice('Template assigned.');
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to assign template');
    }
  };

  const handleMaterialIssued = async (scProductId: string): Promise<void> => {
    setNotice(null);
    try {
      await orderApi.markMaterialIssued(scId, scProductId);
      setNotice('Material marked as issued.');
      await load();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to mark material issued');
    }
  };

  return (
    <div className="space-y-5 max-w-6xl">
      <div className="flex items-center justify-between">
        <div>
          <p className="text-[11px] font-bold uppercase tracking-wider text-primary">
            Size Card Details &amp; Design Inputs
          </p>
          <h1 className="text-2xl font-bold text-on-surface">
            {sc ? `${sc.scNumber} (${sc.status})` : 'Size Card Details'}
          </h1>
        </div>
        <div className="flex items-center gap-2">
          <Link
            to={`/engineering/design-inputs?scId=${scId}`}
            className="px-3 py-2 rounded-lg bg-surface-container-high text-xs font-semibold text-on-surface"
          >
            Upload Diagram
          </Link>
          <Link
            to={`/engineering/design-inputs?scId=${scId}`}
            className="px-3 py-2 rounded-lg bg-primary-container text-on-primary text-xs font-semibold"
          >
            Upload Tolerance Sheet
          </Link>
        </div>
      </div>

      {notice && (
        <div className="p-3 rounded-lg bg-secondary-container text-on-secondary-container text-xs font-medium">
          {notice}
        </div>
      )}
      {loading && <div className="text-sm text-on-surface-variant">Loading Size Card...</div>}
      {error && (
        <div className="p-3 rounded-lg bg-error-container text-on-error-container text-xs font-medium">{error}</div>
      )}

      {sc && (() => {
        const productRows = sc.products ?? sc.scProducts ?? sc.lines ?? [];
        return (
          <div className="space-y-3">
            {productRows.length === 0 ? (
              <div className="p-6 rounded-xl border border-outline-variant/40 bg-surface-container-lowest text-sm text-on-surface-variant">
                No products found in this Size Card.
              </div>
            ) : (
              productRows.map((prod) => (
              <div
                key={prod.id}
                className="p-4 rounded-xl border border-outline-variant/40 bg-surface-container-lowest flex flex-col md:flex-row md:items-center justify-between gap-4"
              >
                <div>
                  <div className="font-bold text-sm text-on-surface">{prod.productName}</div>
                  <div className="text-xs text-on-surface-variant">Qty: {prod.quantity} NOS</div>
                </div>
                <div className="flex flex-wrap items-center gap-3">
                  <select
                    aria-label={`Select template for ${prod.productName}`}
                    className="h-9 px-2.5 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs"
                    value={prod.templateId ?? ''}
                    onChange={(e) => void handleSelectTemplate(prod.id, e.target.value)}
                  >
                    <option value="">-- Select Template --</option>
                    {templates.map((t) => (
                      <option key={t.id} value={t.id}>
                        {t.name} ({t.status})
                      </option>
                    ))}
                  </select>
                  <Link
                    to={`/engineering/design-inputs?scId=${scId}&productId=${prod.id}`}
                    className="px-3 py-1.5 rounded-lg bg-surface-container-high text-xs font-semibold text-on-surface"
                  >
                    Upload Diagram (Optional)
                  </Link>
                  <button
                    type="button"
                    onClick={() => void handleMaterialIssued(prod.id)}
                    className="px-3 py-1.5 rounded-lg bg-secondary-container text-on-secondary-container text-xs font-semibold"
                  >
                    {prod.materialIssued ? 'RM Issued' : 'Mark RM Issued'}
                  </button>
                </div>
              </div>
              ))
            )}
          </div>
        );
      })()}
    </div>
  );
}
