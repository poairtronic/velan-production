import { Fragment, useCallback, useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { DailyPriorityEntry, executionApi } from '@/lib/api/types/execution';
import { iamApi } from '@/lib/api/types/iam';
import { apiRequest } from '@/lib/api/client';
import { SearchableSelect, SelectOption } from '@/components/ui/SearchableSelect';

interface VendorMarkItem {
  id: string;
  scNumber: string;
  poNumber: string;
  productName: string;
  operationName: string;
  vendorId: string;
  vendorName: string;
  quantity: number;
  waitingForDcQty: number;
  atVendorQty: number;
  returnedQty: number;
  cancelledQty: number;
  status: string;
  dcNumbers: string;
  createdAt: string;
  daysSince: number;
  pieceSerials: string[];
}

interface VendorFilters {
  vendorId: string;
  scNumber: string;
  poNumber: string;
  status: string;
}

const EMPTY_VENDOR_FILTERS: VendorFilters = {
  vendorId: '',
  scNumber: '',
  poNumber: '',
  status: '',
};

function getIstDate(offsetDays = 0): string {
  const now = new Date();
  now.setDate(now.getDate() + offsetDays);
  return new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Kolkata',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(now);
}

function entryIdOf(entry: DailyPriorityEntry): string {
  return entry.id || entry.entryId || '';
}

function scLabelOf(entry: DailyPriorityEntry): string {
  return entry.scNumber || entry.scCode || '—';
}

function entryStatusBadge(status: string): string {
  switch (status) {
    case 'ACTIVE':
      return 'bg-emerald-100 text-emerald-800';
    case 'DONE':
    case 'COMPLETED':
      return 'bg-blue-100 text-blue-800';
    case 'REMOVED':
    case 'CANCELLED':
      return 'bg-slate-200 text-slate-600';
    default:
      return 'bg-amber-100 text-amber-800';
  }
}

function vendorStatusBadge(status: string): string {
  switch (status) {
    case 'WAITING_FOR_DC':
      return 'bg-amber-100 text-amber-800';
    case 'AT_VENDOR':
      return 'bg-blue-100 text-blue-800';
    case 'PARTIALLY_RETURNED':
      return 'bg-indigo-100 text-indigo-800';
    case 'RETURNED':
      return 'bg-emerald-100 text-emerald-800';
    case 'CANCELLED':
      return 'bg-slate-200 text-slate-600';
    default:
      return 'bg-slate-100 text-slate-700';
  }
}

export function DailyPrioritiesPage(): React.JSX.Element {
  const [activeTab, setActiveTab] = useState<'unreleased' | 'released' | 'vendor'>('unreleased');

  // Unreleased tab state
  const [unreleasedOperatorId, setUnreleasedOperatorId] = useState('');
  const [unreleasedSectionId, setUnreleasedSectionId] = useState('');
  const [sectionOptions, setSectionOptions] = useState<SelectOption[]>([]);
  const [unreleasedItems, setUnreleasedItems] = useState<Array<{
    id: string;
    scId: string;
    scNumber: string;
    scProductId: string;
    productName: string;
    snapshotStepId: string;
    stepOrder: number;
    operationId: string;
    operationCode: string;
    operationName: string;
    sectionId: string | null;
    sectionName: string | null;
    operatorId: string;
    operatorName: string;
    assigneeInactive: boolean;
    targetQuantity: number;
    pieceCount: number;
    assignedDate: string;
    assignedBy: string | null;
    assignedByName: string | null;
    createdAt: string;
    version: number;
  }>>([]);
  const [unreleasedTotalCount, setUnreleasedTotalCount] = useState(0);
  const [unreleasedOldestAgeHours, setUnreleasedOldestAgeHours] = useState<number | null>(null);
  const [unreleasedLoading, setUnreleasedLoading] = useState(false);
  const [selectedUnreleasedIds, setSelectedUnreleasedIds] = useState<Record<string, boolean>>({});
  const [releaseQtyById, setReleaseQtyById] = useState<Record<string, number>>({});
  const [releaseDate, setReleaseDate] = useState(() => getIstDate(0));
  const [releasing, setReleasing] = useState(false);

  // Released tab state (default to today in IST)
  const [priorityDate, setPriorityDate] = useState(() => getIstDate(0));
  const [operatorId, setOperatorId] = useState('');
  const [peopleSearch, setPeopleSearch] = useState('');
  const [peopleStatusFilter, setPeopleStatusFilter] = useState('');
  const [newOperatorId, setNewOperatorId] = useState('');
  const [userOptions, setUserOptions] = useState<SelectOption[]>([]);
  const [reason, setReason] = useState('');
  const [entries, setEntries] = useState<DailyPriorityEntry[]>([]);
  const [loading, setLoading] = useState(true);

  // With Vendor tab state
  const [marks, setMarks] = useState<VendorMarkItem[]>([]);
  const [vendorFilters, setVendorFilters] = useState<VendorFilters>(EMPTY_VENDOR_FILTERS);
  const [vendorOptions, setVendorOptions] = useState<SelectOption[]>([]);
  const [expandedMarks, setExpandedMarks] = useState<string[]>([]);
  const [vendorPage, setVendorPage] = useState(0);
  const [vendorTotal, setVendorTotal] = useState(0);
  const [vendorTotalPages, setVendorTotalPages] = useState(0);
  const [vendorLoading, setVendorLoading] = useState(false);

  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const loadPeople = useCallback(async (): Promise<void> => {
    setLoading(true);
    setError(null);
    try {
      const res = await executionApi.listDailyPriorities(
        priorityDate,
        operatorId.trim() || undefined,
      );
      setEntries(res.entries || []);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load daily priorities');
    } finally {
      setLoading(false);
    }
  }, [priorityDate, operatorId]);

  const loadVendorMarks = useCallback(
    async (targetPage: number, filters: VendorFilters): Promise<void> => {
      setVendorLoading(true);
      setError(null);
      try {
        const qs = new URLSearchParams({ page: String(targetPage), size: '50' });
        if (filters.vendorId) qs.set('vendorId', filters.vendorId);
        if (filters.scNumber.trim()) qs.set('scNumber', filters.scNumber.trim());
        if (filters.poNumber.trim()) qs.set('poNumber', filters.poNumber.trim());
        if (filters.status) qs.set('status', filters.status);
        const res = await apiRequest<{
          items: VendorMarkItem[];
          page: number;
          totalElements?: number;
          totalPages: number;
        }>(`/api/v1/vendor-marks?${qs.toString()}`);
        setMarks(res.items || []);
        setVendorPage(res.page);
        setVendorTotal(res.totalElements ?? (res.items?.length ?? 0));
        setVendorTotalPages(res.totalPages);
      } catch (err) {
        setError(err instanceof Error ? err.message : 'Failed to load vendor marks');
      } finally {
        setVendorLoading(false);
      }
    },
    [],
  );

  useEffect(() => {
    void loadPeople();
  }, [loadPeople]);

  useEffect(() => {
    void iamApi
      .listUsers(0, 100, '')
      .then((res) =>
        setUserOptions(
          (res.items || [])
            .filter((u) => u.active !== false)
            .map((u) => ({ value: u.id, label: u.name })),
        ),
      )
      .catch(() => {});
    void apiRequest<
      Array<{ id: string; name: string }> | { items?: Array<{ id: string; name: string }>; content?: Array<{ id: string; name: string }> }
    >('/api/v1/vendors?page=0&size=100')
      .then((res) => {
        const list = Array.isArray(res) ? res : res.items || res.content || [];
        setVendorOptions(list.map((v) => ({ value: v.id, label: v.name })));
      })
      .catch(() => {});
  }, []);

  // Auto-load vendor marks when opening the tab or changing dropdown filters.
  useEffect(() => {
    if (activeTab === 'vendor') {
      void loadVendorMarks(0, vendorFilters);
    }
    // Text inputs (SC/PO) apply on button/Enter or debounce below.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeTab, vendorFilters.vendorId, vendorFilters.status]);

  const filteredEntries = useMemo(() => {
    const q = peopleSearch.trim().toLowerCase();
    return entries.filter((e) => {
      if (peopleStatusFilter && e.status !== peopleStatusFilter) return false;
      if (!q) return true;
      return (
        (e.operatorName ?? '').toLowerCase().includes(q) ||
        scLabelOf(e).toLowerCase().includes(q) ||
        (e.productName ?? '').toLowerCase().includes(q) ||
        (e.operationName ?? '').toLowerCase().includes(q) ||
        (e.operationCode ?? '').toLowerCase().includes(q) ||
        (e.pmNote ?? '').toLowerCase().includes(q)
      );
    });
  }, [entries, peopleSearch, peopleStatusFilter]);

  const peopleStats = useMemo(() => {
    const operators = new Set<string>();
    let targetTotal = 0;
    let carriedOver = 0;
    for (const e of filteredEntries) {
      operators.add(e.operatorId);
      targetTotal += e.targetQuantity ?? 0;
      if (e.priorityDate && e.priorityDate < priorityDate) {
        carriedOver += 1;
      }
    }
    return {
      count: filteredEntries.length,
      operators: operators.size,
      targetTotal,
      carriedOver,
    };
  }, [filteredEntries, priorityDate]);

  const vendorStats = useMemo(() => {
    let marked = 0;
    let waitingDc = 0;
    let atVendor = 0;
    let returned = 0;
    for (const m of marks) {
      marked += m.quantity;
      waitingDc += m.waitingForDcQty;
      atVendor += m.atVendorQty;
      returned += m.returnedQty;
    }
    return { marked, waitingDc, atVendor, returned };
  }, [marks]);

  const handleRemove = async (entry: DailyPriorityEntry): Promise<void> => {
    if (reason.trim().length < 10) {
      setError('Enter a reason (at least 10 characters) to remove an entry.');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      await executionApi.removeDailyPriority(entryIdOf(entry), reason.trim(), entry.version ?? 0);
      setMessage('Entry removed (unscheduled back to Waiting Hall).');
      setReason('');
      await loadPeople();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Remove failed');
    }
  };

  const handleReassign = async (entry: DailyPriorityEntry): Promise<void> => {
    if (!newOperatorId.trim() || reason.trim().length < 10) {
      setError('Select Target Operator and enter a reason (at least 10 characters).');
      return;
    }
    setError(null);
    setMessage(null);
    try {
      await executionApi.reassignDailyPriority(
        entryIdOf(entry),
        newOperatorId.trim(),
        reason.trim(),
        entry.version ?? 0,
      );
      setMessage('Entry reassigned.');
      setReason('');
      await loadPeople();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Reassign failed');
    }
  };

  const handleCancelVendorMark = async (markId: string): Promise<void> => {
    setError(null);
    setMessage(null);
    try {
      await apiRequest(`/api/v1/vendor-marks/${markId}/cancel`, { method: 'POST' });
      setMessage('Vendor mark cancelled; unlinked pieces returned to Waiting Hall.');
      await loadVendorMarks(vendorPage, vendorFilters);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Cancel mark failed');
    }
  };

  const handleMove = async (entry: DailyPriorityEntry, delta: -1 | 1): Promise<void> => {
    const opEntries = entries
      .filter((e) => e.operatorId === entry.operatorId && e.priorityDate === entry.priorityDate && e.status === 'ACTIVE')
      .sort((a, b) => a.priorityRank - b.priorityRank);
    const ids = opEntries.map(entryIdOf);
    const i1 = ids.indexOf(entryIdOf(entry));
    const i2 = i1 + delta;
    if (i1 < 0 || i2 < 0 || i2 >= ids.length) return;
    const tmp = ids[i1]!;
    ids[i1] = ids[i2]!;
    ids[i2] = tmp;

    setError(null);
    setMessage(null);
    try {
      const versionById = new Map(opEntries.map((e) => [entryIdOf(e), e.version ?? 0]));
      await executionApi.reorderDailyPriorities(
        entry.priorityDate,
        entry.operatorId,
        ids.map((id) => ({ id, version: versionById.get(id) ?? 0 })),
      );
      setMessage('Priority order updated.');
      await loadPeople();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Reorder failed');
    }
  };

  const loadUnreleased = useCallback(async (): Promise<void> => {
    setUnreleasedLoading(true);
    try {
      const res = await executionApi.getUnreleasedWork({
        ...(unreleasedOperatorId ? { operatorId: unreleasedOperatorId } : {}),
        ...(unreleasedSectionId ? { sectionId: unreleasedSectionId } : {}),
      });
      setUnreleasedItems(res.items || []);
      setUnreleasedTotalCount(res.totalCount ?? 0);
      setUnreleasedOldestAgeHours(res.oldestAgeHours ?? null);
      setReleaseQtyById((prev) => {
        const next: Record<string, number> = {};
        for (const item of res.items || []) {
          const maxQty = Math.max(1, Number(item.pieceCount || item.targetQuantity || 1));
          const existing = prev[item.id];
          next[item.id] = existing && existing >= 1 && existing <= maxQty ? existing : maxQty;
        }
        return next;
      });
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load unreleased work');
    } finally {
      setUnreleasedLoading(false);
    }
  }, [unreleasedOperatorId, unreleasedSectionId]);

  useEffect(() => {
    apiRequest<{ items?: Array<{ id: string; name: string }>; content?: Array<{ id: string; name: string }> }>('/api/v1/sections?page=0&size=100')
      .then((res) => {
        const list = Array.isArray(res) ? res : (res.items || res.content || []);
        setSectionOptions(list.map((s) => ({ value: s.id, label: s.name })));
      })
      .catch(() => setSectionOptions([]));
  }, []);

  useEffect(() => {
    void loadUnreleased();
  }, [loadUnreleased]);

  const handleReleaseSelected = async (): Promise<void> => {
    const today = getIstDate(0);
    if (!releaseDate || releaseDate < today) {
      setError(`Release date cannot be in the past (today is ${today}).`);
      return;
    }
    const chosen = unreleasedItems.filter((item) => selectedUnreleasedIds[item.id]);
    if (chosen.length === 0) {
      setError('Tick at least one unreleased job to release.');
      return;
    }
    const lines: Array<{ entryId: string; quantity: number }> = [];
    for (const item of chosen) {
      const maxQty = Number(item.pieceCount || item.targetQuantity || 0);
      const qty = Number(releaseQtyById[item.id] ?? maxQty);
      if (!Number.isFinite(qty) || qty < 1 || qty > maxQty) {
        setError(`Invalid release quantity for ${item.scNumber} / ${item.operationName} (1–${maxQty}).`);
        return;
      }
      lines.push({ entryId: item.id, quantity: qty });
    }
    setReleasing(true);
    setError(null);
    setMessage(null);
    try {
      const res = await executionApi.releaseWork(releaseDate, lines);
      setMessage(`Released ${res.totalReleasedPieces} piece(s) across ${res.entriesProcessed} job(s) for ${res.releaseDate}.`);
      setSelectedUnreleasedIds({});
      await Promise.all([loadUnreleased(), loadPeople()]);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Release failed');
    } finally {
      setReleasing(false);
    }
  };

  const handlePullBack = async (entry: DailyPriorityEntry): Promise<void> => {
    setError(null);
    setMessage(null);
    try {
      const res = await executionApi.pullBackWork(entryIdOf(entry));
      setMessage(`Pulled back ${res.pulledBackPieces} piece(s) to Unreleased.`);
      await Promise.all([loadPeople(), loadUnreleased()]);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Pull back failed');
    }
  };

  const formatAge = (hours: number | null): string => {
    if (hours === null || hours === undefined) return '—';
    if (hours < 24) return `${hours}h`;
    const days = Math.floor(hours / 24);
    const rem = hours % 24;
    return rem > 0 ? `${days}d ${rem}h` : `${days}d`;
  };

  const toggleExpandMark = (id: string): void => {
    setExpandedMarks((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  };

  const clearPeopleFilters = (): void => {
    setOperatorId('');
    setPeopleSearch('');
    setPeopleStatusFilter('');
    setPriorityDate(getIstDate(0));
  };

  const clearVendorFilters = (): void => {
    setVendorFilters(EMPTY_VENDOR_FILTERS);
    void loadVendorMarks(0, EMPTY_VENDOR_FILTERS);
  };

  const todayIst = getIstDate(0);
  const yesterdayIst = getIstDate(-1);
  const tomorrowIst = getIstDate(1);

  return (
    <div className="p-6 space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <div className="flex items-center gap-3">
            <h1 className="text-2xl font-semibold text-slate-900">Assign Work</h1>
            <span className="px-2.5 py-1 rounded-full text-xs font-semibold bg-amber-100 text-amber-800 border border-amber-200">
              Unreleased: {unreleasedTotalCount}
              {unreleasedOldestAgeHours !== null ? ` · Oldest: ${formatAge(unreleasedOldestAgeHours)}` : ''}
            </span>
          </div>
          <p className="text-sm text-slate-500">
            Release assigned in-house work to operators/QC, manage released priorities, and track vendor-marked work.
          </p>
        </div>
        <div className="flex items-center gap-2">
          <Link
            to="/execution/waiting-queue"
            className="px-3.5 py-2 rounded bg-indigo-600 text-white text-sm font-medium hover:bg-indigo-500"
          >
            + Assign from Waiting Hall
          </Link>
          <button
            type="button"
            onClick={() => {
              if (activeTab === 'unreleased') void loadUnreleased();
              else if (activeTab === 'released') void loadPeople();
              else void loadVendorMarks(vendorPage, vendorFilters);
            }}
            className="px-4 py-2 rounded bg-slate-800 text-white text-sm hover:bg-slate-700"
          >
            Refresh
          </button>
        </div>
      </div>

      {/* Tabs */}
      <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-200 pb-2.5">
        <div className="flex gap-2">
          <button
            type="button"
            onClick={() => setActiveTab('unreleased')}
            className={`px-4 py-2 rounded text-sm font-medium ${
              activeTab === 'unreleased'
                ? 'bg-indigo-600 text-white'
                : 'bg-white border text-slate-700 hover:bg-slate-50'
            }`}
          >
            Unreleased ({unreleasedTotalCount})
          </button>
          <button
            type="button"
            onClick={() => setActiveTab('released')}
            className={`px-4 py-2 rounded text-sm font-medium ${
              activeTab === 'released'
                ? 'bg-indigo-600 text-white'
                : 'bg-white border text-slate-700 hover:bg-slate-50'
            }`}
          >
            Released ({filteredEntries.length})
          </button>
          <button
            type="button"
            onClick={() => setActiveTab('vendor')}
            className={`px-4 py-2 rounded text-sm font-medium ${
              activeTab === 'vendor'
                ? 'bg-indigo-600 text-white'
                : 'bg-white border text-slate-700 hover:bg-slate-50'
            }`}
          >
            With Vendor{vendorTotal > 0 ? ` (${vendorTotal})` : ''}
          </button>
        </div>
      </div>

      {error && (
        <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm flex items-center justify-between">
          <span>{error}</span>
          <button type="button" onClick={() => setError(null)} className="text-xs font-semibold underline ml-3">
            Dismiss
          </button>
        </div>
      )}
      {message && (
        <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm flex items-center justify-between">
          <span>{message}</span>
          <button type="button" onClick={() => setMessage(null)} className="text-xs font-semibold underline ml-3">
            Dismiss
          </button>
        </div>
      )}

      {activeTab === 'unreleased' ? (
        <div className="space-y-4">
          <div className="bg-white rounded border border-slate-200 p-4 flex flex-wrap items-end justify-between gap-3">
            <div className="flex flex-wrap items-end gap-3">
              <div>
                <label className="block text-xs font-medium text-slate-600 mb-1">User</label>
                <SearchableSelect
                  value={unreleasedOperatorId}
                  onChange={setUnreleasedOperatorId}
                  options={[{ value: '', label: 'All users' }, ...userOptions]}
                  placeholder="All users"
                  className="w-56"
                />
              </div>
              <div>
                <label className="block text-xs font-medium text-slate-600 mb-1">Section</label>
                <SearchableSelect
                  value={unreleasedSectionId}
                  onChange={setUnreleasedSectionId}
                  options={[{ value: '', label: 'All sections' }, ...sectionOptions]}
                  placeholder="All sections"
                  className="w-52"
                />
              </div>
            </div>

            <div className="flex flex-wrap items-end gap-2">
              <div className="flex items-center gap-1">
                <button
                  type="button"
                  onClick={() => setReleaseDate(todayIst)}
                  className={`px-2.5 py-2 rounded text-xs font-medium border ${
                    releaseDate === todayIst ? 'bg-slate-800 text-white border-slate-800' : 'bg-white text-slate-700'
                  }`}
                >
                  Today
                </button>
                <button
                  type="button"
                  onClick={() => setReleaseDate(tomorrowIst)}
                  className={`px-2.5 py-2 rounded text-xs font-medium border ${
                    releaseDate === tomorrowIst ? 'bg-slate-800 text-white border-slate-800' : 'bg-white text-slate-700'
                  }`}
                >
                  Tomorrow
                </button>
                <input
                  type="date"
                  min={todayIst}
                  value={releaseDate}
                  onChange={(e) => setReleaseDate(e.target.value)}
                  className="border rounded px-3 py-1.5 text-sm"
                />
              </div>
              <button
                type="button"
                disabled={releasing}
                onClick={() => void handleReleaseSelected()}
                className="px-4 py-2 rounded bg-emerald-600 text-white text-sm font-semibold hover:bg-emerald-500 disabled:opacity-50"
              >
                {releasing ? 'Releasing...' : 'Release'}
              </button>
            </div>
          </div>

          <div className="bg-white rounded border border-slate-200 overflow-x-auto">
            {unreleasedLoading ? (
              <div className="p-6 text-sm text-slate-500">Loading unreleased work...</div>
            ) : unreleasedItems.length === 0 ? (
              <div className="p-6 text-sm text-slate-500">No unreleased in-house assignments found.</div>
            ) : (
              <table className="min-w-full divide-y divide-slate-200 text-sm">
                <thead className="bg-slate-50 text-xs uppercase text-slate-600">
                  <tr>
                    <th className="px-3 py-3 text-left">
                      <input
                        type="checkbox"
                        checked={unreleasedItems.length > 0 && unreleasedItems.every((i) => selectedUnreleasedIds[i.id])}
                        onChange={(e) => {
                          const checked = e.target.checked;
                          const next: Record<string, boolean> = {};
                          if (checked) {
                            for (const i of unreleasedItems) next[i.id] = true;
                          }
                          setSelectedUnreleasedIds(next);
                        }}
                      />
                    </th>
                    <th className="px-3 py-3 text-left">User</th>
                    <th className="px-3 py-3 text-left">Section</th>
                    <th className="px-3 py-3 text-left">SC</th>
                    <th className="px-3 py-3 text-left">Product</th>
                    <th className="px-3 py-3 text-left">Operation</th>
                    <th className="px-3 py-3 text-left">Assigned By</th>
                    <th className="px-3 py-3 text-right">Available</th>
                    <th className="px-3 py-3 text-right">Release Qty</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200">
                  {unreleasedItems.map((item) => {
                    const maxQty = Math.max(1, Number(item.pieceCount || item.targetQuantity || 1));
                    const ageHrs = Math.max(0, Math.floor((Date.now() - new Date(item.createdAt).getTime()) / 3600000));
                    return (
                      <tr key={item.id} className="hover:bg-slate-50">
                        <td className="px-3 py-2">
                          <input
                            type="checkbox"
                            checked={Boolean(selectedUnreleasedIds[item.id])}
                            onChange={(e) =>
                              setSelectedUnreleasedIds((prev) => ({ ...prev, [item.id]: e.target.checked }))
                            }
                          />
                        </td>
                        <td className="px-3 py-2 whitespace-nowrap">
                          {item.operatorName}
                          {item.assigneeInactive && (
                            <span className="ml-2 px-1.5 py-0.5 text-xs rounded bg-rose-100 text-rose-700">
                              Inactive
                            </span>
                          )}
                        </td>
                        <td className="px-3 py-2 whitespace-nowrap text-slate-600">{item.sectionName || '—'}</td>
                        <td className="px-3 py-2 font-mono whitespace-nowrap">{item.scNumber}</td>
                        <td className="px-3 py-2">{item.productName}</td>
                        <td className="px-3 py-2">
                          Step {item.stepOrder} · {item.operationName}
                        </td>
                        <td className="px-3 py-2 whitespace-nowrap text-xs text-slate-600">
                          {item.assignedByName || '—'}
                          <div className="text-slate-400">{formatAge(ageHrs)} ago</div>
                        </td>
                        <td className="px-3 py-2 text-right font-semibold tabular-nums">{item.pieceCount}</td>
                        <td className="px-3 py-2 text-right">
                          <input
                            type="number"
                            min={1}
                            max={maxQty}
                            value={releaseQtyById[item.id] ?? maxQty}
                            onChange={(e) =>
                              setReleaseQtyById((prev) => ({ ...prev, [item.id]: Number(e.target.value) }))
                            }
                            className="w-20 border rounded px-2 py-1 text-sm text-right tabular-nums"
                          />
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            )}
          </div>
        </div>
      ) : activeTab === 'released' ? (
        <>
          {/* KPI Strip */}
          <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
            <div className="bg-white border border-slate-200 rounded p-3">
              <div className="text-[11px] font-bold uppercase text-slate-500">Entries</div>
              <div className="text-xl font-bold text-slate-900 mt-0.5">{peopleStats.count}</div>
            </div>
            <div className="bg-white border border-slate-200 rounded p-3">
              <div className="text-[11px] font-bold uppercase text-slate-500">Operators</div>
              <div className="text-xl font-bold text-indigo-700 mt-0.5">{peopleStats.operators}</div>
            </div>
            <div className="bg-white border border-slate-200 rounded p-3">
              <div className="text-[11px] font-bold uppercase text-slate-500">Target Qty</div>
              <div className="text-xl font-bold text-slate-900 mt-0.5">{peopleStats.targetTotal}</div>
            </div>
            <div className="bg-white border border-slate-200 rounded p-3">
              <div className="text-[11px] font-bold uppercase text-slate-500">Carried Over</div>
              <div className="text-xl font-bold text-amber-700 mt-0.5">{peopleStats.carriedOver}</div>
            </div>
          </div>

          {/* Easy Filters */}
          <div className="bg-white p-4 rounded border border-slate-200 space-y-3">
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-xs font-semibold text-slate-500 mr-1">Quick Date:</span>
              {[
                { label: 'Yesterday', date: yesterdayIst },
                { label: 'Today (IST)', date: todayIst },
                { label: 'Tomorrow', date: tomorrowIst },
              ].map((d) => (
                <button
                  key={d.label}
                  type="button"
                  onClick={() => setPriorityDate(d.date)}
                  className={`px-2.5 py-1 rounded text-xs font-medium border ${
                    priorityDate === d.date
                      ? 'bg-slate-900 text-white border-slate-900'
                      : 'bg-white text-slate-700 border-slate-300 hover:bg-slate-50'
                  }`}
                >
                  {d.label}
                </button>
              ))}
              <button
                type="button"
                onClick={clearPeopleFilters}
                className="ml-auto px-2.5 py-1 rounded text-xs text-slate-600 border border-slate-300 hover:bg-slate-50"
              >
                Reset Filters
              </button>
            </div>

            <div className="grid grid-cols-1 md:grid-cols-4 gap-3">
              <input
                type="date"
                value={priorityDate}
                onChange={(e) => setPriorityDate(e.target.value)}
                aria-label="Priority date"
                className="border rounded px-3 py-2 text-sm"
              />
              <SearchableSelect
                value={operatorId}
                onChange={setOperatorId}
                options={userOptions}
                placeholder="All Operators"
              />
              <select
                value={peopleStatusFilter}
                onChange={(e) => setPeopleStatusFilter(e.target.value)}
                aria-label="Filter by status"
                className="border rounded px-3 py-2 text-sm bg-white"
              >
                <option value="">All Statuses</option>
                <option value="ACTIVE">ACTIVE</option>
                <option value="DONE">DONE</option>
                <option value="REMOVED">REMOVED</option>
              </select>
              <input
                type="search"
                value={peopleSearch}
                onChange={(e) => setPeopleSearch(e.target.value)}
                placeholder="Search SC, product, operation, operator..."
                className="border rounded px-3 py-2 text-sm"
              />
            </div>

            {/* Action bar for Reassign / Remove */}
            <div className="grid grid-cols-1 md:grid-cols-2 gap-3 pt-2 border-t border-slate-100">
              <SearchableSelect
                value={newOperatorId}
                onChange={setNewOperatorId}
                options={userOptions}
                placeholder="Target Operator (required for Reassign)"
              />
              <input
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                placeholder="Audit reason (>= 10 chars, required for Reassign / Remove)"
                className="border rounded px-3 py-2 text-sm"
              />
            </div>
          </div>

          <div className="bg-white rounded border border-slate-200 overflow-x-auto">
            {loading ? (
              <div className="p-6 text-sm text-slate-500">Loading daily priorities...</div>
            ) : filteredEntries.length === 0 ? (
              <div className="p-6 text-sm text-slate-500 text-center space-y-2">
                <div>No daily priority entries match {priorityDate}.</div>
                <Link
                  to="/execution/waiting-queue"
                  className="inline-block text-indigo-600 font-medium hover:underline"
                >
                  Schedule work from Waiting Hall →
                </Link>
              </div>
            ) : (
              <table className="min-w-full divide-y divide-slate-200 text-sm">
                <thead className="bg-slate-50">
                  <tr>
                    <th className="px-4 py-3 text-left">Rank</th>
                    <th className="px-4 py-3 text-left">Operator</th>
                    <th className="px-4 py-3 text-left">SC</th>
                    <th className="px-4 py-3 text-left">Product</th>
                    <th className="px-4 py-3 text-left">Operation</th>
                    <th className="px-4 py-3 text-right">Target Qty</th>
                    <th className="px-4 py-3 text-left">Status</th>
                    <th className="px-4 py-3 text-left">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200">
                  {filteredEntries.map((entry) => {
                    const id = entryIdOf(entry);
                    const isActive = entry.status === 'ACTIVE';
                    const sameOpActive = entries
                      .filter(
                        (e) =>
                          e.operatorId === entry.operatorId &&
                          e.priorityDate === entry.priorityDate &&
                          e.status === 'ACTIVE',
                      )
                      .sort((a, b) => a.priorityRank - b.priorityRank);
                    const rankIdx = sameOpActive.findIndex((e) => entryIdOf(e) === id);

                    return (
                      <tr key={id} className="hover:bg-slate-50">
                        <td className="px-4 py-2 font-semibold whitespace-nowrap">
                          <div className="flex items-center gap-1">
                            <span>P{entry.priorityRank}</span>
                            {isActive && (
                              <>
                                <button
                                  type="button"
                                  disabled={rankIdx <= 0}
                                  onClick={() => void handleMove(entry, -1)}
                                  className="px-1.5 py-0.5 text-xs border rounded disabled:opacity-30 hover:bg-slate-100"
                                  title="Move Up"
                                >
                                  ↑
                                </button>
                                <button
                                  type="button"
                                  disabled={rankIdx < 0 || rankIdx >= sameOpActive.length - 1}
                                  onClick={() => void handleMove(entry, 1)}
                                  className="px-1.5 py-0.5 text-xs border rounded disabled:opacity-30 hover:bg-slate-100"
                                  title="Move Down"
                                >
                                  ↓
                                </button>
                              </>
                            )}
                          </div>
                        </td>
                        <td className="px-4 py-2 whitespace-nowrap">
                          {entry.operatorName || entry.operatorId}
                          {entry.assigneeInactive && (
                            <span className="ml-2 px-2 py-0.5 text-xs rounded bg-rose-100 text-rose-700">
                              Inactive
                            </span>
                          )}
                        </td>
                        <td className="px-4 py-2 font-mono">{scLabelOf(entry)}</td>
                        <td className="px-4 py-2">{entry.productName || '—'}</td>
                        <td className="px-4 py-2">
                          {entry.stepOrder ? `Step ${entry.stepOrder} · ` : ''}
                          {entry.operationName || entry.operationCode || '—'}
                          {entry.pmNote && (
                            <div className="text-xs text-slate-500 mt-0.5">{entry.pmNote}</div>
                          )}
                        </td>
                        <td className="px-4 py-2 text-right font-semibold tabular-nums">
                          {entry.targetQuantity ?? 0}
                        </td>
                        <td className="px-4 py-2 whitespace-nowrap">
                          <span
                            className={`px-2 py-0.5 rounded text-xs font-semibold ${entryStatusBadge(entry.status)}`}
                          >
                            {entry.status}
                          </span>
                          {entry.priorityDate && entry.priorityDate < priorityDate && (
                            <span className="ml-2 px-2 py-0.5 text-xs rounded bg-amber-100 text-amber-800 border border-amber-200">
                              From {entry.priorityDate}
                            </span>
                          )}
                        </td>
                        <td className="px-4 py-2 whitespace-nowrap">
                          {isActive ? (
                            <div className="flex gap-1.5">
                              <button
                                type="button"
                                onClick={() => void handlePullBack(entry)}
                                className="px-2 py-1 rounded bg-slate-700 text-white text-xs hover:bg-slate-600"
                              >
                                Pull back
                              </button>
                              <button
                                type="button"
                                onClick={() => void handleReassign(entry)}
                                className="px-2 py-1 rounded bg-amber-600 text-white text-xs hover:bg-amber-500"
                              >
                                Reassign
                              </button>
                              <button
                                type="button"
                                onClick={() => void handleRemove(entry)}
                                className="px-2 py-1 rounded bg-rose-600 text-white text-xs hover:bg-rose-500"
                              >
                                Remove
                              </button>
                            </div>
                          ) : (
                            <span className="text-xs text-slate-400">—</span>
                          )}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            )}
          </div>
        </>
      ) : (
        <>
          {/* Vendor KPI Strip */}
          <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
            <div className="bg-white border border-slate-200 rounded p-3">
              <div className="text-[11px] font-bold uppercase text-slate-500">Marked Qty (Page)</div>
              <div className="text-xl font-bold text-slate-900 mt-0.5">{vendorStats.marked}</div>
            </div>
            <div className="bg-white border border-slate-200 rounded p-3">
              <div className="text-[11px] font-bold uppercase text-slate-500">Waiting for DC</div>
              <div className="text-xl font-bold text-amber-700 mt-0.5">{vendorStats.waitingDc}</div>
            </div>
            <div className="bg-white border border-slate-200 rounded p-3">
              <div className="text-[11px] font-bold uppercase text-slate-500">At Vendor</div>
              <div className="text-xl font-bold text-blue-700 mt-0.5">{vendorStats.atVendor}</div>
            </div>
            <div className="bg-white border border-slate-200 rounded p-3">
              <div className="text-[11px] font-bold uppercase text-slate-500">Returned</div>
              <div className="text-xl font-bold text-emerald-700 mt-0.5">{vendorStats.returned}</div>
            </div>
          </div>

          {/* Vendor Filters */}
          <div className="grid grid-cols-1 md:grid-cols-5 gap-3 bg-white p-4 rounded border border-slate-200">
            <SearchableSelect
              value={vendorFilters.vendorId}
              onChange={(v) => setVendorFilters((prev) => ({ ...prev, vendorId: v }))}
              options={vendorOptions}
              placeholder="All Vendors"
            />
            <input
              value={vendorFilters.scNumber}
              onChange={(e) => setVendorFilters((prev) => ({ ...prev, scNumber: e.target.value }))}
              onKeyDown={(e) => {
                if (e.key === 'Enter') void loadVendorMarks(0, vendorFilters);
              }}
              placeholder="SC Number"
              className="border rounded px-3 py-2 text-sm"
            />
            <input
              value={vendorFilters.poNumber}
              onChange={(e) => setVendorFilters((prev) => ({ ...prev, poNumber: e.target.value }))}
              onKeyDown={(e) => {
                if (e.key === 'Enter') void loadVendorMarks(0, vendorFilters);
              }}
              placeholder="PO Number"
              className="border rounded px-3 py-2 text-sm"
            />
            <select
              value={vendorFilters.status}
              onChange={(e) => setVendorFilters((prev) => ({ ...prev, status: e.target.value }))}
              aria-label="Filter vendor marks by status"
              className="border rounded px-3 py-2 text-sm bg-white"
            >
              <option value="">All Statuses</option>
              <option value="WAITING_FOR_DC">WAITING_FOR_DC</option>
              <option value="AT_VENDOR">AT_VENDOR</option>
              <option value="PARTIALLY_RETURNED">PARTIALLY_RETURNED</option>
              <option value="RETURNED">RETURNED</option>
              <option value="CANCELLED">CANCELLED</option>
            </select>
            <div className="flex gap-2">
              <button
                type="button"
                onClick={() => void loadVendorMarks(0, vendorFilters)}
                className="px-4 py-2 rounded bg-indigo-600 text-white text-sm hover:bg-indigo-500"
              >
                Apply
              </button>
              <button
                type="button"
                onClick={clearVendorFilters}
                className="px-4 py-2 rounded border text-sm text-slate-700 hover:bg-slate-50"
              >
                Clear
              </button>
            </div>
          </div>

          <div className="bg-white rounded border border-slate-200 overflow-x-auto">
            {vendorLoading ? (
              <div className="p-6 text-sm text-slate-500">Loading vendor marks...</div>
            ) : marks.length === 0 ? (
              <div className="p-6 text-sm text-slate-500 text-center">No vendor marks found.</div>
            ) : (
              <table className="min-w-full divide-y divide-slate-200 text-xs">
                <thead className="bg-slate-50">
                  <tr>
                    <th className="px-3 py-2 text-left"></th>
                    <th className="px-3 py-2 text-left">SC</th>
                    <th className="px-3 py-2 text-left">PO</th>
                    <th className="px-3 py-2 text-left">Product</th>
                    <th className="px-3 py-2 text-left">Operation</th>
                    <th className="px-3 py-2 text-left">Vendor</th>
                    <th className="px-3 py-2 text-left">Status</th>
                    <th className="px-3 py-2 text-right">Marked</th>
                    <th className="px-3 py-2 text-right">Wait DC</th>
                    <th className="px-3 py-2 text-right">At Vendor</th>
                    <th className="px-3 py-2 text-right">Returned</th>
                    <th className="px-3 py-2 text-right">Cancelled</th>
                    <th className="px-3 py-2 text-left">DCs</th>
                    <th className="px-3 py-2 text-right">Days</th>
                    <th className="px-3 py-2 text-left">Action</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-200">
                  {marks.map((m) => {
                    const isExpanded = expandedMarks.includes(m.id);
                    return (
                      <Fragment key={m.id}>
                        <tr className="hover:bg-slate-50">
                          <td className="px-3 py-2">
                            <button
                              type="button"
                              onClick={() => toggleExpandMark(m.id)}
                              className="text-slate-500 hover:text-slate-900 font-mono"
                            >
                              {isExpanded ? '▾' : '▸'}
                            </button>
                          </td>
                          <td className="px-3 py-2 font-mono">{m.scNumber}</td>
                          <td className="px-3 py-2 font-mono">{m.poNumber || '—'}</td>
                          <td className="px-3 py-2">{m.productName}</td>
                          <td className="px-3 py-2">{m.operationName}</td>
                          <td className="px-3 py-2 font-medium">{m.vendorName}</td>
                          <td className="px-3 py-2">
                            <span
                              className={`px-2 py-0.5 rounded font-semibold whitespace-nowrap ${vendorStatusBadge(m.status)}`}
                            >
                              {m.status}
                            </span>
                          </td>
                          <td className="px-3 py-2 text-right font-semibold">{m.quantity}</td>
                          <td className="px-3 py-2 text-right">{m.waitingForDcQty}</td>
                          <td className="px-3 py-2 text-right">{m.atVendorQty}</td>
                          <td className="px-3 py-2 text-right">{m.returnedQty}</td>
                          <td className="px-3 py-2 text-right">{m.cancelledQty}</td>
                          <td className="px-3 py-2 font-mono">{m.dcNumbers || '—'}</td>
                          <td className="px-3 py-2 text-right">{m.daysSince}d</td>
                          <td className="px-3 py-2">
                            {m.waitingForDcQty > 0 && (
                              <button
                                type="button"
                                onClick={() => void handleCancelVendorMark(m.id)}
                                className="px-2 py-1 rounded bg-rose-600 text-white text-xs hover:bg-rose-500"
                              >
                                Cancel
                              </button>
                            )}
                          </td>
                        </tr>
                        {isExpanded && (
                          <tr className="bg-slate-50">
                            <td colSpan={15} className="px-6 py-3">
                              <div className="text-xs font-semibold text-slate-600 mb-1">
                                Piece Serials ({m.pieceSerials.length}):
                              </div>
                              <div className="flex flex-wrap gap-2">
                                {m.pieceSerials.map((s) => (
                                  <span
                                    key={`${m.id}-${s}`}
                                    className="px-2 py-1 rounded bg-white border font-mono text-xs"
                                  >
                                    {s}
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
          {vendorTotalPages > 1 && (
            <div className="flex justify-end gap-2 text-sm">
              <button
                type="button"
                disabled={vendorPage <= 0}
                onClick={() => void loadVendorMarks(vendorPage - 1, vendorFilters)}
                className="px-3 py-1 rounded border disabled:opacity-50"
              >
                Previous
              </button>
              <span className="py-1">
                Page {vendorPage + 1} of {vendorTotalPages}
              </span>
              <button
                type="button"
                disabled={vendorPage + 1 >= vendorTotalPages}
                onClick={() => void loadVendorMarks(vendorPage + 1, vendorFilters)}
                className="px-3 py-1 rounded border disabled:opacity-50"
              >
                Next
              </button>
            </div>
          )}
        </>
      )}
    </div>
  );
}
