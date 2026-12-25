import { useEffect, useMemo, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { executionApi } from '@/lib/api/types/execution';
import { apiRequest, buildApiUrl, getAccessToken } from '@/lib/api/client';

function AuthenticatedDrawingFrame({ downloadUrl, fileName, isPdf }: { downloadUrl: string; fileName: string; isPdf: boolean }) {
  const [blobUrl, setBlobUrl] = useState<string | null>(null);
  const [err, setErr] = useState<string | null>(null);
  const [fullScreen, setFullScreen] = useState(false);

  useEffect(() => {
    let active = true;
    let objectUrl: string | null = null;
    const token = getAccessToken();
    fetch(buildApiUrl(downloadUrl), {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    })
      .then(async (res) => {
        if (!res.ok) throw new Error(`HTTP ${res.status}`);
        const blob = await res.blob();
        if (!active) return;
        objectUrl = URL.createObjectURL(blob);
        setBlobUrl(objectUrl);
      })
      .catch((e: unknown) => {
        if (active) setErr(e instanceof Error ? e.message : 'Failed to load file');
      });
    return () => {
      active = false;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [downloadUrl]);

  if (err) {
    return <div className="p-2 text-xs text-red-700 bg-red-50 rounded border border-red-200">Preview failed: {err}</div>;
  }
  if (!blobUrl) {
    return <div className="p-4 text-xs text-slate-500 bg-slate-50 rounded">Loading {fileName}...</div>;
  }
  return (
    <div className="space-y-2">
      <div className="flex items-center justify-end gap-2">
        {isPdf && (
          <button
            type="button"
            onClick={() => setFullScreen(true)}
            className="px-2.5 py-1 rounded border border-slate-300 bg-white text-xs font-medium text-slate-700 hover:bg-slate-50"
          >
            Full Screen
          </button>
        )}
        <a
          href={blobUrl}
          download={fileName}
          className="px-2.5 py-1 rounded border border-indigo-200 bg-indigo-50 text-xs font-medium text-indigo-700 hover:bg-indigo-100"
        >
          Download
        </a>
      </div>
      {isPdf && (
        <iframe src={blobUrl} title={fileName} className="w-full h-96 border rounded" />
      )}
      {fullScreen && (
        <div className="fixed inset-0 z-50 flex flex-col bg-black/80 p-4">
          <div className="flex items-center justify-between bg-white px-4 py-2 rounded-t border-b">
            <span className="text-sm font-semibold text-slate-800 truncate">{fileName}</span>
            <div className="flex items-center gap-2 shrink-0">
              <a
                href={blobUrl}
                download={fileName}
                className="px-3 py-1.5 rounded border border-indigo-200 bg-indigo-50 text-xs font-medium text-indigo-700 hover:bg-indigo-100"
              >
                Download
              </a>
              <button
                type="button"
                onClick={() => setFullScreen(false)}
                className="px-3 py-1.5 rounded bg-slate-800 text-white text-xs font-medium hover:bg-slate-700"
              >
                Close
              </button>
            </div>
          </div>
          <iframe src={blobUrl} title={`${fileName} (Full Screen)`} className="flex-1 w-full bg-white rounded-b" />
        </div>
      )}
    </div>
  );
}

interface DrawingItem {
  id: string;
  file_name: string;
  content_type?: string;
  kind?: string;
  version_no?: number;
  is_current?: boolean;
  is_latest?: boolean;
  download_url: string;
}

interface ParamOption {
  code: string;
  label: string;
}

interface ParamDef {
  parameterId: string;
  code?: string;
  name?: string;
  parameterName?: string;
  description?: string;
  kind: string;
  dataType: string;
  options?: Array<string | { code?: string; label?: string }>;
  unit?: string;
  min?: number;
  max?: number;
  target?: number;
  minValue?: number;
  maxValue?: number;
  targetValue?: number;
  isOptional?: boolean;
}

const getParamOptions = (p: ParamDef): ParamOption[] => {
  if (!Array.isArray(p.options)) return [];
  const out: ParamOption[] = [];
  for (const item of p.options) {
    if (typeof item === 'string') {
      const code = item.trim();
      if (code) out.push({ code, label: code });
    } else if (item && typeof item === 'object') {
      const code = (item.code ?? '').trim();
      if (code) out.push({ code, label: (item.label ?? '').trim() || code });
    }
  }
  return out;
};

const getParamTypeLabel = (dataType: string): string => {
  switch ((dataType || '').toUpperCase()) {
    case 'TEXT':
      return 'Text';
    case 'NUMERIC':
    case 'NUMBER':
      return 'Number';
    case 'YES_NO':
    case 'BOOLEAN':
      return 'Yes / No';
    case 'SINGLE_SELECT':
      return 'Select';
    case 'IMAGE':
      return 'Image';
    case 'SIGNATURE':
      return 'Signature';
    default:
      return dataType || 'Text';
  }
};

const isBoolType = (dataType: string): boolean =>
  dataType === 'BOOLEAN' || dataType === 'YES_NO';

const isNumericType = (dataType: string): boolean =>
  dataType === 'NUMERIC' || dataType === 'NUMBER';

const getParamLabel = (p: ParamDef): string =>
  p.name || p.parameterName || p.code || 'Parameter';

const getParamMin = (p: ParamDef): number | undefined => p.min ?? p.minValue;
const getParamMax = (p: ParamDef): number | undefined => p.max ?? p.maxValue;
const getParamTarget = (p: ParamDef): number | undefined => p.target ?? p.targetValue;

const formatOrdinal = (n: number): string => {
  const s = ['th', 'st', 'nd', 'rd'];
  const v = n % 100;
  return `${n}${s[(v - 20) % 10] || s[v] || s[0]} Qty`;
};

interface CellVal {
  stepParameterId: string;
  status?: string;
  valNumeric?: number;
  valBool?: boolean;
  valText?: string;
  valOptionCode?: string;
  valOptionLabel?: string;
  toleranceFlag?: string;
}

function hasSavedOperatorDraft(row: OpRow): boolean {
  if (SAVED_LOCKED_STATUSES.has(row.status)) return false;
  return (row.cells || []).some(
    (c) =>
      c.status === 'DRAFT' &&
      (c.valNumeric !== null && c.valNumeric !== undefined ||
        c.valBool !== null && c.valBool !== undefined ||
        (c.valOptionCode !== null && c.valOptionCode !== undefined && c.valOptionCode !== '') ||
        (c.valText !== null && c.valText !== undefined && c.valText !== '')),
  );
}

interface OpRow {
  pieceOperationId: string;
  serialNumber: string;
  status: string;
  version: number;
  cells: CellVal[];
}

const SAVED_LOCKED_STATUSES = new Set([
  'QC_PENDING',
  'QC_IN_PROGRESS',
  'PASSED',
  'FAILED',
  'CONCESSION_ACCEPTED',
  'BYPASSED',
  'COMPLETED',
]);

export function MyWorkOperationPage() {
  const [searchParams] = useSearchParams();
  const entryId = searchParams.get('entryId') || '';
  const [parameters, setParameters] = useState<ParamDef[]>([]);
  const [rows, setRows] = useState<OpRow[]>([]);
  const [headerMeta, setHeaderMeta] = useState<{
    scNumber?: string;
    poNumber?: string;
    productName?: string;
    operationName?: string;
    entryQuantity?: number;
  }>({});
  const [drawings, setDrawings] = useState<DrawingItem[]>([]);
  const [drawingsError, setDrawingsError] = useState<string | null>(null);
  const [drafts, setDrafts] = useState<Record<string, Record<string, unknown>>>({});
  const [confirmPiece, setConfirmPiece] = useState<OpRow | null>(null);
  const [confirmSaveAll, setConfirmSaveAll] = useState(false);
  const [savingPieceId, setSavingPieceId] = useState<string | null>(null);
  const [savingAll, setSavingAll] = useState(false);
  const [skippedList, setSkippedList] = useState<Array<{ serialNumber: string; reason: string }>>([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);

  const openedForEntryRef = useRef<string | null>(null);
  const loadGrid = async () => {
    if (!entryId) return;
    setLoading(true);
    setError(null);
    try {
      if (openedForEntryRef.current !== entryId) {
        openedForEntryRef.current = entryId;
        await executionApi.openPieceOperations(entryId, [], crypto.randomUUID());
      }
      setDrawingsError(null);
      const [res, drRes] = await Promise.all([
        executionApi.getOperatorGrid(entryId),
        apiRequest<DrawingItem[]>(`/api/v1/piece-operations/drawings?entryId=${entryId}`).catch((drErr: unknown) => {
          setDrawingsError(drErr instanceof Error ? drErr.message : 'Failed to load drawings');
          return [] as DrawingItem[];
        }),
      ]);
      setDrawings(drRes || []);
      const loadedParams = res.parameters || [];
      const loadedRows = res.rows || [];
      setHeaderMeta({
        ...(res.scNumber ? { scNumber: res.scNumber } : {}),
        ...(res.poNumber ? { poNumber: res.poNumber } : {}),
        ...(res.productName ? { productName: res.productName } : {}),
        ...(res.operationName ? { operationName: res.operationName } : {}),
        ...(res.entryQuantity != null ? { entryQuantity: res.entryQuantity } : {}),
      });
      setParameters(loadedParams);
      setRows(loadedRows);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load operator grid');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadGrid();
  }, [entryId]);

  const checklistParams = useMemo(
    () => parameters.filter((p) => p.dataType === 'BOOLEAN' || p.dataType === 'YES_NO' || p.kind === 'CHECKLIST'),
    [parameters],
  );
  const toleranceParams = useMemo(
    () => parameters.filter((p) => p.dataType !== 'BOOLEAN' && p.dataType !== 'YES_NO' && p.kind !== 'CHECKLIST' && (getParamMin(p) != null || getParamMax(p) != null)),
    [parameters],
  );
  const otherParams = useMemo(
    () => parameters.filter((p) => p.dataType !== 'BOOLEAN' && p.dataType !== 'YES_NO' && p.kind !== 'CHECKLIST' && getParamMin(p) == null && getParamMax(p) == null),
    [parameters],
  );

  const setCellDraft = (pieceOperationId: string, paramId: string, value: unknown) => {
    setDrafts((prev) => ({
      ...prev,
      [pieceOperationId]: { ...(prev[pieceOperationId] || {}), [paramId]: value },
    }));
  };

  const getCellValue = (row: OpRow, param: ParamDef): string | boolean | undefined => {
    const draft = drafts[row.pieceOperationId]?.[param.parameterId];
    if (draft !== undefined) {
      if (isBoolType(param.dataType)) return draft === '' || draft === null ? undefined : Boolean(draft);
      return String(draft);
    }
    const existing = row.cells.find((c) => c.stepParameterId === param.parameterId);
    if (!existing) return isBoolType(param.dataType) ? undefined : '';
    if (isBoolType(param.dataType)) return existing.valBool === true || existing.valBool === false ? existing.valBool : undefined;
    if (param.dataType === 'SINGLE_SELECT') return existing.valOptionCode ?? '';
    if (existing.valNumeric != null) return String(existing.valNumeric);
    return existing.valText ?? '';
  };

  const isBlankValue = (val: string | boolean | undefined, param: ParamDef): boolean => {
    if (isBoolType(param.dataType)) return val !== true && val !== false;
    return val === undefined || String(val).trim() === '';
  };

  const handleSaveDraft = async () => {
    if (!entryId) return;
    setError(null);
    setMessage(null);
    setSkippedList([]);
    try {
      const payloadRows = rows
        .filter((r) => !SAVED_LOCKED_STATUSES.has(r.status) && drafts[r.pieceOperationId])
        .map((r) => ({
          pieceOperationId: r.pieceOperationId,
          version: r.version,
          cells: Object.entries(drafts[r.pieceOperationId] || {}).map(([stepParameterId, value]) => ({
            stepParameterId,
            value,
          })),
        }));
      if (payloadRows.length === 0) {
        setMessage('No unsaved draft changes.');
        return;
      }
      const res = await executionApi.saveOperatorGrid(entryId, payloadRows);
      setMessage(`Saved drafts for ${res.savedRowCount} piece(s), ${res.savedCellCount} cell(s). Still editable.`);
      setDrafts({});
      await loadGrid();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Save all drafts failed');
    }
  };

  const handleSaveDraftPiece = async (row: OpRow) => {
    if (!entryId) return;
    setError(null);
    setMessage(null);
    setSkippedList([]);
    const pieceDraft = drafts[row.pieceOperationId];
    if (!pieceDraft || Object.keys(pieceDraft).length === 0) {
      setMessage(`No unsaved changes for ${row.serialNumber}.`);
      return;
    }
    setSavingPieceId(row.pieceOperationId);
    try {
      await executionApi.saveOperatorGrid(entryId, [
        {
          pieceOperationId: row.pieceOperationId,
          version: row.version,
          cells: Object.entries(pieceDraft).map(([stepParameterId, value]) => ({
            stepParameterId,
            value,
          })),
        },
      ]);
      setDrafts((prev) => {
        const next = { ...prev };
        delete next[row.pieceOperationId];
        return next;
      });
      setMessage(`Draft saved for ${row.serialNumber}. Stage unchanged and still editable.`);
      await loadGrid();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Save draft failed');
    } finally {
      setSavingPieceId(null);
    }
  };

  const handleConfirmSavePiece = async (row: OpRow) => {
    if (!entryId) return;
    setConfirmPiece(null);
    setError(null);
    setMessage(null);
    setSkippedList([]);
    const blanks = parameters
      .filter((p) => isBlankValue(getCellValue(row, p), p))
      .map((p) => getParamLabel(p));
    if (blanks.length > 0) {
      setError(`Cannot submit piece ${row.serialNumber}: blank field(s): ${blanks.join(', ')}`);
      return;
    }
    setSavingPieceId(row.pieceOperationId);
    try {
      const pieceDraft = drafts[row.pieceOperationId];
      let freshVersion = row.version;
      if (pieceDraft && Object.keys(pieceDraft).length > 0) {
        await executionApi.saveOperatorGrid(entryId, [
          {
            pieceOperationId: row.pieceOperationId,
            version: row.version,
            cells: Object.entries(pieceDraft).map(([stepParameterId, value]) => ({
              stepParameterId,
              value,
            })),
          },
        ]);
        setDrafts((prev) => {
          const next = { ...prev };
          delete next[row.pieceOperationId];
          return next;
        });
        const freshGrid = await executionApi.getOperatorGrid(entryId);
        const freshRow = (freshGrid.rows || []).find((fr) => fr.pieceOperationId === row.pieceOperationId);
        if (freshRow) freshVersion = freshRow.version;
      }
      await executionApi.submitOperatorOperations(
        entryId,
        [{ pieceOperationId: row.pieceOperationId, version: freshVersion }],
        crypto.randomUUID(),
      );
      setMessage(`Submitted ${row.serialNumber} to QC Pending. Now locked.`);
      await loadGrid();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Submit failed');
    } finally {
      setSavingPieceId(null);
    }
  };

  const unlockedRows = useMemo(
    () => rows.filter((r) => !SAVED_LOCKED_STATUSES.has(r.status)),
    [rows],
  );

  const handleConfirmSaveAll = async () => {
    if (!entryId || unlockedRows.length === 0) return;
    setConfirmSaveAll(false);
    setError(null);
    setMessage(null);
    setSkippedList([]);
    setSavingAll(true);
    try {
      const draftPayload = unlockedRows
        .filter((r) => Object.keys(drafts[r.pieceOperationId] || {}).length > 0)
        .map((r) => ({
          pieceOperationId: r.pieceOperationId,
          version: r.version,
          cells: Object.entries(drafts[r.pieceOperationId] || {}).map(([stepParameterId, value]) => ({
            stepParameterId,
            value,
          })),
        }));
      if (draftPayload.length > 0) {
        await executionApi.saveOperatorGrid(entryId, draftPayload);
        setDrafts({});
      }
      const freshGrid = await executionApi.getOperatorGrid(entryId);
      const submitItems = unlockedRows.map((r) => {
        const freshRow = (freshGrid.rows || []).find((fr) => fr.pieceOperationId === r.pieceOperationId);
        return { pieceOperationId: r.pieceOperationId, version: freshRow ? freshRow.version : r.version };
      });
      // For single-piece Submit All, still skip cleanly if blank instead of throwing
      if (submitItems.length === 1) {
        const onlyRow = unlockedRows[0]!;
        const freshRow = (freshGrid.rows || []).find((fr) => fr.pieceOperationId === onlyRow.pieceOperationId);
        const blanks = parameters
          .filter((p) => {
            const c = freshRow?.cells?.find((cc) => cc.stepParameterId === p.parameterId);
            if (!c) return true;
            if (p.dataType === 'BOOLEAN' || p.dataType === 'YES_NO') return c.valBool !== true && c.valBool !== false;
            if (p.dataType === 'SINGLE_SELECT') return !c.valOptionCode || c.valOptionCode.trim() === '';
            return c.valNumeric == null && (c.valText == null || c.valText.trim() === '');
          })
          .map((p) => getParamLabel(p));
        if (blanks.length > 0) {
          setMessage('Submitted 0 piece(s). Skipped: 1.');
          setSkippedList([{ serialNumber: onlyRow.serialNumber, reason: `Blank field(s): ${blanks.join(', ')}` }]);
          await loadGrid();
          return;
        }
      }
      const res = await executionApi.submitOperatorOperations(entryId, submitItems, crypto.randomUUID());
      setMessage(`Submitted ${res.submittedCount} piece(s) to QC Pending. Skipped: ${res.incompleteCount}.`);
      setSkippedList(
        (res.incompletePieces || []).map((inc) => ({
          serialNumber: inc.serialNumber,
          reason: `Blank field(s): ${inc.missingRequiredParameters.map((m) => m.name || m.code).join(', ')}`,
        })),
      );
      await loadGrid();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Submit All failed');
    } finally {
      setSavingAll(false);
    }
  };

  return (
    <div className="p-6 space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">Operator Operation</h1>
          {headerMeta.scNumber && (
            <div className="mt-1 flex flex-wrap gap-3 text-xs text-slate-700">
              <span><strong>SC:</strong> <span className="font-mono">{headerMeta.scNumber}</span></span>
              {headerMeta.poNumber && <span><strong>PO:</strong> <span className="font-mono">{headerMeta.poNumber}</span></span>}
              {headerMeta.productName && <span><strong>Product:</strong> {headerMeta.productName}</span>}
              {headerMeta.operationName && <span><strong>Operation:</strong> {headerMeta.operationName}</span>}
              {headerMeta.entryQuantity != null && <span><strong>Qty:</strong> {headerMeta.entryQuantity}</span>}
            </div>
          )}
          <p className="text-sm text-slate-500">
            Enter Checklist, Tolerance, and Parameter values. Out-of-tolerance values warn only and never block submit.
          </p>
        </div>
        <div className="flex gap-2">
          <button
            type="button"
            disabled={unlockedRows.length === 0 || savingAll || savingPieceId !== null}
            onClick={() => void handleSaveDraft()}
            className="px-4 py-2 rounded bg-slate-800 text-white text-sm font-semibold disabled:opacity-50 disabled:cursor-not-allowed"
          >
            Save All Drafts
          </button>
          <button
            type="button"
            disabled={unlockedRows.length === 0 || savingAll || savingPieceId !== null}
            onClick={() => setConfirmSaveAll(true)}
            className="px-4 py-2 rounded bg-emerald-600 text-white text-sm font-semibold hover:bg-emerald-500 disabled:opacity-50 disabled:cursor-not-allowed"
          >
            {savingAll ? 'Submitting...' : `Submit All (${unlockedRows.length})`}
          </button>
        </div>
      </div>

      {!entryId && <div className="p-3 rounded bg-amber-50 border border-amber-200 text-amber-800 text-sm">Open a job from My Work to load its grid.</div>}
      {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
      {message && <div className="p-3 rounded bg-emerald-50 border border-emerald-200 text-emerald-700 text-sm">{message}</div>}
      {skippedList.length > 0 && (
        <div className="p-3 rounded bg-amber-50 border border-amber-300 text-amber-900 text-xs space-y-1">
          <div className="font-semibold">Skipped piece(s) ({skippedList.length}):</div>
          <ul className="list-disc pl-5 space-y-0.5">
            {skippedList.map((s) => (
              <li key={s.serialNumber}>
                <span className="font-mono font-semibold">{s.serialNumber}</span> — {s.reason}
              </li>
            ))}
          </ul>
        </div>
      )}

      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6 items-start">
        <div className="bg-white rounded border border-slate-200 p-4 space-y-3">
          <h2 className="text-sm font-semibold text-slate-800">Product &amp; SC Drawings ({drawings.length})</h2>
          {drawingsError && (
            <div className="p-2 text-xs text-red-700 bg-red-50 rounded border border-red-200">
              Could not load drawings: {drawingsError}
            </div>
          )}
          {drawings.length === 0 ? (
            <div className="p-4 text-sm text-slate-500 bg-slate-50 rounded border border-dashed border-slate-300">
              No diagram uploaded
            </div>
          ) : (
            <div className="space-y-3">
              {drawings.map((d, idx) => {
                const isLatest = d.is_latest === true || idx === 0;
                const isPdf = (d.content_type || '').toLowerCase().includes('pdf') || d.file_name.toLowerCase().endsWith('.pdf');
                return (
                  <div key={`${d.id}-${d.version_no ?? idx}`} className="border rounded p-2 space-y-2">
                    <div className="flex items-center justify-between gap-2 text-xs">
                      <span className="font-medium text-slate-700 truncate">{d.file_name}</span>
                      <div className="flex items-center gap-1 shrink-0">
                        {d.version_no != null && (
                          <span className="px-1.5 py-0.5 rounded bg-slate-100 text-slate-700">v{d.version_no}</span>
                        )}
                        {isLatest && (
                          <span className="px-1.5 py-0.5 rounded bg-emerald-600 text-white font-semibold">Latest</span>
                        )}
                      </div>
                    </div>
                    <AuthenticatedDrawingFrame
                      downloadUrl={d.download_url}
                      fileName={d.file_name}
                      isPdf={isPdf}
                    />
                  </div>
                );
              })}
            </div>
          )}
        </div>

        <div className="space-y-4">
          {loading ? (
            <div className="p-6 text-sm text-slate-500 bg-white rounded border">Loading operation...</div>
          ) : rows.length === 0 ? (
            <div className="p-6 text-sm text-slate-500 bg-white rounded border">No opened piece operations in this job.</div>
          ) : (
            rows.map((row, idx) => {
              const locked = SAVED_LOCKED_STATUSES.has(row.status);
              const isSaving = savingPieceId === row.pieceOperationId;
              const qtyLabel = headerMeta.productName
                ? `${headerMeta.productName} — ${formatOrdinal(idx + 1)}`
                : formatOrdinal(idx + 1);
              return (
                <div key={row.pieceOperationId} className="bg-white rounded-lg border border-slate-200 p-5 space-y-4">
                  <div className="flex flex-wrap items-center justify-between gap-2 border-b pb-3">
                    <div>
                      <div className="text-base font-semibold text-slate-900">{qtyLabel}</div>
                      <div className="text-xs font-mono text-slate-500 mt-0.5">{row.serialNumber}</div>
                    </div>
                    <div className="flex items-center gap-2">
                      {hasSavedOperatorDraft(row) && (
                        <span className="px-2.5 py-1 text-xs font-semibold rounded bg-sky-100 text-sky-800 border border-sky-300">
                          Draft saved
                        </span>
                      )}
                      {locked ? (
                        <span className="inline-flex items-center gap-1 px-2.5 py-1 text-xs font-semibold rounded bg-amber-100 text-amber-800 border border-amber-300">
                          <span aria-hidden="true">⚠</span> Saved — Cannot be edited
                        </span>
                      ) : (
                        <span className="px-2.5 py-1 text-xs font-medium rounded bg-slate-100 text-slate-700">{row.status}</span>
                      )}
                    </div>
                  </div>

                  {checklistParams.length > 0 && (
                    <div>
                      <h3 className="text-xs font-semibold uppercase tracking-wide text-slate-500 mb-2">Checklist Values</h3>
                      <div className="space-y-3">
                        {checklistParams.map((p) => {
                          const val = getCellValue(row, p);
                          return (
                            <div key={p.parameterId} className="border rounded-lg p-3 space-y-2 bg-slate-50/40">
                              <div className="flex items-center justify-between gap-2">
                                <div>
                                  <div className="flex flex-wrap items-center gap-2">
                                    <span className="text-sm font-semibold text-slate-800">{getParamLabel(p)}</span>
                                    <span className="px-1.5 py-0.5 rounded text-[10px] font-semibold uppercase tracking-wide bg-indigo-50 text-indigo-700 border border-indigo-200">
                                      {getParamTypeLabel(p.dataType)}
                                    </span>
                                  </div>
                                  {p.description && <div className="text-xs text-slate-500 mt-0.5">{p.description}</div>}
                                </div>
                                <div className="flex items-center gap-4 shrink-0">
                                  <label className="flex items-center gap-1.5 text-sm cursor-pointer">
                                    <input
                                      type="radio"
                                      disabled={locked}
                                      name={`chk-${row.pieceOperationId}-${p.parameterId}`}
                                      checked={val === true}
                                      onChange={() => setCellDraft(row.pieceOperationId, p.parameterId, true)}
                                    />
                                    <span>Yes</span>
                                  </label>
                                  <label className="flex items-center gap-1.5 text-sm cursor-pointer">
                                    <input
                                      type="radio"
                                      disabled={locked}
                                      name={`chk-${row.pieceOperationId}-${p.parameterId}`}
                                      checked={val === false}
                                      onChange={() => setCellDraft(row.pieceOperationId, p.parameterId, false)}
                                    />
                                    <span>No</span>
                                  </label>
                                </div>
                              </div>
                            </div>
                          );
                        })}
                      </div>
                    </div>
                  )}

                  {toleranceParams.length > 0 && (
                    <div>
                      <h3 className="text-xs font-semibold uppercase tracking-wide text-slate-500 mb-2">Dynamic Values (Tolerance)</h3>
                      <div className="space-y-3">
                        {toleranceParams.map((p) => {
                          const valStr = String(getCellValue(row, p) ?? '');
                          const num = valStr !== '' ? Number(valStr) : NaN;
                          const minVal = getParamMin(p);
                          const maxVal = getParamMax(p);
                          const targetVal = getParamTarget(p);
                          const outOfTol =
                            !Number.isNaN(num) &&
                            ((minVal != null && num < minVal) || (maxVal != null && num > maxVal));
                          return (
                            <div key={p.parameterId} className="border rounded-lg p-3 space-y-2 bg-slate-50/40">
                              <div className="flex flex-wrap items-start justify-between gap-2">
                                <div>
                                  <div className="text-sm font-semibold text-slate-800">
                                    {getParamLabel(p)}
                                    {p.unit ? ` (${p.unit})` : ''}
                                  </div>
                                  {p.description && <div className="text-xs text-slate-500 mt-0.5">{p.description}</div>}
                                </div>
                                <div className="text-xs font-mono text-slate-700 bg-white border rounded px-2 py-1">
                                  Min: {minVal ?? '-'} | Max: {maxVal ?? '-'} | Target: {targetVal ?? '-'}
                                </div>
                              </div>
                              <input
                                type="number"
                                step="any"
                                disabled={locked}
                                value={valStr}
                                onChange={(e) => {
                                  const raw = e.target.value;
                                  setCellDraft(row.pieceOperationId, p.parameterId, raw !== '' ? Number(raw) : '');
                                }}
                                className="w-full border border-slate-300 rounded-md px-3 py-2.5 text-base bg-white disabled:bg-slate-100 disabled:text-slate-500"
                              />
                              {outOfTol && (
                                <div className="text-xs text-amber-600 font-medium">Warning: outside tolerance</div>
                              )}
                            </div>
                          );
                        })}
                      </div>
                    </div>
                  )}

                  {otherParams.length > 0 && (
                    <div>
                      <h3 className="text-xs font-semibold uppercase tracking-wide text-slate-500 mb-2">Static Values (Parameters)</h3>
                      <div className="space-y-3">
                        {otherParams.map((p) => {
                          const isSelect = p.dataType === 'SINGLE_SELECT';
                          const selectOptions = isSelect ? getParamOptions(p) : [];
                          const isNum = isNumericType(p.dataType);
                          const currentVal = String(getCellValue(row, p) ?? '');
                          return (
                            <div key={p.parameterId} className="border rounded-lg p-3 space-y-2 bg-slate-50/40">
                              <div>
                                <div className="flex flex-wrap items-center gap-2">
                                  <span className="text-sm font-semibold text-slate-800">
                                    {getParamLabel(p)}
                                    {p.unit ? ` (${p.unit})` : ''}
                                  </span>
                                  <span className="px-1.5 py-0.5 rounded text-[10px] font-semibold uppercase tracking-wide bg-indigo-50 text-indigo-700 border border-indigo-200">
                                    {getParamTypeLabel(p.dataType)}
                                  </span>
                                </div>
                                {p.description && <div className="text-xs text-slate-500 mt-0.5">{p.description}</div>}
                              </div>
                              {isSelect ? (
                                <select
                                  disabled={locked}
                                  value={currentVal}
                                  onChange={(e) => setCellDraft(row.pieceOperationId, p.parameterId, e.target.value)}
                                  className="w-full border border-slate-300 rounded-md px-3 py-2.5 text-base bg-white disabled:bg-slate-100 disabled:text-slate-500"
                                >
                                  <option value="">-- Select option --</option>
                                  {selectOptions.map((opt) => (
                                    <option key={opt.code} value={opt.code}>
                                      {opt.label}
                                    </option>
                                  ))}
                                </select>
                              ) : (
                                <input
                                  type={isNum ? 'number' : 'text'}
                                  step={isNum ? 'any' : undefined}
                                  disabled={locked}
                                  value={currentVal}
                                  onChange={(e) => {
                                    const raw = e.target.value;
                                    setCellDraft(row.pieceOperationId, p.parameterId, isNum && raw !== '' ? Number(raw) : raw);
                                  }}
                                  className="w-full border border-slate-300 rounded-md px-3 py-2.5 text-base bg-white disabled:bg-slate-100 disabled:text-slate-500"
                                />
                              )}
                            </div>
                          );
                        })}
                      </div>
                    </div>
                  )}

                  <div className="flex items-center justify-end gap-2 pt-2 border-t">
                    <button
                      type="button"
                      disabled={locked || isSaving || savingAll}
                      onClick={() => void handleSaveDraftPiece(row)}
                      className="px-4 py-2 rounded-md border border-slate-300 bg-white text-slate-800 text-sm font-semibold hover:bg-slate-50 disabled:opacity-50 disabled:cursor-not-allowed"
                    >
                      Save Draft
                    </button>
                    <button
                      type="button"
                      disabled={locked || isSaving || savingAll}
                      onClick={() => setConfirmPiece(row)}
                      className="px-5 py-2 rounded-md bg-emerald-600 text-white text-sm font-semibold hover:bg-emerald-500 disabled:opacity-50 disabled:cursor-not-allowed"
                    >
                      {locked ? 'Submitted' : isSaving ? 'Submitting...' : 'Submit'}
                    </button>
                  </div>
                </div>
              );
            })
          )}
        </div>
      </div>

      {confirmPiece && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4">
          <div className="bg-white rounded-lg shadow-xl max-w-md w-full p-6 space-y-4">
            <h2 className="text-lg font-semibold text-slate-900">Confirm Submit</h2>
            <p className="text-sm text-slate-600">
              Once submitted to QC Pending, <strong>{confirmPiece.serialNumber}</strong> cannot be edited. Continue?
            </p>
            <div className="flex justify-end gap-2">
              <button onClick={() => setConfirmPiece(null)} className="px-4 py-2 rounded border text-sm">
                Cancel
              </button>
              <button
                onClick={() => void handleConfirmSavePiece(confirmPiece)}
                className="px-4 py-2 rounded bg-emerald-600 text-white text-sm font-semibold"
              >
                Submit &amp; Lock
              </button>
            </div>
          </div>
        </div>
      )}
      {confirmSaveAll && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4">
          <div className="bg-white rounded-lg shadow-xl max-w-md w-full p-6 space-y-4">
            <h2 className="text-lg font-semibold text-slate-900">Confirm Submit All</h2>
            <p className="text-sm text-slate-600">
              All complete piece(s) among <strong>{unlockedRows.length}</strong> unlocked piece(s) will be submitted to QC Pending and locked. Incomplete pieces will be skipped and listed. Continue?
            </p>
            <div className="flex justify-end gap-2">
              <button onClick={() => setConfirmSaveAll(false)} className="px-4 py-2 rounded border text-sm">
                Cancel
              </button>
              <button
                onClick={() => void handleConfirmSaveAll()}
                className="px-4 py-2 rounded bg-emerald-600 text-white text-sm font-semibold"
              >
                OK, Submit All
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
