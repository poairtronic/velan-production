import { Fragment, useEffect, useMemo, useRef, useState } from 'react';
import { executionApi, WaitingQueueGroupItem } from '@/lib/api/types/execution';
import { engineeringApi } from '@/lib/api/types/engineering';
import { apiRequest } from '@/lib/api/client';
import { PageResult } from '@/lib/api/types/common';
import { SearchableSelect, SelectOption } from '@/components/ui/SearchableSelect';
import { useAuth } from '@/features/iam/AuthContext';

function MultiSelectDropdown({
  label,
  options,
  selected,
  onChange,
  searchPlaceholder,
}: {
  label: string;
  options: SelectOption[];
  selected: string[];
  onChange: (next: string[]) => void;
  searchPlaceholder: string;
}) {
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const handleClickOutside = (e: MouseEvent) => {
      if (ref.current && !ref.current.contains(e.target as Node)) {
        setOpen(false);
      }
    };
    document.addEventListener('mousedown', handleClickOutside);
    return () => document.removeEventListener('mousedown', handleClickOutside);
  }, []);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return options;
    return options.filter((o) => o.label.toLowerCase().includes(q));
  }, [options, query]);

  const toggle = (val: string) => {
    onChange(selected.includes(val) ? selected.filter((v) => v !== val) : [...selected, val]);
  };

  const buttonText =
    selected.length === 0 ? label : `${selected.length} selected`;

  return (
    <div ref={ref} className="relative md:col-span-3">
      <button
        type="button"
        onClick={() => setOpen((o) => !o)}
        className="w-full flex items-center justify-between gap-2 border border-slate-300 rounded px-3 py-2 text-sm bg-white text-left hover:bg-slate-50"
      >
        <span className="truncate">{buttonText}</span>
        <span className="text-slate-400 text-xs">{open ? '▲' : '▼'}</span>
      </button>
      {open && (
        <div className="absolute z-30 mt-1 w-full bg-white border border-slate-300 rounded shadow-lg">
          <div className="p-2 border-b border-slate-200 flex items-center gap-2">
            <input
              type="text"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder={searchPlaceholder}
              className="flex-1 border border-slate-300 rounded px-2 py-1 text-xs focus:outline-none focus:ring-1 focus:ring-indigo-500"
            />
            {selected.length > 0 && (
              <button
                type="button"
                onClick={() => onChange([])}
                className="text-xs text-indigo-600 hover:underline shrink-0"
              >
                Clear
              </button>
            )}
          </div>
          <div className="max-h-60 overflow-y-auto p-1">
            {filtered.length === 0 ? (
              <div className="px-2 py-2 text-xs text-slate-400">No matches</div>
            ) : (
              filtered.map((opt) => (
                <label
                  key={opt.value}
                  className="flex items-center gap-2 px-2 py-1.5 text-xs rounded hover:bg-slate-100 cursor-pointer"
                >
                  <input
                    type="checkbox"
                    checked={selected.includes(opt.value)}
                    onChange={() => toggle(opt.value)}
                  />
                  <span className="truncate">{opt.label}</span>
                </label>
              ))
            )}
          </div>
        </div>
      )}
    </div>
  );
}

interface SplitRow {
  id: string;
  type: 'IN_HOUSE' | 'VENDOR';
  quantity: number;
  userId: string;
  date: string;
  vendorId: string;
}

function getTomorrowIso(): string {
  const d = new Date();
  d.setDate(d.getDate() + 1);
  return d.toISOString().slice(0, 10);
}

export function WaitingQueuePage() {
  const { user } = useAuth();
  const canUseExistingDc = Boolean(user?.roles?.includes('ADMIN') || user?.roles?.includes('PM'));
  const [items, setItems] = useState<WaitingQueueGroupItem[]>([]);
  const [selectedKeys, setSelectedKeys] = useState<string[]>([]);
  const [expandedKeys, setExpandedKeys] = useState<string[]>([]);
  const [selectedFamilyIds, setSelectedFamilyIds] = useState<string[]>([]);
  const [selectedOperationIds, setSelectedOperationIds] = useState<string[]>([]);
  const [searchQuery, setSearchQuery] = useState('');
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(0);
  const [totalElements, setTotalElements] = useState(0);

  const [familyOptions, setFamilyOptions] = useState<SelectOption[]>([]);
  const [operationOptions, setOperationOptions] = useState<SelectOption[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  // Split-quantity scheduling popup state
  const [modalOpen, setModalOpen] = useState(false);
  const [allocationsByLine, setAllocationsByLine] = useState<Record<string, SplitRow[]>>({});
  const [eligibleBySectionKey, setEligibleBySectionKey] = useState<Record<string, SelectOption[]>>({});
  const [vendorOptions, setVendorOptions] = useState<SelectOption[]>([]);
  const [vendorRequestEnabled, setVendorRequestEnabled] = useState(false);
  const [rmVendorById, setRmVendorById] = useState<Record<string, { id: string; code: string; name: string }>>({});
  const [assignmentChecks, setAssignmentChecks] = useState<Record<string, {
    blocked: boolean;
    blockReason?: string | null;
    unlinkedDcs: Array<{
      dcId: string | null;
      dcNumber: string;
      dcItemId: string;
      vendorId: string | null;
      vendorName: string | null;
      quantity: number;
      dcStatus: string | null;
      returnedQty: number;
    }>;
  }>>({});
  const [usingDcItemId, setUsingDcItemId] = useState<string | null>(null);
  const [applyAllUserId, setApplyAllUserId] = useState('');
  const [applyAllDate, setApplyAllDate] = useState(getTomorrowIso);
  const [submitting, setSubmitting] = useState(false);
  const [modalError, setModalError] = useState<string | null>(null);

  const loadQueue = async (targetPage = page) => {
    setLoading(true);
    setError(null);
    try {
      const hasActiveFilter =
        searchQuery.trim().length > 0 ||
        selectedFamilyIds.length > 0 ||
        selectedOperationIds.length > 0;
      if (hasActiveFilter) {
        const first = await executionApi.listWaitingQueue({ page: 0, size: 100 });
        let allItems = [...(first.items || [])];
        if (first.totalPages > 1) {
          const rest = await Promise.all(
            Array.from({ length: Math.min(first.totalPages - 1, 19) }, (_, i) =>
              executionApi.listWaitingQueue({ page: i + 1, size: 100 }),
            ),
          );
          for (const r of rest) {
            allItems = allItems.concat(r.items || []);
          }
        }
        setItems(allItems);
        setPage(0);
        setTotalPages(1);
        setTotalElements(first.totalElements);
      } else {
        const data = await executionApi.listWaitingQueue({
          page: targetPage,
          size: 50,
        });
        setItems(data.items || []);
        setPage(data.page);
        setTotalPages(data.totalPages);
        setTotalElements(data.totalElements);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load waiting queue');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadQueue(0);
    void Promise.all([
      apiRequest<PageResult<{ id: string; name: string }>>('/api/v1/operation-families?page=0&size=100')
        .then((res) => setFamilyOptions((res.items || []).map((f) => ({ value: f.id, label: f.name }))))
        .catch(() => {}),
      engineeringApi.listOperations(0, 100)
        .then((res) => setOperationOptions((res.items || []).map((o) => ({ value: o.id, label: o.name }))))
        .catch(() => {}),
    ]);
  }, []);

  const toggleSelect = (groupKey: string) => {
    setSelectedKeys((prev) =>
      prev.includes(groupKey) ? prev.filter((x) => x !== groupKey) : [...prev, groupKey],
    );
  };

  const toggleExpand = (groupKey: string) => {
    setExpandedKeys((prev) =>
      prev.includes(groupKey) ? prev.filter((x) => x !== groupKey) : [...prev, groupKey],
    );
  };

  const filteredItems = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    return items.filter((item) => {
      if (selectedFamilyIds.length > 0 && (!item.operationFamilyId || !selectedFamilyIds.includes(item.operationFamilyId))) {
        return false;
      }
      if (selectedOperationIds.length > 0 && !selectedOperationIds.includes(item.operationId)) {
        return false;
      }
      if (!q) return true;
      return (
        (item.productName || '').toLowerCase().includes(q) ||
        (item.scNumber || '').toLowerCase().includes(q) ||
        (item.poNumber || '').toLowerCase().includes(q)
      );
    });
  }, [items, searchQuery, selectedFamilyIds, selectedOperationIds]);

  const selectedItems = useMemo(
    () => items.filter((item) => selectedKeys.includes(item.groupKey)),
    [items, selectedKeys],
  );

  const selectedTotalQty = useMemo(
    () => selectedItems.reduce((sum, item) => sum + item.quantity, 0),
    [selectedItems],
  );

  const handleClearFilters = () => {
    setSelectedFamilyIds([]);
    setSelectedOperationIds([]);
    setSearchQuery('');
    setSelectedKeys([]);
    void loadQueue(0);
  };

  const openScheduleModal = async () => {
    if (selectedItems.length === 0) return;
    setModalError(null);
    const tomorrow = getTomorrowIso();
    const initial: Record<string, SplitRow[]> = {};
    selectedItems.forEach((item) => {
      initial[item.groupKey] = [
        {
          id: crypto.randomUUID(),
          type: item.operationKind === 'VENDOR' ? 'VENDOR' : 'IN_HOUSE',
          quantity: item.quantity,
          userId: '',
          date: tomorrow,
          vendorId: '',
        },
      ];
    });
    setAllocationsByLine(initial);
    setApplyAllUserId('');
    setApplyAllDate(tomorrow);
    setAssignmentChecks({});
    setModalOpen(true);

    const checkPayload = {
      items: selectedItems.map((i) => ({
        scProductId: i.scProductId,
        snapshotStepId: i.snapshotStepId,
        scNumber: i.scNumber,
        productName: i.productName,
      })),
    };
    const checkPromise = apiRequest<Array<{
      scProductId: string;
      snapshotStepId: string;
      blocked: boolean;
      blockReason?: string | null;
      unlinkedDcs: Array<{
        dcId: string | null;
        dcNumber: string;
        dcItemId: string;
        vendorId: string | null;
        vendorName: string | null;
        quantity: number;
        dcStatus: string | null;
        returnedQty: number;
      }>;
    }>>('/api/v1/vendor-requests/check-assignment', {
      method: 'POST',
      body: checkPayload,
    })
      .then((res) => {
        const map: typeof assignmentChecks = {};
        (res || []).forEach((r) => {
          map[`${r.scProductId}::${r.snapshotStepId}`] = {
            blocked: r.blocked,
            blockReason: r.blockReason ?? null,
            unlinkedDcs: r.unlinkedDcs || [],
          };
        });
        setAssignmentChecks(map);
      })
      .catch(() => {});

    const uniquePairs = Array.from(
      new Map(
        selectedItems.map((i) => [`${i.sectionId}::${i.operationKind}`, { sectionId: i.sectionId, operationKind: i.operationKind }]),
      ).entries(),
    );
    const loaded: Record<string, SelectOption[]> = {};
    await Promise.all([
      checkPromise,
      ...uniquePairs.map(async ([key, pair]) => {
        try {
          const users = await executionApi.listEligibleUsers(pair.sectionId, pair.operationKind);
          loaded[key] = users.map((u) => ({ value: u.id, label: u.name }));
        } catch {
          loaded[key] = [];
        }
      }),
      apiRequest<{ enabled: boolean }>('/api/v1/vendor-requests/config')
        .then(async (cfg) => {
          const rmMode = Boolean(cfg?.enabled);
          setVendorRequestEnabled(rmMode);
          if (rmMode) {
            try {
              const rmVendors = await apiRequest<Array<{ id: string; code: string; name: string; active: boolean }>>('/api/v1/vendor-requests/rm-vendors');
              const activeVendors = (rmVendors || []).filter((v) => v.active !== false);
              const byId: Record<string, { id: string; code: string; name: string }> = {};
              activeVendors.forEach((v) => {
                byId[v.id] = { id: v.id, code: v.code, name: v.name };
              });
              setRmVendorById(byId);
              setVendorOptions(activeVendors.map((v) => ({ value: v.id, label: `${v.name} (${v.code})` })));
            } catch (err) {
              setRmVendorById({});
              setVendorOptions([]);
              setModalError(err instanceof Error ? err.message : 'Failed to load RM vendors');
            }
          } else {
            const res = await apiRequest<{ items?: Array<{ id: string; name: string }>; content?: Array<{ id: string; name: string }> }>('/api/v1/vendors?page=0&size=100');
            const list = Array.isArray(res) ? res : (res.items || res.content || []);
            setVendorOptions(list.map((v) => ({ value: v.id, label: v.name })));
          }
        })
        .catch(() => {
          setVendorRequestEnabled(false);
          apiRequest<{ items?: Array<{ id: string; name: string }>; content?: Array<{ id: string; name: string }> }>('/api/v1/vendors?page=0&size=100')
            .then((res) => {
              const list = Array.isArray(res) ? res : (res.items || res.content || []);
              setVendorOptions(list.map((v) => ({ value: v.id, label: v.name })));
            })
            .catch(() => {});
        }),
    ]);
    setEligibleBySectionKey((prev) => ({ ...prev, ...loaded }));
  };

  const addSplitRow = (groupKey: string) => {
    const tomorrow = getTomorrowIso();
    const targetItem = selectedItems.find((i) => i.groupKey === groupKey);
    setAllocationsByLine((prev) => ({
      ...prev,
      [groupKey]: [
        ...(prev[groupKey] || []),
        {
          id: crypto.randomUUID(),
          type: targetItem?.operationKind === 'VENDOR' ? 'VENDOR' : 'IN_HOUSE',
          quantity: 1,
          userId: '',
          date: tomorrow,
          vendorId: '',
        },
      ],
    }));
  };

  const updateSplitRow = (groupKey: string, rowId: string, patch: Partial<SplitRow>) => {
    setAllocationsByLine((prev) => ({
      ...prev,
      [groupKey]: (prev[groupKey] || []).map((r) => (r.id === rowId ? { ...r, ...patch } : r)),
    }));
  };

  const removeSplitRow = (groupKey: string, rowId: string) => {
    setAllocationsByLine((prev) => ({
      ...prev,
      [groupKey]: (prev[groupKey] || []).filter((r) => r.id !== rowId),
    }));
  };

  const handleApplyToAll = () => {
    setAllocationsByLine((prev) => {
      const next: Record<string, SplitRow[]> = {};
      for (const [key, rows] of Object.entries(prev)) {
        next[key] = rows.map((r) => ({
          ...r,
          ...(applyAllUserId ? { userId: applyAllUserId } : {}),
          ...(applyAllDate ? { date: applyAllDate } : {}),
        }));
      }
      return next;
    });
  };

  const validationError = useMemo(() => {
    if (!modalOpen) return null;
    let totalRows = 0;
    for (const item of selectedItems) {
      const rows = allocationsByLine[item.groupKey] || [];
      if (rows.length === 0) return `Add at least one allocation for ${item.scNumber} / ${item.operationName}.`;
      const check = assignmentChecks[`${item.scProductId}::${item.snapshotStepId}`];
      const hasVendorRow = rows.some((r) => r.type === 'VENDOR');
      if (hasVendorRow && check?.blocked) {
        return `${item.scNumber} / ${item.productName}: ${check.blockReason || 'Product is already out on another DC.'}`;
      }
      let sum = 0;
      for (const r of rows) {
        totalRows++;
        if (!Number.isFinite(r.quantity) || r.quantity < 1) {
          return `Quantity must be >= 1 for ${item.scNumber} / ${item.operationName}.`;
        }
        if (r.type === 'IN_HOUSE') {
          if (!r.userId) {
            return `Select an eligible user for every In-House row in ${item.scNumber} / ${item.operationName}.`;
          }
          if (!r.date) {
            return `Select a date for every In-House row in ${item.scNumber} / ${item.operationName}.`;
          }
        } else if (!r.vendorId) {
          return `Select a vendor for every Vendor row in ${item.scNumber} / ${item.operationName}.`;
        }
        sum += r.quantity;
      }
      if (sum > item.quantity) {
        return `Over-allocated ${item.scNumber} / ${item.operationName}: ${sum} > ${item.quantity}.`;
      }
    }
    if (totalRows === 0) return 'No allocations to schedule.';
    return null;
  }, [modalOpen, selectedItems, allocationsByLine, assignmentChecks]);

  const handleUseExistingDc = async (
    item: WaitingQueueGroupItem,
    dc: { dcNumber: string; dcItemId: string; vendorId: string | null; vendorName: string | null; quantity: number },
  ) => {
    const rows = allocationsByLine[item.groupKey] || [];
    const vendorRow = rows.find((r) => r.type === 'VENDOR') || rows[0];
    const chosenRmVendorId = (vendorRow?.type === 'VENDOR' && vendorRow.vendorId) ? vendorRow.vendorId : (dc.vendorId || '');
    if (!chosenRmVendorId) {
      setModalError('Select a vendor before clicking "Use this DC".');
      return;
    }
    const chosenVendorMeta = rmVendorById[chosenRmVendorId];
    const qty = vendorRow && Number.isFinite(vendorRow.quantity) && vendorRow.quantity >= 1
      ? vendorRow.quantity
      : item.quantity;
    if (dc.quantity > qty) {
      setModalError(`DC ${dc.dcNumber} qty (${dc.quantity}) exceeds selected quantity (${qty}). Increase quantity or split in RM.`);
      return;
    }
    setUsingDcItemId(dc.dcItemId);
    setModalError(null);
    try {
      const res = await apiRequest<{
        dcNumber: string;
        pendingQty: number;
        vendorChanged: boolean;
        vendorChangeNote?: string | null;
      }>('/api/v1/vendor-requests/use-existing-dc', {
        method: 'POST',
        body: {
          scId: item.scId,
          scProductId: item.scProductId,
          snapshotStepId: item.snapshotStepId,
          operationId: item.operationId,
          quantity: qty,
          rmVendorId: chosenRmVendorId,
          rmVendorCode: chosenVendorMeta?.code ?? null,
          rmVendorName: chosenVendorMeta?.name ?? dc.vendorName ?? null,
          dcItemId: dc.dcItemId,
        },
      });
      const extra = res.vendorChanged && res.vendorChangeNote ? ` (${res.vendorChangeNote})` : '';
      const pend = res.pendingQty > 0 ? ` Pending qty: ${res.pendingQty}.` : '';
      setMessage(`Linked ${item.scNumber} / ${item.productName} to existing DC ${res.dcNumber}.${pend}${extra}`);
      setModalOpen(false);
      setSelectedKeys([]);
      await loadQueue(page);
    } catch (err) {
      setModalError(err instanceof Error ? err.message : 'Failed to link existing DC');
    } finally {
      setUsingDcItemId(null);
    }
  };

  const handleConfirmSchedule = async () => {
    if (validationError) {
      setModalError(validationError);
      return;
    }
    setSubmitting(true);
    setModalError(null);
    try {
      const payload = selectedItems.flatMap((item) =>
        (allocationsByLine[item.groupKey] || []).map((r) => ({
          scId: item.scId,
          scProductId: item.scProductId,
          snapshotStepId: item.snapshotStepId,
          operationId: item.operationId,
          type: r.type,
          quantity: r.quantity,
          userId: r.type === 'IN_HOUSE' ? r.userId : null,
          date: r.type === 'IN_HOUSE' ? r.date : null,
          vendorId: r.type === 'VENDOR' && !vendorRequestEnabled ? r.vendorId : null,
          rmVendorId: r.type === 'VENDOR' && vendorRequestEnabled ? r.vendorId : null,
          rmVendorCode: r.type === 'VENDOR' && vendorRequestEnabled ? (rmVendorById[r.vendorId]?.code ?? null) : null,
          rmVendorName: r.type === 'VENDOR' && vendorRequestEnabled ? (rmVendorById[r.vendorId]?.name ?? null) : null,
        })),
      );
      const res = await executionApi.scheduleAllocations(payload);
      const parts = [
        ...res.byUser.map((u) => `${u.userName}: ${u.scheduledCount}`),
        ...res.byVendor.map((v) => `${v.vendorName} (Vendor): ${v.markedCount}`),
      ];
      const remaining = selectedTotalQty - res.totalScheduled;
      const vendorWarn = res.byVendor.length > 0 && !vendorRequestEnabled
        ? ' WARNING: VENDOR_REQUEST_ENABLED is OFF — vendor assignment was saved locally only and NOT sent to RM.'
        : '';
      setMessage(`Allocated ${res.totalScheduled} piece(s) (${parts.join(', ')}). Remaining in selected lines: ${remaining}.${vendorWarn}`);
      setModalOpen(false);
      setSelectedKeys([]);
      await loadQueue(page);
    } catch (err) {
      setModalError(err instanceof Error ? err.message : 'Failed to schedule allocations');
    } finally {
      setSubmitting(false);
    }
  };

  const allApplyUsers = useMemo(() => {
    const map = new Map<string, SelectOption>();
    Object.values(eligibleBySectionKey).flat().forEach((opt) => map.set(opt.value, opt));
    return Array.from(map.values());
  }, [eligibleBySectionKey]);

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Waiting Hall</h1>
          <p className="text-sm text-slate-500">
            Grouped waiting piece operations (SC + Product + Operation Step).
          </p>
        </div>
        <div className="flex items-center gap-3">
          {selectedItems.length > 0 && (
            <span className="text-sm text-slate-600">
              Selected: <strong>{selectedItems.length}</strong> line(s), <strong>{selectedTotalQty}</strong> piece(s)
            </span>
          )}
          <button
            disabled={selectedItems.length === 0}
            onClick={() => void openScheduleModal()}
            className="px-4 py-2 rounded bg-emerald-600 text-white text-sm hover:bg-emerald-500 disabled:opacity-50"
          >
            Schedule ({selectedTotalQty})
          </button>
          <button
            onClick={() => void loadQueue(page)}
            className="px-4 py-2 rounded bg-slate-800 text-white text-sm hover:bg-slate-700"
          >
            Refresh
          </button>
        </div>
      </div>

      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}

      <div className="grid grid-cols-1 md:grid-cols-12 gap-3 bg-white p-4 rounded border border-slate-200 items-center">
        <MultiSelectDropdown
          label="All Operation Families"
          options={familyOptions}
          selected={selectedFamilyIds}
          onChange={setSelectedFamilyIds}
          searchPlaceholder="Search operation family..."
        />
        <MultiSelectDropdown
          label="All Operations"
          options={operationOptions}
          selected={selectedOperationIds}
          onChange={setSelectedOperationIds}
          searchPlaceholder="Search operation..."
        />
        <input
          value={searchQuery}
          onChange={(e) => setSearchQuery(e.target.value)}
          placeholder="Search Product Name, SC No, or PO No..."
          className="md:col-span-4 border border-slate-300 rounded px-3 py-2 text-sm"
        />
        <div className="md:col-span-2 flex gap-2">
          <button
            onClick={() => {
              setSelectedKeys([]);
              void loadQueue(0);
            }}
            className="px-4 py-2 rounded bg-indigo-600 text-white text-sm hover:bg-indigo-500"
          >
            Apply
          </button>
          <button
            onClick={handleClearFilters}
            className="px-4 py-2 rounded border border-slate-300 text-slate-700 text-sm hover:bg-slate-50"
          >
            Clear
          </button>
        </div>
      </div>

      <div className="bg-white rounded border border-slate-200 overflow-x-auto">
        {loading ? (
          <div className="p-6 text-sm text-slate-500">Loading waiting queue...</div>
        ) : items.length === 0 ? (
          <div className="p-6 text-sm text-slate-500">No waiting operations found.</div>
        ) : (
          <table className="min-w-full divide-y divide-slate-200 text-sm">
            <thead className="bg-slate-50">
              <tr>
                <th className="px-3 py-3 text-left">Select</th>
                <th className="px-3 py-3 text-left"></th>
                <th className="px-3 py-3 text-left">SC Number</th>
                <th className="px-3 py-3 text-left">PO Number</th>
                <th className="px-3 py-3 text-left">Product</th>
                <th className="px-3 py-3 text-left">Op Family</th>
                <th className="px-3 py-3 text-left">Steps</th>
                <th className="px-3 py-3 text-left">Last Completed</th>
                <th className="px-3 py-3 text-left">Next Operation</th>
                <th className="px-3 py-3 text-right">Qty</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-200">
              {filteredItems.map((item) => {
                const isExpanded = expandedKeys.includes(item.groupKey);
                return (
                  <Fragment key={item.groupKey}>
                    <tr className="hover:bg-slate-50">
                      <td className="px-3 py-2">
                        <input
                          type="checkbox"
                          checked={selectedKeys.includes(item.groupKey)}
                          onChange={() => toggleSelect(item.groupKey)}
                        />
                      </td>
                      <td className="px-3 py-2">
                        <button
                          type="button"
                          onClick={() => toggleExpand(item.groupKey)}
                          className="text-slate-500 hover:text-slate-900 font-mono"
                        >
                          {isExpanded ? '▾' : '▸'}
                        </button>
                      </td>
                      <td className="px-3 py-2 font-mono">{item.scNumber}</td>
                      <td className="px-3 py-2 font-mono">{item.poNumber || '-'}</td>
                      <td className="px-3 py-2">{item.productName} <span className="text-xs font-semibold text-slate-500">({item.quantity} Qty)</span></td>
                      <td className="px-3 py-2">{item.operationFamilyName || '-'}</td>
                      <td className="px-3 py-2">{item.stepsCompleted} / {item.stepsTotal}</td>
                      <td className="px-3 py-2 text-slate-600">{item.lastCompletedOperation || '-'}</td>
                      <td className="px-3 py-2 font-medium">{item.operationName}</td>
                      <td className="px-3 py-2 text-right font-semibold">{item.quantity}</td>
                    </tr>
                    {isExpanded && (
                      <tr className="bg-slate-50">
                        <td colSpan={10} className="px-6 py-3">
                          <div className="text-xs text-slate-600 mb-1 font-semibold">Piece Serials ({item.pieces.length}):</div>
                          <div className="flex flex-wrap gap-2">
                            {item.pieces.map((p) => (
                              <span
                                key={p.pieceOperationId}
                                className="px-2 py-1 rounded bg-white border border-slate-200 font-mono text-xs"
                              >
                                {p.serialNumber} ({p.status})
                              </span>
                            ))}
                          </div>
                        </td>
                      </tr>
                    )}
                  </Fragment>
                );
              })}
            </tbody>
          </table>
        )}
      </div>

      {totalPages > 1 && (
        <div className="flex items-center justify-between text-sm text-slate-600">
          <span>Total: {totalElements} line(s)</span>
          <div className="flex items-center gap-2">
            <button
              disabled={page <= 0}
              onClick={() => void loadQueue(page - 1)}
              className="px-3 py-1 rounded border disabled:opacity-50"
            >
              Previous
            </button>
            <span>Page {page + 1} of {totalPages}</span>
            <button
              disabled={page + 1 >= totalPages}
              onClick={() => void loadQueue(page + 1)}
              className="px-3 py-1 rounded border disabled:opacity-50"
            >
              Next
            </button>
          </div>
        </div>
      )}

      {modalOpen && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4">
          <div className="bg-white rounded-lg shadow-xl w-full max-w-4xl max-h-[90vh] flex flex-col">
            <div className="px-6 py-4 border-b flex items-center justify-between">
              <h2 className="text-lg font-semibold text-slate-900">Schedule / Route Allocations</h2>
              <button onClick={() => setModalOpen(false)} className="text-slate-400 hover:text-slate-700">✕</button>
            </div>

            <div className="p-6 overflow-y-auto space-y-6">
              {modalError && (
                <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{modalError}</div>
              )}

              <div className="flex flex-wrap items-center gap-3 bg-slate-50 p-3 rounded border">
                <span className="text-xs font-semibold text-slate-700">Apply to all lines:</span>
                <SearchableSelect
                  value={applyAllUserId}
                  onChange={setApplyAllUserId}
                  options={allApplyUsers}
                  placeholder="Select User"
                  className="w-56"
                />
                <input
                  type="date"
                  value={applyAllDate}
                  onChange={(e) => setApplyAllDate(e.target.value)}
                  className="border rounded px-3 py-2 text-sm"
                />
                <button
                  type="button"
                  onClick={handleApplyToAll}
                  className="px-3 py-2 rounded bg-slate-800 text-white text-xs hover:bg-slate-700"
                >
                  Apply to All
                </button>
              </div>

              {selectedItems.map((item) => {
                const rows = allocationsByLine[item.groupKey] || [];
                const allocated = rows.reduce((s, r) => s + (Number.isFinite(r.quantity) ? r.quantity : 0), 0);
                const remaining = item.quantity - allocated;
                const userOpts = eligibleBySectionKey[`${item.sectionId}::${item.operationKind}`] || [];
                const check = assignmentChecks[`${item.scProductId}::${item.snapshotStepId}`];

                return (
                  <div key={item.groupKey} className="border rounded p-4 space-y-3">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <div className="text-sm">
                        <span className="font-mono font-semibold">{item.scNumber}</span>
                        {item.poNumber && <span className="ml-2 text-slate-500">({item.poNumber})</span>}
                        <span className="mx-2">•</span>
                        <span className="font-medium">{item.productName}</span>
                        <span className="mx-2">•</span>
                        <span className="text-indigo-700 font-medium">{item.operationName}</span>
                      </div>
                      <div className="text-xs">
                        Available: <strong>{item.quantity}</strong> | Allocated: <strong>{allocated}</strong> |{' '}
                        <span className={remaining < 0 ? 'text-red-600 font-bold' : 'text-emerald-700 font-semibold'}>
                          Remaining: {remaining}
                        </span>
                      </div>
                    </div>

                    {check?.blocked && (
                      <div className="p-2.5 rounded bg-red-50 border border-red-200 text-red-800 text-xs font-medium">
                        Blocked: {check.blockReason || 'Product is already out on another DC.'}
                      </div>
                    )}

                    {!check?.blocked && check && check.unlinkedDcs.length > 0 && (
                      <div className="space-y-1.5">
                        {check.unlinkedDcs.map((udc) => (
                          <div
                            key={udc.dcItemId}
                            className="p-2.5 rounded bg-amber-50 border border-amber-200 text-amber-900 text-xs flex flex-wrap items-center justify-between gap-2"
                          >
                            <span>
                              Already out on DC <strong className="font-mono">{udc.dcNumber}</strong>
                              {udc.vendorName ? ` (${udc.vendorName})` : ''} — qty <strong>{udc.quantity}</strong>
                              {udc.dcStatus ? ` · ${udc.dcStatus}` : ''}
                            </span>
                            {canUseExistingDc && (
                              <button
                                type="button"
                                disabled={usingDcItemId === udc.dcItemId || !vendorRequestEnabled}
                                onClick={() => void handleUseExistingDc(item, udc)}
                                className="px-3 py-1 rounded bg-amber-600 text-white font-semibold hover:bg-amber-500 disabled:opacity-50"
                              >
                                {usingDcItemId === udc.dcItemId ? 'Linking...' : 'Use this DC'}
                              </button>
                            )}
                          </div>
                        ))}
                      </div>
                    )}

                    <div className="space-y-2">
                      {rows.map((row) => (
                        <div key={row.id} className="grid grid-cols-1 md:grid-cols-12 gap-2 items-center">
                          <div className="md:col-span-2">
                            <select
                              value={row.type}
                              onChange={(e) => updateSplitRow(item.groupKey, row.id, { type: e.target.value as 'IN_HOUSE' | 'VENDOR' })}
                              className="w-full border rounded px-2 py-2 text-sm bg-white"
                            >
                              <option value="IN_HOUSE">In-House</option>
                              <option value="VENDOR">Vendor</option>
                            </select>
                          </div>
                          <div className="md:col-span-2">
                            <input
                              type="number"
                              min={1}
                              max={item.quantity}
                              value={row.quantity}
                              onChange={(e) => updateSplitRow(item.groupKey, row.id, { quantity: Number(e.target.value) })}
                              className="w-full border rounded px-3 py-2 text-sm"
                              placeholder="Qty"
                            />
                          </div>
                          {row.type === 'IN_HOUSE' ? (
                            <>
                              <div className="md:col-span-4">
                                <SearchableSelect
                                  value={row.userId}
                                  onChange={(val) => updateSplitRow(item.groupKey, row.id, { userId: val })}
                                  options={userOpts}
                                  placeholder={userOpts.length === 0 ? 'No eligible users' : 'Select User'}
                                />
                              </div>
                              <div className="md:col-span-3">
                                <input
                                  type="date"
                                  value={row.date}
                                  onChange={(e) => updateSplitRow(item.groupKey, row.id, { date: e.target.value })}
                                  className="w-full border rounded px-3 py-2 text-sm"
                                />
                              </div>
                            </>
                          ) : (
                            <div className="md:col-span-7 space-y-1">
                              <SearchableSelect
                                value={row.vendorId}
                                onChange={(val) => updateSplitRow(item.groupKey, row.id, { vendorId: val })}
                                options={vendorOptions}
                                placeholder="Select Vendor"
                              />
                              {!vendorRequestEnabled && (
                                <p className="text-[11px] text-amber-700">
                                  RM vendor request sending is OFF (VENDOR_REQUEST_ENABLED=false) — will not send to RM.
                                </p>
                              )}
                            </div>
                          )}
                          <div className="md:col-span-1 flex justify-end">
                            {rows.length > 1 && (
                              <button
                                type="button"
                                onClick={() => removeSplitRow(item.groupKey, row.id)}
                                className="px-2 py-1 text-xs text-rose-600 hover:underline"
                              >
                                Remove
                              </button>
                            )}
                          </div>
                        </div>
                      ))}
                    </div>

                    <button
                      type="button"
                      onClick={() => addSplitRow(item.groupKey)}
                      className="text-xs text-indigo-600 hover:underline font-medium"
                    >
                      + Add split
                    </button>
                  </div>
                );
              })}
            </div>

            <div className="px-6 py-4 border-t flex justify-end gap-3">
              <button
                type="button"
                onClick={() => setModalOpen(false)}
                className="px-4 py-2 rounded border text-sm text-slate-700 hover:bg-slate-50"
              >
                Cancel
              </button>
              <button
                type="button"
                disabled={submitting || Boolean(validationError)}
                onClick={() => void handleConfirmSchedule()}
                className="px-4 py-2 rounded bg-emerald-600 text-white text-sm hover:bg-emerald-500 disabled:opacity-50"
              >
                {submitting ? 'Scheduling...' : 'Confirm Schedule'}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
