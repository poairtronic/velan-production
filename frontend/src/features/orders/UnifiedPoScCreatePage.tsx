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
  const [scNumber, setScNumber] = useState('');
  const [mainProductName, setMainProductName] = useState('');
  const [targetQty, setTargetQty] = useState(1);
  const [rows, setRows] = useState<SubProductRow[]>([
    { id: crypto.randomUUID(), partName: '', qtyPerUnit: 1, isSet: false },
  ]);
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
        if (detail.scNumber) setScNumber(detail.scNumber);
        if (detail.mainProductName) setMainProductName(detail.mainProductName);
        if (detail.targetQty) setTargetQty(detail.targetQty);
        const prods = detail.products ?? [];
        if (!detail.mainProductName && prods.length > 0) {
          setMainProductName(prods[0]?.productName ?? '');
        }
        if (prods.length > 0) {
          setRows(
            prods.map((p) => ({
              id: crypto.randomUUID(),
              partName: p.productName,
              qtyPerUnit: Math.max(1, Math.round(p.quantity / Math.max(1, detail.targetQty ?? 1))),
              isSet: false,
            })),
          );
        }
      })
      .catch(() => {});
  }, [poId, scIdParam]);

  const addRow = (): void => {
    if (rows.length >= 16) return;
    setRows((prev) => [...prev, { id: crypto.randomUUID(), partName: '', qtyPerUnit: 1, isSet: false }]);
  };

  const removeRow = (id: string): void => {
    if (rows.length <= 1) return;
    if (poId && !window.confirm('The removed product cannot be recovered. Remove this product?')) {
      return;
    }
    setRows((prev) => prev.filter((r) => r.id !== id));
  };

  const updateRow = (id: string, patch: Partial<SubProductRow>): void => {
    setRows((prev) => prev.map((r) => (r.id === id ? { ...r, ...patch } : r)));
  };

  const handleSubmit = async (e: React.FormEvent): Promise<void> => {
    e.preventDefault();
    setError(null);
    setSubmitting(true);
    try {
      const expandedProducts = rows.flatMap((r) => {
        const baseQty = Math.max(1, targetQty) * Math.max(1, r.qtyPerUnit);
        const name = r.partName.trim();
        if (r.isSet) {
          return [
            { productName: `${name} hm`, quantity: baseQty, isSetPart: true, setGroup: name, partType: 'hm' },
            { productName: `${name} lm`, quantity: baseQty, isSetPart: true, setGroup: name, partType: 'lm' },
          ];
        }
        return [{ productName: name, quantity: baseQty, isSetPart: false }];
      });
      const normName = (s: string) => s.trim().toLowerCase().replace(/\s+/g, ' ');
      const mainTrimmed = mainProductName.trim();
      if (mainTrimmed && !expandedProducts.some((p) => normName(p.productName) === normName(mainTrimmed))) {
        expandedProducts.unshift({
          productName: mainTrimmed,
          quantity: Math.max(1, targetQty),
          isSetPart: false,
        });
      }

      if (poId && scId) {
        await apiRequest(`/api/v1/size-cards/${scId}`, {
          method: 'PUT',
          body: {
            poId,
            scNumber: scNumber.trim(),
            mainProductName: mainProductName.trim(),
            targetQty,
            confirmCreateNew: true,
            products: expandedProducts,
          },
        });
        navigate('/orders/purchase-orders');
      } else {
        const po = await orderApi.createPurchaseOrder({
          poNumber: poNumber.trim(),
          poDate,
          customerName: customerName.trim() || undefined,
        });

        await orderApi.createSizeCard({
          poId: po.id,
          scNumber: scNumber.trim(),
          mainProductName: mainProductName.trim(),
          targetQty,
          confirmCreateNew: true,
          products: expandedProducts,
        });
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

      <div className="bg-surface-container-lowest rounded-xl border border-outline-variant/40 p-5 space-y-4">
        <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
          <div>
            <label className="block text-xs font-semibold mb-1">SC Number *</label>
            <input
              className="w-full h-10 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-sm"
              value={scNumber}
              onChange={(e) => setScNumber(e.target.value)}
              placeholder="e.g. SC-234"
              required
            />
          </div>
          <div>
            <label className="block text-xs font-semibold mb-1">Main Product Name *</label>
            <input
              className="w-full h-10 px-3 rounded-lg bg-surface-container-low border border-outline-variant/50 text-sm"
              value={mainProductName}
              onChange={(e) => setMainProductName(e.target.value)}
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
              value={targetQty}
              onChange={(e) => setTargetQty(Math.max(1, Number(e.target.value) || 1))}
              required
            />
          </div>
        </div>

        <div className="space-y-2">
          <div className="flex items-center justify-between">
            <h2 className="text-xs font-bold uppercase tracking-wider text-on-surface-variant">
              Sub-Product Lines ({rows.length} / 16)
            </h2>
            <button
              type="button"
              onClick={addRow}
              className="px-3 py-1.5 rounded-lg bg-secondary-container text-on-secondary-container text-xs font-semibold"
            >
              + Add Sub-Product
            </button>
          </div>

          {rows.map((row) => {
            const perPart = Math.max(1, targetQty) * Math.max(1, row.qtyPerUnit);
            const total = row.isSet ? perPart * 2 : perPart;
            return (
              <div
                key={row.id}
                className="grid grid-cols-1 md:grid-cols-12 gap-3 items-center p-3 rounded-lg bg-surface-container-low border border-outline-variant/30"
              >
                <div className="md:col-span-5">
                  <label className="block text-[11px] font-semibold mb-1">Sub-Product Name *</label>
                  <input
                    className="w-full h-9 px-2.5 rounded bg-surface-container-lowest border border-outline-variant/50 text-sm"
                    value={row.partName}
                    onChange={(e) => updateRow(row.id, { partName: e.target.value })}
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
                    onChange={(e) => updateRow(row.id, { qtyPerUnit: Math.max(1, Number(e.target.value) || 1) })}
                    required
                  />
                </div>
                <div className="md:col-span-2 flex items-center gap-2 pt-4">
                  <input
                    id={`set-${row.id}`}
                    type="checkbox"
                    checked={row.isSet}
                    onChange={(e) => updateRow(row.id, { isSet: e.target.checked })}
                  />
                  <label htmlFor={`set-${row.id}`} className="text-xs font-semibold cursor-pointer">
                    Set (x2 hm/lm)
                  </label>
                </div>
                <div className="md:col-span-2 pt-3 text-xs">
                  <div className="font-bold text-primary">Total: {total} NOS</div>
                  {row.isSet && <div className="text-[11px] text-on-surface-variant">{perPart} hm + {perPart} lm</div>}
                </div>
                <div className="md:col-span-1 pt-3 text-right">
                  <button
                    type="button"
                    onClick={() => removeRow(row.id)}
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

      {cancelModalOpen && scId && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/30 backdrop-blur-[1px] p-4">
          <div className="w-full max-w-md bg-surface-container-lowest rounded-2xl border border-outline-variant/40 shadow-2xl p-6 space-y-4">
            <h3 className="text-base font-bold text-on-surface">Cancel Size Card {scNumber}</h3>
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
