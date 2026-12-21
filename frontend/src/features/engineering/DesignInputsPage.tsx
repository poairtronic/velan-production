import React, { useCallback, useEffect, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { apiRequest, buildApiUrl, getAccessToken, unwrapList, ApiError, type PageResult } from '@/lib/api/client';
import { engineeringApi, type ProcessTemplateDto } from '@/lib/api/engineering';
import { orderApi } from '@/lib/api/types/order';
import { useAuth } from '@/features/iam/AuthContext';

interface SizeCardSummary {
  id: string;
  scNumber: string;
  poNumber?: string;
  status: string;
  productCount?: number;
}

interface SizeCardProductItem {
  id: string;
  productCode?: string;
  productName: string;
  quantity: number;
  version?: number;
  selectedTemplate?: {
    templateId: string;
    templateCode: string;
    templateName: string;
    stepCount: number;
  } | null;
  processTemplateId?: string | null;
  processTemplateCode?: string | null;
  isStock?: boolean;
  designConfirmed?: boolean;
}

interface ImportPreviewError {
  rowNumber: number;
  productCode?: string;
  column?: string;
  code?: string;
  message: string;
}

interface ImportPreviewProduct {
  productCode: string;
  status: string;
  values: Array<{
    rowNumber: number;
    operationCode: string;
    parameterCode?: string;
    parameterName?: string;
    minValue?: number | string;
    maxValue?: number | string;
    targetValue?: number | string;
  }>;
  errors: ImportPreviewError[];
}

interface ImportPreviewResponse {
  importBatchId: string;
  scopeType: string;
  scopeId: string;
  fileName: string;
  summary: {
    totalRows: number;
    totalProducts: number;
    validProducts: number;
    failedProducts: number;
    totalTargetBindings: number;
  };
  products: ImportPreviewProduct[];
  errors: ImportPreviewError[];
}

interface ImportHistoryItem {
  id: string;
  fileName: string;
  scopeType: string;
  validRows: number;
  errorRows: number;
  status: string;
  createdAt: string;
}
interface DrawingItem {
  id: string;
  scId: string;
  scProductId?: string | null;
  fileName: string;
  contentType: string;
  fileSizeBytes: number;
  version: number;
  isCurrent: boolean;
  createdAt: string;
}

interface SizeCardDetail {
  id: string;
  scNumber: string;
  poNumber?: string;
  status: string;
  products: SizeCardProductItem[];
}

export function DesignInputsPage(): React.JSX.Element {
  const { user } = useAuth();
  const [searchParams, setSearchParams] = useSearchParams();
  const scIdParam = searchParams.get('scId');

  const isAdmin =
    user?.role === 'ADMIN' || Boolean(user?.roles?.includes('ADMIN'));
  const canAccess =
    isAdmin ||
    user?.role === 'PM' ||
    user?.role === 'DESIGNER' ||
    Boolean(user?.roles?.some((r) => r === 'PM' || r === 'DESIGNER'));

  const [scList, setScList] = useState<SizeCardSummary[]>([]);
  const [scSearch, setScSearch] = useState('');
  const [scStatus, setScStatus] = useState('ALL');
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);

  const [selectedSc, setSelectedSc] = useState<SizeCardDetail | null>(null);
  const [draftTemplates, setDraftTemplates] = useState<Record<string, string>>({});
  const [activeTemplates, setActiveTemplates] = useState<ProcessTemplateDto[]>([]);
  const [actionError, setActionError] = useState<string | null>(null);
  const [actionNotice, setActionNotice] = useState<string | null>(null);
  const [busyProductId, setBusyProductId] = useState<string | null>(null);

  // S12 Tolerance Sheet state
  const [tolModalOpen, setTolModalOpen] = useState(false);
  const [tolPreview, setTolPreview] = useState<ImportPreviewResponse | null>(null);
  const [tolUploading, setTolUploading] = useState(false);
  const [tolCommitting, setTolCommitting] = useState(false);
  const [importHistory, setImportHistory] = useState<ImportHistoryItem[]>([]);
  const [drawings, setDrawings] = useState<DrawingItem[]>([]);
  const [drawingModalOpen, setDrawingModalOpen] = useState(false);
  const [drawingProductId, setDrawingProductId] = useState<string | null>(null);
  const [drawingUploading, setDrawingUploading] = useState(false);
  const [activeTab, setActiveTab] = useState<'products' | 'history' | 'drawings'>('products');

  const loadScList = useCallback(async () => {
    setIsLoading(true);
    setError(null);
    try {
      const qs = new URLSearchParams({ size: '100' });
      if (scSearch.trim()) qs.set('q', scSearch.trim());
      if (scStatus !== 'ALL') qs.set('status', scStatus);
      const res = await apiRequest<SizeCardSummary[] | PageResult<SizeCardSummary>>(
        `/api/v1/size-cards?${qs.toString()}`,
      );
      setScList(unwrapList(res));
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Failed to load Size Cards');
    } finally {
      setIsLoading(false);
    }
  }, [scSearch, scStatus]);

  const loadScDetail = useCallback(async (id: string) => {
    setActionError(null);
    try {
      const [detail, tmpls, hist, drws] = await Promise.all([
        apiRequest<SizeCardDetail>(`/api/v1/size-cards/${id}`),
        engineeringApi.processTemplates.list({ active: true }),
        apiRequest<ImportHistoryItem[] | PageResult<ImportHistoryItem>>(
          `/api/v1/dynamic-values/imports?scopeType=SC&scopeId=${id}&size=20`,
        )
          .then(unwrapList)
          .catch(() => []),
        apiRequest<DrawingItem[]>(`/api/v1/size-cards/${id}/drawings`).catch(() => []),
      ]);
      const normalizedDetail: SizeCardDetail = {
        ...detail,
        products: (detail.products ?? []).map((p) => ({
          ...p,
          processTemplateId: p.selectedTemplate?.templateId ?? p.processTemplateId ?? null,
          processTemplateCode: p.selectedTemplate?.templateCode ?? p.processTemplateCode ?? null,
        })),
      };
      setSelectedSc(normalizedDetail);
      setDraftTemplates(
        Object.fromEntries(normalizedDetail.products.map((p) => [p.id, p.processTemplateId ?? ''])),
      );
      setActiveTemplates(tmpls.filter((t) => t.status === 'ACTIVE'));
      setImportHistory(hist);
      setDrawings(drws);
    } catch (err) {
      setActionError(err instanceof ApiError ? err.message : 'Failed to load Size Card details');
    }
  }, []);

  useEffect(() => {
    if (!canAccess) return;
    if (scIdParam) {
      void loadScDetail(scIdParam);
    } else {
      setSelectedSc(null);
      void loadScList();
    }
  }, [canAccess, scIdParam, loadScDetail, loadScList]);

  if (!canAccess) {
    return (
      <main className="flex-1 p-6 max-w-4xl text-xs">
        <div className="p-6 rounded-xl bg-error/10 border border-error/30 text-error font-semibold">
          Access denied. Only Admin, PM, and Designer can access Design Inputs &amp; Tolerance.
        </div>
      </main>
    );
  }

  const handleAuthenticatedDownload = async (path: string, fallbackName: string) => {
    setActionError(null);
    try {
      const token = getAccessToken();
      const res = await fetch(buildApiUrl(path), {
        headers: token ? { Authorization: `Bearer ${token}` } : {},
      });
      if (!res.ok) {
        throw new Error(`Download failed (HTTP ${res.status})`);
      }
      const blob = await res.blob();
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = fallbackName;
      a.click();
      URL.revokeObjectURL(url);
    } catch (err) {
      setActionError(err instanceof Error ? err.message : 'Download failed');
    }
  };

  const handleSaveDraft = async (product: SizeCardProductItem) => {
    const templateId = draftTemplates[product.id] ?? '';
    if (!selectedSc || !templateId) {
      setActionError(
        `Select an active Process Template for ${product.productCode || product.productName} before saving draft.`,
      );
      return;
    }
    setBusyProductId(product.id);
    setActionError(null);
    setActionNotice(null);
    try {
      await orderApi.selectTemplate(selectedSc.id, product.id, templateId, product.version ?? 0);
      await loadScDetail(selectedSc.id);
      setActionNotice(`Saved ${product.productName} as draft. You can continue editing before final submit.`);
    } catch (err) {
      setActionError(err instanceof ApiError ? err.message : 'Failed to save draft template');
    } finally {
      setBusyProductId(null);
    }
  };

  const handleConfirm = async (product: SizeCardProductItem) => {
    if (!selectedSc) return;
    const selectedTpl = draftTemplates[product.id] ?? product.processTemplateId ?? '';
    if (!product.isStock && !selectedTpl) {
      setActionError(
        `Select an active Process Template for ${product.productCode || product.productName} before confirming.`,
      );
      return;
    }
    setBusyProductId(product.id);
    setActionError(null);
    setActionNotice(null);
    try {
      if (selectedTpl && selectedTpl !== (product.processTemplateId ?? '')) {
        await orderApi.selectTemplate(selectedSc.id, product.id, selectedTpl, product.version ?? 0);
      }
      await orderApi.confirmDesign(selectedSc.id, product.id);
      await loadScDetail(selectedSc.id);
      setActionNotice(`${product.productName} marked as Design Completed and locked.`);
    } catch (err) {
      setActionError(err instanceof ApiError ? err.message : 'Failed to confirm design');
    } finally {
      setBusyProductId(null);
    }
  };

  const handleConfirmAll = async () => {
    if (!selectedSc) return;
    const missingTemplate = selectedSc.products.find(
      (p) => !p.isStock && !(draftTemplates[p.id] ?? p.processTemplateId),
    );
    if (missingTemplate) {
      setActionError(
        `Select an active Process Template for ${missingTemplate.productCode || missingTemplate.productName} before confirming.`,
      );
      return;
    }
    const toConfirm = selectedSc.products.filter((p) => !p.designConfirmed);
    if (toConfirm.length === 0) return;

    setBusyProductId('ALL');
    setActionError(null);
    setActionNotice(null);
    try {
      for (const p of toConfirm) {
        const selectedTpl = draftTemplates[p.id] ?? p.processTemplateId ?? '';
        if (selectedTpl && selectedTpl !== (p.processTemplateId ?? '')) {
          await orderApi.selectTemplate(selectedSc.id, p.id, selectedTpl, p.version ?? 0);
        }
        await orderApi.confirmDesign(selectedSc.id, p.id);
      }
      await loadScDetail(selectedSc.id);
      setActionNotice('All products marked as Design Completed and locked.');
    } catch (err) {
      setActionError(err instanceof ApiError ? err.message : 'Failed to confirm Size Card design');
    } finally {
      setBusyProductId(null);
    }
  };

  const handleReopen = async (product: SizeCardProductItem) => {
    if (!selectedSc) return;
    setBusyProductId(product.id);
    setActionError(null);
    try {
      await orderApi.reopenDesign(selectedSc.id, product.id);
      await loadScDetail(selectedSc.id);
    } catch (err) {
      setActionError(err instanceof ApiError ? err.message : 'Failed to reopen design');
    } finally {
      setBusyProductId(null);
    }
  };

  const handleDownloadTemplate = async () => {
    const token = getAccessToken();
    const res = await fetch(buildApiUrl('/api/v1/dynamic-values/import/template'), {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (!res.ok) {
      setActionError('Failed to download tolerance template');
      return;
    }
    const blob = await res.blob();
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `Tolerance_Template_${selectedSc?.scNumber ?? 'SC'}.xlsx`;
    a.click();
    URL.revokeObjectURL(url);
  };

  const handlePreviewUpload = async (file: File) => {
    if (!selectedSc) return;
    setTolUploading(true);
    setActionError(null);
    try {
      const form = new FormData();
      form.append('file', file);
      form.append('scopeType', 'SC');
      form.append('scopeId', selectedSc.id);
      const token = getAccessToken();
      const res = await fetch(buildApiUrl('/api/v1/dynamic-values/import/preview'), {
        method: 'POST',
        headers: token ? { Authorization: `Bearer ${token}` } : {},
        body: form,
      });
      if (!res.ok) throw new Error('Failed to preview tolerance sheet');
      const data = (await res.json()) as ImportPreviewResponse;
      setTolPreview(data);
    } catch (err) {
      setActionError(err instanceof Error ? err.message : 'Preview failed');
    } finally {
      setTolUploading(false);
    }
  };

  const handleCommitImport = async () => {
    if (!tolPreview || !selectedSc) return;
    setTolCommitting(true);
    setActionError(null);
    try {
      await apiRequest('/api/v1/dynamic-values/import/commit', {
        method: 'POST',
        headers: { 'Idempotency-Key': crypto.randomUUID() },
        body: { importBatchId: tolPreview.importBatchId },
      });
      setTolModalOpen(false);
      setTolPreview(null);
      await loadScDetail(selectedSc.id);
    } catch (err) {
      setActionError(err instanceof ApiError ? err.message : 'Commit failed');
    } finally {
      setTolCommitting(false);
    }
  };

  const handleDrawingUpload = async (file: File) => {
    if (!selectedSc) return;
    const ext = file.name.split('.').pop()?.toLowerCase() ?? '';
    if (!['pdf', 'xls', 'xlsx', 'doc', 'docx'].includes(ext)) {
      setActionError('Unsupported file type. Allowed: .pdf, .xls, .xlsx, .doc, .docx');
      return;
    }
    if (file.size > 20 * 1024 * 1024) {
      setActionError('File exceeds 20 MB limit.');
      return;
    }
    setDrawingUploading(true);
    setActionError(null);
    try {
      const form = new FormData();
      form.append('file', file);
      const token = getAccessToken();
      const qs = drawingProductId ? `?scProductId=${drawingProductId}` : '';
      const res = await fetch(buildApiUrl(`/api/v1/size-cards/${selectedSc.id}/drawings${qs}`), {
        method: 'POST',
        headers: token ? { Authorization: `Bearer ${token}` } : {},
        body: form,
      });
      if (!res.ok) {
        const errBody = await res.json().catch(() => null);
        throw new Error(errBody?.message || 'Failed to upload drawing');
      }
      setDrawingModalOpen(false);
      await loadScDetail(selectedSc.id);
    } catch (err) {
      setActionError(err instanceof Error ? err.message : 'Upload failed');
    } finally {
      setDrawingUploading(false);
    }
  };

  const handleReplaceDrawing = async (drawingId: string, file: File) => {
    if (!selectedSc) return;
    setActionError(null);
    try {
      const form = new FormData();
      form.append('file', file);
      const token = getAccessToken();
      const res = await fetch(buildApiUrl(`/api/v1/drawings/${drawingId}/replace`), {
        method: 'POST',
        headers: token ? { Authorization: `Bearer ${token}` } : {},
        body: form,
      });
      if (!res.ok) {
        const errBody = await res.json().catch(() => null);
        throw new Error(errBody?.message || 'Failed to replace drawing');
      }
      await loadScDetail(selectedSc.id);
    } catch (err) {
      setActionError(err instanceof Error ? err.message : 'Replace failed');
    }
  };

  const handleDeleteDrawing = async (drawingId: string) => {
    if (!selectedSc) return;
    setActionError(null);
    try {
      await apiRequest(`/api/v1/drawings/${drawingId}`, {
        method: 'DELETE',
        body: { reason: 'Deleted from Design Inputs' },
      });
      await loadScDetail(selectedSc.id);
    } catch (err) {
      setActionError(err instanceof ApiError ? err.message : 'Delete failed');
    }
  };

  // Level 2: Selected Size Card
  if (selectedSc) {
    const confirmedCount = selectedSc.products.filter((p) => p.designConfirmed || p.isStock).length;
    const totalCount = selectedSc.products.length;

    return (
      <main className="flex-1 p-6 space-y-5 max-w-6xl text-xs">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <button
              type="button"
              onClick={() => setSearchParams({})}
              className="text-secondary font-semibold hover:underline mb-1"
            >
              ← Back to Size Cards
            </button>
            <h1 className="text-2xl font-bold">
              {selectedSc.scNumber}{' '}
              {selectedSc.poNumber && (
                <span className="text-on-surface-variant font-mono text-base">({selectedSc.poNumber})</span>
              )}
            </h1>
            <p className="text-on-surface-variant mt-0.5">
              Design Progress: {confirmedCount} / {totalCount} products ready
            </p>
          </div>
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={() => void handleDownloadTemplate()}
              className="px-3 py-2 rounded-lg bg-surface-container-high font-semibold"
            >
              Download Template
            </button>
            <button
              type="button"
              onClick={() => {
                setTolPreview(null);
                setTolModalOpen(true);
              }}
              className="px-4 py-2 rounded-lg bg-secondary text-on-secondary font-bold"
            >
              Upload Tolerance Sheet
            </button>
            <button
              type="button"
              onClick={() => {
                setDrawingProductId(null);
                setDrawingModalOpen(true);
              }}
              className="px-4 py-2 rounded-lg bg-primary-container text-on-primary font-bold"
            >
              Upload Diagram
            </button>
            <button
              type="button"
              disabled={busyProductId === 'ALL' || confirmedCount === totalCount}
              onClick={() => void handleConfirmAll()}
              className="px-4 py-2 rounded-lg bg-secondary-container text-on-secondary-container font-bold disabled:opacity-40"
            >
              {busyProductId === 'ALL'
                ? 'Submitting...'
                : confirmedCount === totalCount && totalCount > 0
                  ? 'Design Completed'
                  : 'Confirm & Submit All'}
            </button>
          </div>
        </div>

        <div className="flex gap-2 border-b border-outline-variant/40 pb-2">
          <button
            type="button"
            onClick={() => setActiveTab('products')}
            className={`px-4 py-1.5 rounded-lg font-semibold ${
              activeTab === 'products'
                ? 'bg-primary-container text-on-primary'
                : 'bg-surface-container-low text-on-surface-variant'
            }`}
          >
            Products ({selectedSc.products.length})
          </button>
          <button
            type="button"
            onClick={() => setActiveTab('drawings')}
            className={`px-4 py-1.5 rounded-lg font-semibold ${
              activeTab === 'drawings'
                ? 'bg-primary-container text-on-primary'
                : 'bg-surface-container-low text-on-surface-variant'
            }`}
          >
            Drawings ({drawings.length})
          </button>
          <button
            type="button"
            onClick={() => setActiveTab('history')}
            className={`px-4 py-1.5 rounded-lg font-semibold ${
              activeTab === 'history'
                ? 'bg-primary-container text-on-primary'
                : 'bg-surface-container-low text-on-surface-variant'
            }`}
          >
            Import History ({importHistory.length})
          </button>
        </div>

        {actionNotice && (
          <div className="p-3 rounded-xl bg-secondary-container text-on-secondary-container font-semibold">
            {actionNotice}
          </div>
        )}

        {actionError && (
          <div className="p-3 rounded-xl bg-error/10 border border-error/30 text-error font-semibold">
            {actionError}
          </div>
        )}

        {activeTab === 'products' && activeTemplates.length === 0 && (
          <div className="p-3 rounded-xl bg-surface-container-high border border-outline-variant/40 text-on-surface font-semibold">
            No active Process Templates found. Create and activate one in{' '}
            <Link to="/engineering/templates" className="text-secondary underline">
              Process Templates
            </Link>{' '}
            before confirming designs.
          </div>
        )}

        {activeTab === 'drawings' ? (
          <div className="bg-surface-container-lowest rounded-xl border border-outline-variant/40 overflow-hidden">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="bg-surface-container-low text-on-surface-variant border-b border-outline-variant/30">
                  <th className="py-2.5 px-4">File</th>
                  <th className="py-2.5 px-4">Scope</th>
                  <th className="py-2.5 px-4">Version</th>
                  <th className="py-2.5 px-4">Size</th>
                  <th className="py-2.5 px-4 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-outline-variant/20">
                {drawings.length === 0 ? (
                  <tr>
                    <td colSpan={5} className="py-8 text-center text-on-surface-variant">
                      No drawings uploaded yet.
                    </td>
                  </tr>
                ) : (
                  drawings.map((d) => (
                    <tr key={d.id}>
                      <td className="py-3 px-4 font-mono font-semibold">{d.fileName}</td>
                      <td className="py-3 px-4">{d.scProductId ? 'Product' : 'Size Card'}</td>
                      <td className="py-3 px-4 font-mono">v{d.version}</td>
                      <td className="py-3 px-4 font-mono">{(d.fileSizeBytes / 1024).toFixed(1)} KB</td>
                      <td className="py-3 px-4 text-right space-x-2 whitespace-nowrap">
                        <button
                          type="button"
                          onClick={() =>
                            void handleAuthenticatedDownload(`/api/v1/drawings/${d.id}/content`, d.fileName)
                          }
                          className="px-2.5 py-1 rounded bg-surface-container-low font-semibold text-secondary hover:underline"
                        >
                          Download
                        </button>
                        <label className="px-2.5 py-1 rounded bg-surface-container-high font-semibold cursor-pointer">
                          Replace
                          <input
                            type="file"
                            accept=".pdf,.xls,.xlsx,.doc,.docx"
                            className="hidden"
                            onChange={(e) => {
                              const f = e.target.files?.[0];
                              if (f) void handleReplaceDrawing(d.id, f);
                            }}
                          />
                        </label>
                        {user?.role === 'ADMIN' && (
                          <button
                            type="button"
                            onClick={() => void handleDeleteDrawing(d.id)}
                            className="px-2.5 py-1 rounded bg-error/10 text-error font-semibold"
                          >
                            Delete
                          </button>
                        )}
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        ) : activeTab === 'history' ? (
          <div className="bg-surface-container-lowest rounded-xl border border-outline-variant/40 overflow-hidden">
            <table className="w-full text-left border-collapse">
              <thead>
                <tr className="bg-surface-container-low text-on-surface-variant border-b border-outline-variant/30">
                  <th className="py-2.5 px-4">File</th>
                  <th className="py-2.5 px-4">Valid</th>
                  <th className="py-2.5 px-4">Errors</th>
                  <th className="py-2.5 px-4">Status</th>
                  <th className="py-2.5 px-4 text-right">Errors CSV</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-outline-variant/20">
                {importHistory.length === 0 ? (
                  <tr>
                    <td colSpan={5} className="py-8 text-center text-on-surface-variant">
                      No tolerance imports yet.
                    </td>
                  </tr>
                ) : (
                  importHistory.map((h) => (
                    <tr key={h.id}>
                      <td className="py-3 px-4 font-mono font-semibold">{h.fileName}</td>
                      <td className="py-3 px-4 font-mono">{h.validRows}</td>
                      <td className="py-3 px-4 font-mono text-error">{h.errorRows}</td>
                      <td className="py-3 px-4">{h.status}</td>
                      <td className="py-3 px-4 text-right">
                        {h.errorRows > 0 ? (
                          <button
                            type="button"
                            onClick={() =>
                              void handleAuthenticatedDownload(
                                `/api/v1/dynamic-values/imports/${h.id}/errors.csv`,
                                `import-errors-${h.id}.csv`,
                              )
                            }
                            className="text-secondary font-semibold hover:underline"
                          >
                            Export CSV
                          </button>
                        ) : (
                          '—'
                        )}
                      </td>
                    </tr>
                  ))
                )}
              </tbody>
            </table>
          </div>
        ) : (
        <div className="bg-surface-container-lowest rounded-xl border border-outline-variant/40 overflow-hidden">
          <table className="w-full text-left border-collapse">
            <thead>
              <tr className="bg-surface-container-low text-on-surface-variant border-b border-outline-variant/30">
                <th className="py-2.5 px-4">Product Code</th>
                <th className="py-2.5 px-4">Name</th>
                <th className="py-2.5 px-4">Qty</th>
                <th className="py-2.5 px-4">Process Template</th>
                <th className="py-2.5 px-4">Stock</th>
                <th className="py-2.5 px-4">Design Status</th>
                <th className="py-2.5 px-4 text-right">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-outline-variant/20">
              {selectedSc.products.map((p) => (
                <tr key={p.id}>
                  <td className="py-3 px-4 font-mono font-bold text-secondary">{p.productCode}</td>
                  <td className="py-3 px-4 font-semibold">{p.productName}</td>
                  <td className="py-3 px-4 font-mono">{p.quantity}</td>
                  <td className="py-3 px-4">
                    <select
                      disabled={Boolean(p.isStock) || Boolean(p.designConfirmed) || busyProductId === p.id}
                      value={draftTemplates[p.id] ?? p.processTemplateId ?? ''}
                      onChange={(e) =>
                        setDraftTemplates((prev) => ({ ...prev, [p.id]: e.target.value }))
                      }
                      className="px-2.5 py-1.5 rounded-lg bg-surface-container-low border border-outline-variant/50 disabled:opacity-50"
                    >
                      <option value="">Choose active template...</option>
                      {activeTemplates.map((t) => (
                        <option key={t.id} value={t.id}>
                          {t.code} — {t.name}
                        </option>
                      ))}
                    </select>
                  </td>
                  <td className="py-3 px-4">
                    <button
                      type="button"
                      disabled={true}
                      title="Stock toggle is currently disabled"
                      className={`px-2.5 py-1 rounded-full font-semibold opacity-50 cursor-not-allowed ${
                        p.isStock
                          ? 'bg-secondary-container text-on-secondary-container'
                          : 'bg-surface-container text-on-surface-variant'
                      }`}
                    >
                      {p.isStock ? 'Stock' : 'Custom'}
                    </button>
                  </td>
                  <td className="py-3 px-4">
                    <span
                      className={`px-2 py-0.5 rounded-full font-semibold ${
                        p.designConfirmed || p.isStock
                          ? 'bg-secondary-container text-on-secondary-container'
                          : p.processTemplateId
                            ? 'bg-surface-container-high text-on-surface'
                            : 'bg-surface-container text-on-surface-variant'
                      }`}
                    >
                      {p.isStock
                        ? 'Stock'
                        : p.designConfirmed
                          ? 'Design Completed'
                          : p.processTemplateId
                            ? 'Draft'
                            : 'Pending'}
                    </span>
                  </td>
                  <td className="py-3 px-4 text-right whitespace-nowrap space-x-2">
                    {p.designConfirmed ? (
                      isAdmin ? (
                        <button
                          type="button"
                          disabled={busyProductId === p.id}
                          onClick={() => void handleReopen(p)}
                          title="Admin override: reopen locked design"
                          className="px-3 py-1 rounded bg-surface-container-high font-semibold disabled:opacity-40"
                        >
                          Reopen
                        </button>
                      ) : (
                        <span className="text-on-surface-variant font-semibold">Locked</span>
                      )
                    ) : (
                      <>
                        <button
                          type="button"
                          disabled={busyProductId === p.id || !(draftTemplates[p.id] ?? '')}
                          onClick={() => void handleSaveDraft(p)}
                          className="px-3 py-1 rounded bg-surface-container-high font-semibold disabled:opacity-40"
                        >
                          Save as Draft
                        </button>
                        <button
                          type="button"
                          disabled={busyProductId === p.id || !(draftTemplates[p.id] ?? p.processTemplateId ?? '')}
                          onClick={() => void handleConfirm(p)}
                          className="px-3 py-1 rounded bg-primary-container text-on-primary font-bold disabled:opacity-40"
                        >
                          Confirm &amp; Submit
                        </button>
                      </>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        )}

        {tolModalOpen && (
          <div className="fixed inset-0 z-50 flex items-center justify-center bg-primary/30 backdrop-blur-[1px] p-4">
            <div className="w-full max-w-3xl bg-surface-container-lowest rounded-2xl border border-outline-variant/40 shadow-2xl p-6 space-y-4 text-xs">
              <div className="flex items-center justify-between">
                <h3 className="text-base font-bold">Upload Tolerance Sheet (.xlsx)</h3>
                <button
                  type="button"
                  onClick={() => setTolModalOpen(false)}
                  className="p-1.5 rounded-lg hover:bg-surface-container-high"
                >
                  <span className="material-symbols-outlined text-[18px]">close</span>
                </button>
              </div>
              <input
                type="file"
                accept=".xlsx"
                disabled={tolUploading}
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  if (file) void handlePreviewUpload(file);
                }}
                className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
              />
              {tolUploading && <div className="text-on-surface-variant">Parsing .xlsx...</div>}
              {tolPreview && (
                <div className="space-y-3">
                  <div className="flex items-center justify-between font-semibold">
                    <span>
                      Total Rows: {tolPreview.summary.totalRows} • Valid Products:{' '}
                      {tolPreview.summary.validProducts} • Failed Products:{' '}
                      {tolPreview.summary.failedProducts}
                    </span>
                    {tolPreview.errors.length > 0 && (
                      <button
                        type="button"
                        onClick={() =>
                          void handleAuthenticatedDownload(
                            `/api/v1/dynamic-values/imports/${tolPreview.importBatchId}/errors.csv`,
                            `import-errors-${tolPreview.importBatchId}.csv`,
                          )
                        }
                        className="text-error hover:underline"
                      >
                        Export Errors (CSV)
                      </button>
                    )}
                  </div>
                  <div className="max-h-60 overflow-y-auto border border-outline-variant/40 rounded-xl">
                    <table className="w-full text-left border-collapse">
                      <thead>
                        <tr className="bg-surface-container-low text-on-surface-variant border-b border-outline-variant/30">
                          <th className="py-2 px-3">Row</th>
                          <th className="py-2 px-3">Product</th>
                          <th className="py-2 px-3">Operation</th>
                          <th className="py-2 px-3">Min / Max / Target</th>
                          <th className="py-2 px-3">Status</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-outline-variant/20">
                        {tolPreview.products.flatMap((prod) => [
                          ...prod.values.map((v) => (
                            <tr key={`v-${prod.productCode}-${v.rowNumber}`}>
                              <td className="py-2 px-3 font-mono">{v.rowNumber}</td>
                              <td className="py-2 px-3 font-mono">{prod.productCode}</td>
                              <td className="py-2 px-3 font-mono">{v.operationCode}</td>
                              <td className="py-2 px-3 font-mono">
                                {v.minValue} / {v.maxValue} / {v.targetValue}
                              </td>
                              <td className="py-2 px-3">
                                <span className="text-secondary font-semibold">Valid</span>
                              </td>
                            </tr>
                          )),
                          ...prod.errors.map((e, idx) => (
                            <tr key={`e-${prod.productCode}-${e.rowNumber}-${idx}`} className="bg-error/10">
                              <td className="py-2 px-3 font-mono">{e.rowNumber}</td>
                              <td className="py-2 px-3 font-mono">{e.productCode ?? prod.productCode}</td>
                              <td className="py-2 px-3 font-mono">{e.column ?? '—'}</td>
                              <td className="py-2 px-3 font-mono">—</td>
                              <td className="py-2 px-3">
                                <span className="text-error font-semibold">{e.message}</span>
                              </td>
                            </tr>
                          )),
                        ])}
                      </tbody>
                    </table>
                  </div>
                </div>
              )}
              <div className="flex justify-end gap-2">
                <button
                  type="button"
                  onClick={() => setTolModalOpen(false)}
                  className="px-4 py-2 rounded-lg bg-surface-container-high font-semibold"
                >
                  Cancel
                </button>
                <button
                  type="button"
                  disabled={!tolPreview || tolPreview.summary.validProducts === 0 || tolCommitting}
                  onClick={() => void handleCommitImport()}
                  className="px-4 py-2 rounded-lg bg-secondary text-on-secondary font-bold disabled:opacity-50"
                >
                  {tolCommitting ? 'Committing...' : 'Commit Valid Rows'}
                </button>
              </div>
            </div>
          </div>
        )}
        {drawingModalOpen && (
          <div className="fixed inset-0 z-50 flex items-center justify-center bg-primary/30 backdrop-blur-[1px] p-4">
            <div className="w-full max-w-md bg-surface-container-lowest rounded-2xl border border-outline-variant/40 shadow-2xl p-6 space-y-4 text-xs">
              <div className="flex items-center justify-between">
                <h3 className="text-base font-bold">
                  {drawingProductId ? 'Upload Product Drawing' : 'Upload SC Diagram'}
                </h3>
                <button
                  type="button"
                  onClick={() => setDrawingModalOpen(false)}
                  className="p-1.5 rounded-lg hover:bg-surface-container-high"
                >
                  <span className="material-symbols-outlined text-[18px]">close</span>
                </button>
              </div>
              <p className="text-on-surface-variant">
                Allowed: .pdf, .xls, .xlsx, .doc, .docx (max 20 MB, up to 20 per product).
              </p>
              <input
                type="file"
                accept=".pdf,.xls,.xlsx,.doc,.docx"
                disabled={drawingUploading}
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  if (file) void handleDrawingUpload(file);
                }}
                className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50"
              />
              {drawingUploading && <div className="text-on-surface-variant">Uploading...</div>}
            </div>
          </div>
        )}
      </main>
    );
  }

  // Level 1: SC List
  return (
    <main className="flex-1 p-6 space-y-5 max-w-6xl text-xs">
      <div>
        <div className="text-[11px] font-semibold uppercase tracking-wider text-secondary">
          Engineering &amp; Design
        </div>
        <h1 className="text-2xl font-bold mt-0.5">Design Inputs &amp; Tolerance</h1>
        <p className="text-on-surface-variant mt-0.5">
          Select a Size Card to assign process templates, import tolerances, and upload drawings.
        </p>
      </div>

      <div className="flex flex-wrap items-center gap-3 bg-surface-container-lowest p-3 rounded-xl border border-outline-variant/40">
        <input
          type="text"
          value={scSearch}
          onChange={(e) => setScSearch(e.target.value)}
          placeholder="Search by SC or PO number..."
          className="flex-1 min-w-[220px] px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/40"
        />
        <select
          value={scStatus}
          onChange={(e) => setScStatus(e.target.value)}
          className="px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/40"
        >
          <option value="ALL">All Statuses</option>
          <option value="DRAFT_INTAKE">Draft Intake</option>
          <option value="ACTIVE">Active</option>
          <option value="CANCELLED">Cancelled</option>
        </select>
      </div>

      {error && (
        <div className="p-3 rounded-xl bg-error/10 border border-error/30 text-error font-semibold">
          {error}
        </div>
      )}

      <div className="bg-surface-container-lowest rounded-xl border border-outline-variant/40 overflow-hidden">
        <table className="w-full text-left border-collapse">
          <thead>
            <tr className="bg-surface-container-low text-on-surface-variant border-b border-outline-variant/30">
              <th className="py-2.5 px-4">SC Number</th>
              <th className="py-2.5 px-4">PO Number</th>
              <th className="py-2.5 px-4">Status</th>
              <th className="py-2.5 px-4 text-right">Action</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-outline-variant/20">
            {isLoading ? (
              <tr>
                <td colSpan={4} className="py-8 text-center text-on-surface-variant">
                  Loading...
                </td>
              </tr>
            ) : scList.length === 0 ? (
              <tr>
                <td colSpan={4} className="py-8 text-center text-on-surface-variant">
                  No Size Cards found.
                </td>
              </tr>
            ) : (
              scList.map((sc) => (
                <tr key={sc.id} className="hover:bg-surface-container-low/50">
                  <td className="py-3 px-4 font-mono font-bold text-secondary">{sc.scNumber}</td>
                  <td className="py-3 px-4 font-mono">{sc.poNumber ?? '—'}</td>
                  <td className="py-3 px-4">
                    <span className="px-2 py-0.5 rounded-full bg-surface-container font-semibold">
                      {sc.status}
                    </span>
                  </td>
                  <td className="py-3 px-4 text-right">
                    <button
                      type="button"
                      onClick={() => setSearchParams({ scId: sc.id })}
                      className="px-3 py-1 rounded bg-primary-container text-on-primary font-bold"
                    >
                      Configure
                    </button>
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>
    </main>
  );
}
