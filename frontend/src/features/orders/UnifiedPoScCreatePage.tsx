import React, { useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { apiRequest, ApiError, NetworkError } from '@/lib/api/client';
import { orderApi } from '@/lib/api/types/order';

import { useAuth } from '@/features/iam/AuthContext';

interface SubProductRow {
  id: string;
  partName: string;
  qtyPerUnit: number;
  isSet: boolean;
  rmReceived: boolean;
}

interface SizeCardDraft {
  id: string;
  scNumber: string;
  mainProductName: string;
  targetQty: number;
  mainRmReceived: boolean;
  rows: SubProductRow[];
}

function createEmptyRow(): SubProductRow {
  return { id: crypto.randomUUID(), partName: '', qtyPerUnit: 1, isSet: false, rmReceived: false };
}

function createEmptyScDraft(): SizeCardDraft {
  return {
    id: crypto.randomUUID(),
    scNumber: '',
    mainProductName: '',
    targetQty: 1,
    mainRmReceived: false,
    rows: [createEmptyRow()],
  };
}

export function UnifiedPoScCreatePage(): React.JSX.Element {
  const { user } = useAuth();
  const isAdmin = user?.roles?.includes('ADMIN') ?? false;
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const poId = searchParams.get('poId');
  const scIdParam = searchParams.get('scId');
  const [scId, setScId] = useState<string | null>(scIdParam);
  const [cancelModalOpen, setCancelModalOpen] = useState(false);
  const [cancelReason, setCancelReason] = useState('');
  const [cancelError, setCancelError] = useState<string | null>(null);
  const [cancelling, setCancelling] = useState(false);
  const [poNumber, setPoNumber] = useState('');
  const [poDate, setPoDate] = useState(() => new Date().toISOString().slice(0, 10));
  const [customerName, setCustomerName] = useState('');
  const [sizeCards, setSizeCards] = useState<SizeCardDraft[]>(() => [createEmptyScDraft()]);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!poId) return;
    apiRequest<{ poNumber?: string; poDate?: string; customerName?: string }>(`/api/v1/purchase-orders/${poId}`)
      .then((po) => {
        if (po.poNumber) setPoNumber(po.poNumber);
        if (po.poDate) setPoDate(po.poDate.slice(0, 10));
        if (po.customerName) setCustomerName(po.customerName);
      })
      .catch(() => {});

    if (!scIdParam) return;
    apiRequest<{ id: string; scNumber?: string; mainProductName?: string; targetQty?: number; products?: Array<{ productName: string; quantity: number }> }>(
      `/api/v1/size-cards/${scIdParam}`,
    )
      .then((detail) => {
        setScId(detail.id);
        const prods = detail.products ?? [];
        const resolvedMain = detail.mainProductName || (prods[0]?.productName ?? '');
        const resolvedQty = detail.targetQty ?? 1;
        setSizeCards([
          {
            id: detail.id,
            scNumber: detail.scNumber ?? '',
            mainProductName: resolvedMain,
            targetQty: resolvedQty,
            mainRmReceived: false,
            rows:
              prods.length > 0
                ? prods.map((p) => ({
                    id: crypto.randomUUID(),
                    partName: p.productName,
                    qtyPerUnit: Math.max(1, Math.round(p.quantity / Math.max(1, resolvedQty))),
                    isSet: false,
                    rmReceived: false,
                  }))
                : [createEmptyRow()],
          },
        ]);
      })
      .catch(() => {});
  }, [poId, scIdParam]);

  const updateScDraft = (scDraftId: string, patch: Partial<SizeCardDraft>): void => {
    setSizeCards((prev) => prev.map((sc) => (sc.id === scDraftId ? { ...sc, ...patch } : sc)));
  };

  const addScDraft = (): void => {
    setSizeCards((prev) => [...prev, createEmptyScDraft()]);
  };

  const removeScDraft = (scDraftId: string): void => {
    if (sizeCards.length <= 1) return;
    setSizeCards((prev) => prev.filter((sc) => sc.id !== scDraftId));
  };

  const addRow = (scDraftId: string): void => {
    setSizeCards((prev) =>
      prev.map((sc) => {
        if (sc.id !== scDraftId || sc.rows.length >= 16) return sc;
        return { ...sc, rows: [...sc.rows, createEmptyRow()] };
      }),
    );
  };

  const removeRow = (scDraftId: string, rowId: string): void => {
    setSizeCards((prev) =>
      prev.map((sc) => {
        if (sc.id !== scDraftId || sc.rows.length <= 1) return sc;
        if (poId && !window.confirm('The removed product cannot be recovered. Remove this product?')) {
          return sc;
        }
        return { ...sc, rows: sc.rows.filter((r) => r.id !== rowId) };
      }),
    );
  };

  const updateRow = (scDraftId: string, rowId: string, patch: Partial<SubProductRow>): void => {
    setSizeCards((prev) =>
      prev.map((sc) => {
        if (sc.id !== scDraftId) return sc;
        return {
          ...sc,
          rows: sc.rows.map((r) => (r.id === rowId ? { ...r, ...patch } : r)),
        };
      }),
    );
  };

  const buildScPayload = (sc: SizeCardDraft) => {
    const rmTickedNames = new Set<string>();
    const normName = (s: string) => s.trim().toLowerCase().replace(/\s+/g, ' ');

    const expandedProducts = sc.rows.flatMap((r) => {
      const baseQty = Math.max(1, sc.targetQty) * Math.max(1, r.qtyPerUnit);
      const name = r.partName.trim();
      if (r.isSet) {
        if (r.rmReceived) {
          rmTickedNames.add(normName(`${name} hm`));
          rmTickedNames.add(normName(`${name} lm`));
        }
        return [
          { productName: `${name} hm`, quantity: baseQty, isSetPart: true, setGroup: name, partType: 'hm' },
          { productName: `${name} lm`, quantity: baseQty, isSetPart: true, setGroup: name, partType: 'lm' },
        ];
      }
      if (r.rmReceived) {
        rmTickedNames.add(normName(name));
      }
      return [{ productName: name, quantity: baseQty, isSetPart: false }];
    });

    const mainTrimmed = sc.mainProductName.trim();

    return {
      scNumber: sc.scNumber.trim(),
      mainProductName: mainTrimmed,
      targetQty: sc.targetQty,
      confirmCreateNew: true,
      products: expandedProducts,
      rmTickedNames,
    };
  };

  const markTickedRmIssued = async (createdScId: string, rmTickedNames: Set<string>): Promise<void> => {
    if (rmTickedNames.size === 0) return;
    const normName = (s: string) => s.trim().toLowerCase().replace(/\s+/g, ' ');
    const detail = await apiRequest<{ products?: Array<{ id: string; productName: string }> }>(
      `/api/v1/size-cards/${createdScId}`,
    );
    for (const prod of detail.products ?? []) {
      if (rmTickedNames.has(normName(prod.productName))) {
        await orderApi.markMaterialIssued(createdScId, prod.id, 'RM received at manual intake');
      }
    }
  };

  const handleSubmit = async (e: React.FormEvent): Promise<void> => {
    e.preventDefault();
    setError(null);

    const norm = (s: string) => s.trim().toLowerCase().replace(/\s+/g, '');
    for (const sc of sizeCards) {
      const seen = new Set<string>();
      for (const row of sc.rows) {
        const subNorm = norm(row.partName);
        if (!subNorm) continue;
        if (seen.has(subNorm)) {
          setError(
            `Duplicate item "${row.partName.trim()}" in SC "${sc.scNumber || '(unsaved)'}".`,
          );
          return;
        }
        seen.add(subNorm);
      }
    }

    setSubmitting(true);
    try {
      if (poId && scId) {
        const sc = sizeCards[0];
        if (!sc) return;
        const payload = buildScPayload(sc);
        await apiRequest(`/api/v1/size-cards/${scId}`, {
          method: 'PUT',
          body: {
            poId,
            scNumber: payload.scNumber,
            mainProductName: payload.mainProductName,
            targetQty: payload.targetQty,
            confirmCreateNew: true,
            products: payload.products,
          },
        });
        await markTickedRmIssued(scId, payload.rmTickedNames);
        navigate('/orders/purchase-orders');
      } else if (poId) {
        const sc = sizeCards[0];
        if (!sc) return;
        const payload = buildScPayload(sc);
        const created = await orderApi.createSizeCard({
          poId,
          scNumber: payload.scNumber,
          mainProductName: payload.mainProductName,
          targetQty: payload.targetQty,
          confirmCreateNew: true,
          products: payload.products,
        });
        await markTickedRmIssued(created.id, payload.rmTickedNames);
        navigate('/orders/purchase-orders');
      } else {
        const payloads = sizeCards.map(buildScPayload);
        const poRes = await orderApi.createPurchaseOrderWithSizeCards({
          poNumber: poNumber.trim(),
          sizeCards: payloads.map((p) => ({
            scNumber: p.scNumber,
            confirmCreateNew: true,
            products: p.products,
          })),
        });
        const createdScs = poRes.sizeCards ?? [];
        for (let i = 0; i < createdScs.length; i++) {
          const createdSc = createdScs[i];
          const p = payloads[i];
          if (createdSc && p) {
            await markTickedRmIssued(createdSc.id, p.rmTickedNames);
          }
        }
        navigate('/orders/size-cards');
      }
    } catch (err) {
      if (err instanceof NetworkError) {
        setError('Cannot reach the server');
      } else {
        setError(err instanceof ApiError ? err.message : 'Failed to create PO & Size Card');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <form onSubmit={handleSubmit} className="w-full p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <p className="text-[11px] font-bold uppercase tracking-wider text-primary">
            Manual PO &amp; Size Card Intake
          </p>
          <h1 className="text-2xl font-bold text-on-surface">Create PO &amp; Size Card</h1>
        </div>
        <div className="flex items-center gap-2">
          {isAdmin && scId && (
            <button
              type="button"
              onClick={() => {
                setCancelReason('');
                setCancelError(null);
                setCancelModalOpen(true);
              }}
              className="px-4 py-2 rounded-lg bg-error-container text-on-error-container font-semibold text-sm"
            >
              Cancel Size Card
            </button>
          )}
          <button
            type="submit"
            disabled={submitting}
            className="px-4 py-2 rounded-lg bg-primary-container text-on-primary font-semibold text-sm disabled:opacity-60"
          >
            {submitting ? 'Saving...' : 'Save Size Card'}
          </button>
        </div>
      </div>

      {error && (
        <div className="p-3 rounded-lg bg-error-container text-on-error-container text-xs font-medium">{error}</div>
      )}

      <div className="bg-surface-container-lowest rounded-xl border border-outline-variant/40 p-5 grid grid-cols-1 md:grid-cols-3 gap-4">
        <div>
          <label className="block text-xs font-semibold mb-1">PO Number *</label>
          <input
            className="w-full h-10 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-sm"
            value={poNumber}
            onChange={(e) => setPoNumber(e.target.value)}
            placeholder="e.g. PO-2026-0412"
            required
          />
        </div>
        <div>
          <label className="block text-xs font-semibold mb-1">Date *</label>
          <input
            type="date"
            className="w-full h-10 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-sm"
            value={poDate}
            onChange={(e) => setPoDate(e.target.value)}
            required
          />
        </div>
        <div>
          <label className="block text-xs font-semibold mb-1">Customer Name</label>
          <input
            className="w-full h-10 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-sm"
            value={customerName}
            onChange={(e) => setCustomerName(e.target.value)}
            placeholder="Optional"
          />
        </div>
      </div>

      <div className="space-y-4">
        {!poId && (
          <div className="flex items-center justify-between">
            <h2 className="text-xs font-bold uppercase tracking-wider text-on-surface-variant">
              Size Cards ({sizeCards.length})
            </h2>
            <button
              type="button"
              onClick={addScDraft}
              className="px-3 py-1.5 rounded-lg bg-secondary-container text-on-secondary-container text-xs font-semibold"
            >
              + Add Another SC
            </button>
          </div>
        )}

        {sizeCards.map((sc, scIdx) => (
          <div
            key={sc.id}
            className="bg-surface-container-lowest rounded-xl border border-outline-variant/40 p-5 space-y-4"
          >
            {!poId && sizeCards.length > 1 && (
              <div className="flex items-center justify-between border-b border-outline-variant/30 pb-2">
                <span className="text-xs font-bold uppercase tracking-wider text-primary">
                  Size Card #{scIdx + 1}
                </span>
                <button
                  type="button"
                  onClick={() => removeScDraft(sc.id)}
                  className="text-xs text-error font-semibold hover:underline"
                >
                  Remove SC
                </button>
              </div>
            )}

            <div className="grid grid-cols-1 md:grid-cols-4 gap-4 items-end">
              <div>
                <label className="block text-xs font-semibold mb-1">SC Number *</label>
                <input
                  className="w-full h-10 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-sm"
                  value={sc.scNumber}
                  onChange={(e) => updateScDraft(sc.id, { scNumber: e.target.value })}
                  placeholder="e.g. SC-234"
                  required
                />
              </div>
              <div>
                <label className="block text-xs font-semibold mb-1">Main Product Name *</label>
                <input
                  className="w-full h-10 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-sm"
                  value={sc.mainProductName}
                  onChange={(e) => updateScDraft(sc.id, { mainProductName: e.target.value })}
                  placeholder="e.g. apg 14.5 +/- 0.9"
                  required
                />
              </div>
              <div>
                <label className="block text-xs font-semibold mb-1">Target Qty *</label>
                <input
                  type="number"
                  min={1}
                  className="w-full h-10 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-sm"
                  value={sc.targetQty}
                  onChange={(e) =>
                    updateScDraft(sc.id, { targetQty: Math.max(1, Number(e.target.value) || 1) })
                  }
                  required
                />
              </div>
              <div className="flex items-center gap-2 h-10">
                <input
                  id={`main-rm-${sc.id}`}
                  type="checkbox"
                  checked={sc.mainRmReceived}
                  onChange={(e) => updateScDraft(sc.id, { mainRmReceived: e.target.checked })}
                />
                <label htmlFor={`main-rm-${sc.id}`} className="text-xs font-semibold cursor-pointer">
                  RM received (Main Product)
                </label>
              </div>
            </div>

            <div className="space-y-2">
              <div className="flex items-center justify-between">
                <h2 className="text-xs font-bold uppercase tracking-wider text-on-surface-variant">
                  Sub-Product Lines ({sc.rows.length} / 16)
                </h2>
                <button
                  type="button"
                  onClick={() => addRow(sc.id)}
                  className="px-3 py-1.5 rounded-lg bg-secondary-container text-on-secondary-container text-xs font-semibold"
                >
                  + Add Sub-Product
                </button>
              </div>

              {sc.rows.map((row) => {
                const perPart = Math.max(1, sc.targetQty) * Math.max(1, row.qtyPerUnit);
                const total = row.isSet ? perPart * 2 : perPart;
                return (
                  <div
                    key={row.id}
                    className="grid grid-cols-1 md:grid-cols-12 gap-3 items-center p-3 rounded-lg bg-surface-container-low border border-outline-variant/30"
                  >
                    <div className="md:col-span-4">
                      <label className="block text-[11px] font-semibold mb-1">Sub-Product Name *</label>
                      <input
                        className="w-full h-9 px-2.5 rounded bg-surface-container-lowest border border-outline-variant/50 text-sm"
                        value={row.partName}
                        onChange={(e) => updateRow(sc.id, row.id, { partName: e.target.value })}
                        placeholder="e.g. srg 14.5 +/- 0.9"
                        required
                      />
                    </div>
                    <div className="md:col-span-2">
                      <label className="block text-[11px] font-semibold mb-1">Qty / Unit *</label>
                      <input
                        type="number"
                        min={1}
                        className="w-full h-9 px-2.5 rounded bg-surface-container-lowest border border-outline-variant/50 text-sm"
                        value={row.qtyPerUnit}
                        onChange={(e) =>
                          updateRow(sc.id, row.id, { qtyPerUnit: Math.max(1, Number(e.target.value) || 1) })
                        }
                        required
                      />
                    </div>
                    <div className="md:col-span-2 flex items-center gap-2 pt-4">
                      <input
                        id={`set-${row.id}`}
                        type="checkbox"
                        checked={row.isSet}
                        onChange={(e) => updateRow(sc.id, row.id, { isSet: e.target.checked })}
                      />
                      <label htmlFor={`set-${row.id}`} className="text-xs font-semibold cursor-pointer">
                        Set (x2 hm/lm)
                      </label>
                    </div>
                    <div className="md:col-span-2 flex items-center gap-2 pt-4">
                      <input
                        id={`rm-${row.id}`}
                        type="checkbox"
                        checked={row.rmReceived}
                        onChange={(e) => updateRow(sc.id, row.id, { rmReceived: e.target.checked })}
                      />
                      <label htmlFor={`rm-${row.id}`} className="text-xs font-semibold cursor-pointer">
                        RM received
                      </label>
                    </div>
                    <div className="md:col-span-1 pt-3 text-xs">
                      <div className="font-bold text-primary">{total} NOS</div>
                    </div>
                    <div className="md:col-span-1 pt-3 text-right">
                      <button
                        type="button"
                        onClick={() => removeRow(sc.id, row.id)}
                        className="text-xs text-error font-semibold hover:underline"
                      >
                        Remove
                      </button>
                    </div>
                  </div>
                );
              })}
            </div>
          </div>
        ))}
      </div>

      {cancelModalOpen && scId && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/30 backdrop-blur-[1px] p-4">
          <div className="w-full max-w-md bg-surface-container-lowest rounded-2xl border border-outline-variant/40 shadow-2xl p-6 space-y-4">
            <h3 className="text-base font-bold text-on-surface">Cancel Size Card {sizeCards[0]?.scNumber ?? ''}</h3>
            <p className="text-xs text-on-surface-variant">
              Please provide a cancellation reason (more than 10 characters).
            </p>
            <textarea
              rows={3}
              value={cancelReason}
              onChange={(e) => setCancelReason(e.target.value)}
              placeholder="Enter reason for cancelling this Size Card..."
              className="w-full px-3 py-2 rounded-lg bg-surface-container-low border border-outline-variant/50 text-xs"
            />
            {cancelError && (
              <div className="p-2.5 rounded-lg bg-error-container text-on-error-container text-xs">{cancelError}</div>
            )}
            <div className="flex justify-end gap-2">
              <button
                type="button"
                onClick={() => setCancelModalOpen(false)}
                className="px-4 py-2 rounded-lg bg-surface-container-high text-xs font-semibold"
              >
                Close
              </button>
              <button
                type="button"
                disabled={cancelling}
                onClick={async () => {
                  const trimmed = cancelReason.trim();
                  if (trimmed.length <= 10) {
                    setCancelError('Cancellation reason must be more than 10 characters.');
                    return;
                  }
                  setCancelling(true);
                  setCancelError(null);
                  try {
                    await orderApi.cancelSizeCard(scId, trimmed);
                    setCancelModalOpen(false);
                    navigate('/orders/size-cards');
                  } catch (err) {
                    setCancelError(err instanceof ApiError ? err.message : 'Failed to cancel Size Card');
                  } finally {
                    setCancelling(false);
                  }
                }}
                className="px-4 py-2 rounded-lg bg-error text-on-error text-xs font-bold disabled:opacity-50"
              >
                {cancelling ? 'Cancelling...' : 'Confirm Cancel SC'}
              </button>
            </div>
          </div>
        </div>
      )}
    </form>
  );
}
