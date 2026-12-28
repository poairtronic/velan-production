import { useEffect, useMemo, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import {
  QcGridRow,
  QcOperatorCellValue,
  QcParameterSpec,
  qualityApi,
} from '@/lib/api/types/quality';
import { apiRequest } from '@/lib/api/client';

const LOCKED_STATUSES = new Set(['PASSED', 'FAILED', 'CONCESSION_ACCEPTED', 'BYPASSED', 'CANCELLED']);

const getParamLabel = (p: QcParameterSpec): string =>
  p.name || p.parameterName || p.code || p.parameterCode || 'Parameter';

const getParamMin = (p: QcParameterSpec): number | null | undefined => p.min ?? p.minValue;
const getParamMax = (p: QcParameterSpec): number | null | undefined => p.max ?? p.maxValue;
const getParamTarget = (p: QcParameterSpec): number | null | undefined => p.target ?? p.targetValue;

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

function formatOperatorValue(p: QcParameterSpec, ov?: QcOperatorCellValue | null): string {
  if (!ov) return 'No operator entry';
  if (ov.valNumeric !== null && ov.valNumeric !== undefined) return String(ov.valNumeric);
  if (ov.valBool === true) return 'Yes';
  if (ov.valBool === false) return 'No';
  if (ov.valOptionLabel) return ov.valOptionLabel;
  if (ov.valOptionCode) return ov.valOptionCode;
  if (ov.valText) return ov.valText;
  if (ov.valFileId) return 'File uploaded';
  if (p.dataType === 'YES_NO' || p.dataType === 'BOOLEAN') return 'No operator entry';
  return 'No operator entry';
}

function hasSavedDraft(row: QcGridRow): boolean {
  if (LOCKED_STATUSES.has(row.status) || Boolean(row.qcDecidedAt)) return false;
  if (row.qcRemark && row.qcRemark.trim() !== '') return true;
  return (row.cells || []).some(
    (c) =>
      c.qcValue?.status === 'DRAFT' &&
      (c.qcValue.valNumeric !== null && c.qcValue.valNumeric !== undefined ||
        c.qcValue.valBool !== null && c.qcValue.valBool !== undefined ||
        (c.qcValue.valText !== null && c.qcValue.valText !== undefined && c.qcValue.valText !== '') ||
        c.qcValue.valOptionCode !== null && c.qcValue.valOptionCode !== undefined),
  );
}

export function QcOperationPage() {
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const scProductId = searchParams.get('scProductId') || '';
  const snapshotStepId = searchParams.get('snapshotStepId') || '';

  const [operationKind, setOperationKind] = useState<string>('IN_HOUSE');
  const [parameters, setParameters] = useState<QcParameterSpec[]>([]);
  const [rows, setRows] = useState<QcGridRow[]>([]);
  // Keep raw strings so blank stays blank (never coerced to 0)
  const [qcInputs, setQcInputs] = useState<Record<string, Record<string, string>>>({});
  const [remarks, setRemarks] = useState<Record<string, string>>({});
  const [manualVerdicts, setManualVerdicts] = useState<Record<string, 'PASS' | 'FAIL'>>({});
  const [vendorReturnQcEnabled, setVendorReturnQcEnabled] = useState(false);
  const [dirtyRows, setDirtyRows] = useState<Record<string, boolean>>({});
  const [rowErrors, setRowErrors] = useState<Record<string, string>>({});
  const [savingId, setSavingId] = useState<string | null>(null);
  const [busyAll, setBusyAll] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const [skippedList, setSkippedList] = useState<Array<{ serialNumber: string; reason: string }>>([]);

  const loadGrid = async (resetInputsForIds?: Set<string>) => {
    if (!scProductId || !snapshotStepId) return;
    setLoading(true);
    setError(null);
    try {
      const res = await qualityApi.getQcGrid(scProductId, snapshotStepId);
      setOperationKind(res.operationKind || 'IN_HOUSE');
      const loadedParams = res.parameters || [];
      const loadedRows = res.rows || [];
      setParameters(loadedParams);
      setRows(loadedRows);

      setQcInputs((prev) => {
        const next: Record<string, Record<string, string>> = {};
        for (const r of loadedRows) {
          const forceReset = resetInputsForIds?.has(r.pieceOperationId);
          const locked = LOCKED_STATUSES.has(r.status) || Boolean(r.qcDecidedAt);
          const existingMap: Record<string, string> =
            forceReset || locked ? {} : { ...(prev[r.pieceOperationId] || {}) };
          for (const c of r.cells || []) {
            if (existingMap[c.stepParameterId] === undefined && c.qcValue) {
              if (c.qcValue.valNumeric !== null && c.qcValue.valNumeric !== undefined) {
                existingMap[c.stepParameterId] = String(c.qcValue.valNumeric);
              } else if (c.qcValue.valText) {
                existingMap[c.stepParameterId] = c.qcValue.valText;
              }
            }
          }
          next[r.pieceOperationId] = existingMap;
        }
        return next;
      });
      setRemarks((prev) => {
        const next: Record<string, string> = {};
        for (const r of loadedRows) {
          const forceReset = resetInputsForIds?.has(r.pieceOperationId);
          const locked = LOCKED_STATUSES.has(r.status) || Boolean(r.qcDecidedAt);
          if (!forceReset && !locked && prev[r.pieceOperationId] !== undefined) {
            next[r.pieceOperationId] = prev[r.pieceOperationId] || '';
          } else {
            next[r.pieceOperationId] = r.qcRemark || '';
          }
        }
        return next;
      });
      if (resetInputsForIds && resetInputsForIds.size > 0) {
        setDirtyRows((prev) => {
          const copy = { ...prev };
          for (const id of resetInputsForIds) delete copy[id];
          return copy;
        });
      }
      window.dispatchEvent(new Event('velan:qc-queue-updated'));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to load QC inspection grid');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    void loadGrid();
    void apiRequest<{ returnQcEnabled?: boolean; v2Enabled?: boolean }>('/api/v1/vendor-requests/config')
      .then((cfg) => setVendorReturnQcEnabled(Boolean(cfg?.returnQcEnabled || cfg?.v2Enabled)))
      .catch(() => setVendorReturnQcEnabled(false));
  }, [scProductId, snapshotStepId]);

  const toleranceParams = useMemo(
    () => parameters.filter((p) => p.kind === 'DYNAMIC' && p.dataType === 'NUMERIC'),
    [parameters],
  );
  const viewOnlyParams = useMemo(
    () => parameters.filter((p) => !(p.kind === 'DYNAMIC' && p.dataType === 'NUMERIC')),
    [parameters],
  );
  const isRowLocked = (r: QcGridRow) =>
    LOCKED_STATUSES.has(r.status) ||
    Boolean(r.qcDecidedAt) ||
    (Boolean(r.vendorRouted) && Boolean(r.vendorVerdictStatus) && r.vendorVerdictStatus !== 'CLEARED');

  const unlockedRows = useMemo(
    () => rows.filter((r) => !isRowLocked(r)),
    [rows],
  );

  const isVendor = operationKind === 'VENDOR';
  const hasAnyVendorRouted = useMemo(() => rows.some((r) => r.vendorRouted), [rows]);
  const isBlindVendorScreen = (isVendor && vendorReturnQcEnabled) || (hasAnyVendorRouted && vendorReturnQcEnabled);

  const setInput = (pieceOperationId: string, paramId: string, value: string) => {
    setQcInputs((prev) => ({
      ...prev,
      [pieceOperationId]: { ...(prev[pieceOperationId] || {}), [paramId]: value },
    }));
    setDirtyRows((prev) => ({ ...prev, [pieceOperationId]: true }));
    setRowErrors((prev) => {
      if (!prev[pieceOperationId]) return prev;
      const copy = { ...prev };
      delete copy[pieceOperationId];
      return copy;
    });
  };

  const setRemark = (pieceOperationId: string, value: string) => {
    setRemarks((prev) => ({ ...prev, [pieceOperationId]: value }));
    setDirtyRows((prev) => ({ ...prev, [pieceOperationId]: true }));
    setRowErrors((prev) => {
      if (!prev[pieceOperationId]) return prev;
      const copy = { ...prev };
      delete copy[pieceOperationId];
      return copy;
    });
  };

  const buildDraftPayloadForRow = (
    row: QcGridRow,
  ): { pieceOperationId: string; version: number; cells: Array<{ stepParameterId: string; value: number | null }>; remark: string } | string => {
    const inputs = qcInputs[row.pieceOperationId] || {};
    const cells: Array<{ stepParameterId: string; value: number | null }> = [];
    for (const p of toleranceParams) {
      const raw = (inputs[p.parameterId] ?? '').trim();
      if (raw === '') {
        cells.push({ stepParameterId: p.parameterId, value: null });
        continue;
      }
      const num = Number(raw);
      if (Number.isNaN(num)) {
        return `Invalid number for ${getParamLabel(p)}.`;
      }
      cells.push({ stepParameterId: p.parameterId, value: num });
    }
    return {
      pieceOperationId: row.pieceOperationId,
      version: row.version,
      cells,
      remark: (remarks[row.pieceOperationId] || '').trim(),
    };
  };

  const buildSubmitCellsForRow = (
    row: QcGridRow,
  ): Array<{ stepParameterId: string; value: number }> | string => {
    const inputs = qcInputs[row.pieceOperationId] || {};
    const cells: Array<{ stepParameterId: string; value: number }> = [];
    for (const p of toleranceParams) {
      const raw = (inputs[p.parameterId] ?? '').trim();
      if (raw === '') continue;
      const num = Number(raw);
      if (Number.isNaN(num)) {
        return `Invalid number for ${getParamLabel(p)}.`;
      }
      cells.push({ stepParameterId: p.parameterId, value: num });
    }
    return cells;
  };

  const handleSaveDraftPiece = async (row: QcGridRow) => {
    if (!scProductId || !snapshotStepId) return;
    setError(null);
    setMessage(null);
    setSkippedList([]);
    const built = buildDraftPayloadForRow(row);
    if (typeof built === 'string') {
      setRowErrors((prev) => ({ ...prev, [row.pieceOperationId]: built }));
      return;
    }
    setSavingId(row.pieceOperationId);
    try {
      await qualityApi.saveQcGrid(scProductId, snapshotStepId, [built]);
      setMessage(`Draft saved for ${row.serialNumber}. Stage unchanged and still editable.`);
      await loadGrid(new Set([row.pieceOperationId]));
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Failed to save draft';
      setRowErrors((prev) => ({ ...prev, [row.pieceOperationId]: msg }));
    } finally {
      setSavingId(null);
    }
  };

  const handleSaveAllDrafts = async () => {
    if (!scProductId || !snapshotStepId || unlockedRows.length === 0) return;
    setError(null);
    setMessage(null);
    setSkippedList([]);
    const targetRows = unlockedRows.filter((r) => dirtyRows[r.pieceOperationId]);
    if (targetRows.length === 0) {
      setMessage('No unsaved draft changes.');
      return;
    }
    const payloadRows = [];
    for (const r of targetRows) {
      const built = buildDraftPayloadForRow(r);
      if (typeof built === 'string') {
        setRowErrors((prev) => ({ ...prev, [r.pieceOperationId]: built }));
        setError(`Fix invalid input in ${r.serialNumber}: ${built}`);
        return;
      }
      payloadRows.push(built);
    }
    setBusyAll(true);
    try {
      const res = await qualityApi.saveQcGrid(scProductId, snapshotStepId, payloadRows);
      setMessage(`Saved drafts for ${res.savedRowCount} piece(s). Stages unchanged.`);
      await loadGrid(new Set(targetRows.map((r) => r.pieceOperationId)));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Save all drafts failed');
    } finally {
      setBusyAll(false);
    }
  };

  const handleSubmitPiece = async (row: QcGridRow) => {
    if (!scProductId || !snapshotStepId) return;
    setError(null);
    setMessage(null);
    setSkippedList([]);
    setRowErrors((prev) => {
      const copy = { ...prev };
      delete copy[row.pieceOperationId];
      return copy;
    });

    const remark = (remarks[row.pieceOperationId] || '').trim();
    const cellsOrErr = buildSubmitCellsForRow(row);
    if (typeof cellsOrErr === 'string') {
      setRowErrors((prev) => ({ ...prev, [row.pieceOperationId]: cellsOrErr }));
      return;
    }

    const isNoTolVendor = Boolean(row.vendorRouted && vendorReturnQcEnabled && toleranceParams.length === 0);
    const chosenVerdict = manualVerdicts[row.pieceOperationId];
    if (isNoTolVendor) {
      if (!chosenVerdict) {
        setRowErrors((prev) => ({
          ...prev,
          [row.pieceOperationId]: 'Select Pass or Fail before submitting.',
        }));
        return;
      }
      if (chosenVerdict === 'FAIL' && remark === '') {
        setRowErrors((prev) => ({
          ...prev,
          [row.pieceOperationId]: 'Fail description is required.',
        }));
        return;
      }
    }

    const inputs = qcInputs[row.pieceOperationId] || {};
    const missing: string[] = [];
    let anyOutOfRange = false;
    for (const p of toleranceParams) {
      const raw = (inputs[p.parameterId] ?? '').trim();
      if (raw === '') {
        missing.push(getParamLabel(p));
        continue;
      }
      const num = Number(raw);
      const minVal = getParamMin(p);
      const maxVal = getParamMax(p);
      if ((minVal != null && num < minVal) || (maxVal != null && num > maxVal)) {
        anyOutOfRange = true;
      }
    }
    if (!isNoTolVendor && missing.length > 0) {
      setRowErrors((prev) => ({
        ...prev,
        [row.pieceOperationId]: `Blank tolerance field(s): ${missing.join(', ')}`,
      }));
      return;
    }
    if (!isNoTolVendor && anyOutOfRange && remark === '') {
      setRowErrors((prev) => ({
        ...prev,
        [row.pieceOperationId]: 'Fail description is required because a value is outside Min/Max.',
      }));
      return;
    }

    setSavingId(row.pieceOperationId);
    try {
      const res = await qualityApi.submitQcOperations(
        scProductId,
        snapshotStepId,
        [
          {
            pieceOperationId: row.pieceOperationId,
            version: row.version,
            ...(remark ? { remark } : {}),
            ...(cellsOrErr.length > 0 ? { cells: cellsOrErr } : {}),
            ...(isNoTolVendor && chosenVerdict ? { verdict: chosenVerdict } : {}),
          },
        ],
        crypto.randomUUID(),
      );
      const item = res.submittedPieces?.[0];
      const verdict = item?.status ?? 'SUBMITTED';
      setMessage(`${row.serialNumber} submitted — Verdict: ${verdict} (locked).`);
      await loadGrid(new Set([row.pieceOperationId]));
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Submit failed';
      setRowErrors((prev) => ({ ...prev, [row.pieceOperationId]: msg }));
    } finally {
      setSavingId(null);
    }
  };

  const handleSubmitAll = async () => {
    if (!scProductId || !snapshotStepId || unlockedRows.length === 0) return;
    setError(null);
    setMessage(null);
    setSkippedList([]);

    const payload = [];
    for (const r of unlockedRows) {
      const cellsOrErr = buildSubmitCellsForRow(r);
      if (typeof cellsOrErr === 'string') {
        setRowErrors((prev) => ({ ...prev, [r.pieceOperationId]: cellsOrErr }));
        setError(`Fix invalid input in ${r.serialNumber}: ${cellsOrErr}`);
        return;
      }
      const remark = (remarks[r.pieceOperationId] || '').trim();
      const isNoTolVendor = Boolean(r.vendorRouted && vendorReturnQcEnabled && toleranceParams.length === 0);
      const chosenVerdict = manualVerdicts[r.pieceOperationId];
      payload.push({
        pieceOperationId: r.pieceOperationId,
        version: r.version,
        ...(remark ? { remark } : {}),
        ...(cellsOrErr.length > 0 ? { cells: cellsOrErr } : {}),
        ...(isNoTolVendor && chosenVerdict ? { verdict: chosenVerdict } : {}),
      });
    }

    setBusyAll(true);
    try {
      const res = await qualityApi.submitQcOperations(
        scProductId,
        snapshotStepId,
        payload,
        crypto.randomUUID(),
      );
      const submittedSummary = (res.submittedPieces || [])
        .map((s) => `${s.serialNumber}: ${s.status}`)
        .join(', ');
      setMessage(
        `Submitted ${res.submittedCount} piece(s)${submittedSummary ? ` (${submittedSummary})` : ''}. Skipped: ${res.incompleteCount}.`,
      );
      const skipped = (res.incompletePieces || []).map((inc) => ({
        serialNumber: inc.serialNumber,
        reason:
          inc.reason ||
          (inc.missingRequiredParameters?.length
            ? `Blank field(s): ${inc.missingRequiredParameters.map((m) => m.name || m.code).join(', ')}`
            : inc.predictedOutcome),
      }));
      setSkippedList(skipped);
      const resetIds = new Set((res.submittedPieces || []).map((s) => s.pieceOperationId));
      await loadGrid(resetIds);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Submit All failed');
    } finally {
      setBusyAll(false);
    }
  };

  if (isVendor && !vendorReturnQcEnabled) {
    return (
      <div className="p-6 space-y-6">
        <div className="flex items-center justify-between">
          <div>
            <h1 className="text-2xl font-semibold text-slate-900">Vendor QC Inspection Grid</h1>
            <p className="text-sm text-slate-500">Vendor/DC QC flow is unchanged.</p>
          </div>
          <button
            type="button"
            onClick={() => navigate('/quality/qc-queue')}
            className="px-4 py-2 rounded border border-slate-300 text-sm text-slate-700 hover:bg-slate-50"
          >
            Back to QC Queue
          </button>
        </div>
        {error && <div className="p-3 rounded bg-red-50 border border-red-200 text-red-700 text-sm">{error}</div>}
        <div className="p-6 bg-white rounded border text-sm text-slate-500">
          {rows.length === 0 ? 'No claimed vendor QC pieces in this step.' : `${rows.length} vendor piece(s) loaded.`}
        </div>
      </div>
    );
  }

  return (
    <div className="p-6 space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold text-slate-900">QC Inspection</h1>
          <p className="text-sm text-slate-500">
            Enter tolerance values and Submit. Verdict is derived automatically (within Min/Max or no tolerance fields → PASS; outside Min/Max → FAIL with mandatory description).
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <button
            type="button"
            onClick={() => navigate('/quality/qc-queue')}
            className="px-3 py-2 rounded border border-slate-300 text-sm text-slate-700 hover:bg-slate-50"
          >
            Back to QC Queue
          </button>
          <button
            type="button"
            disabled={unlockedRows.length === 0 || busyAll || savingId !== null}
            onClick={() => void handleSaveAllDrafts()}
            className="px-4 py-2 rounded bg-slate-800 text-white text-sm font-semibold hover:bg-slate-700 disabled:opacity-50 disabled:cursor-not-allowed"
          >
            Save All Drafts
          </button>
          <button
            type="button"
            disabled={unlockedRows.length === 0 || busyAll || savingId !== null}
            onClick={() => void handleSubmitAll()}
            className="px-4 py-2 rounded bg-indigo-600 text-white text-sm font-semibold hover:bg-indigo-500 disabled:opacity-50 disabled:cursor-not-allowed"
          >
            {busyAll ? 'Working...' : `Submit All (${unlockedRows.length})`}
          </button>
          <button
            type="button"
            onClick={() => void loadGrid()}
            className="px-3 py-2 rounded border border-slate-300 text-sm text-slate-700 hover:bg-slate-50"
          >
            Refresh
          </button>
        </div>
      </div>

      {(!scProductId || !snapshotStepId) && (
        <div className="p-3 rounded bg-amber-50 border border-amber-200 text-amber-800 text-sm">
          Select an operation from QC Queue or My Work to inspect.
        </div>
      )}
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

      {loading && rows.length === 0 ? (
        <div className="p-6 bg-white rounded border border-slate-200 text-sm text-slate-500">Loading QC inspection...</div>
      ) : rows.length === 0 ? (
        <div className="p-6 bg-white rounded border border-slate-200 text-sm text-slate-500">
          No QC pieces found for this operation.
        </div>
      ) : (
        <div className="space-y-4">
          {rows.map((row) => {
            const locked = isRowLocked(row);
            const draftSaved = hasSavedDraft(row);
            const isSaving = savingId === row.pieceOperationId;
            const inputs = qcInputs[row.pieceOperationId] || {};
            const remark = remarks[row.pieceOperationId] || '';
            const cellByParam = new Map((row.cells || []).map((c) => [c.stepParameterId, c]));
            const isNoTolVendor = Boolean(row.vendorRouted && vendorReturnQcEnabled && toleranceParams.length === 0);
            const chosenVerdict = manualVerdicts[row.pieceOperationId];

            const anyQcOutOfRange = toleranceParams.some((p) => {
              const raw = (inputs[p.parameterId] ?? '').trim();
              if (raw === '') return false;
              const num = Number(raw);
              if (Number.isNaN(num)) return false;
              const minVal = getParamMin(p);
              const maxVal = getParamMax(p);
              return (minVal != null && num < minVal) || (maxVal != null && num > maxVal);
            });

            return (
              <div
                key={row.pieceOperationId}
                className={`rounded-lg border p-5 space-y-4 ${
                  locked ? 'bg-slate-50 border-slate-300' : 'bg-white border-slate-200'
                }`}
              >
                <div className="flex flex-wrap items-center justify-between gap-2 border-b pb-3">
                  <div>
                    <div className="font-mono text-base font-semibold text-slate-900">
                      {row.serialNumber}
                      {row.vendorRouted && (
                        <span className="ml-2 px-2 py-0.5 rounded text-[11px] font-sans font-semibold bg-indigo-100 text-indigo-800">
                          Vendor {row.verificationMode || ''}
                        </span>
                      )}
                    </div>
                    {row.vendorName && (
                      <div className="text-xs text-slate-600 mt-0.5">
                        Vendor: {row.vendorName}{row.dcNumber ? ` • DC: ${row.dcNumber}` : ''}
                      </div>
                    )}
                    {row.qcAssignedToName && (
                      <div className="text-xs text-indigo-700 mt-0.5">Assigned to: {row.qcAssignedToName}</div>
                    )}
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    {row.differsFromRm && (
                      <span className="px-2 py-0.5 rounded text-xs font-semibold bg-amber-100 text-amber-800 border border-amber-300">
                        Differs from RM
                      </span>
                    )}
                    {row.vendorVerdictStatus === 'WAITING_RM' && (
                      <span className="px-2.5 py-1 rounded text-xs font-semibold bg-sky-100 text-sky-800 border border-sky-300">
                        Waiting for RM verdict ({row.vendorVerdict})
                      </span>
                    )}
                    {row.vendorVerdictStatus === 'DUAL_MISMATCH' && (
                      <span className="px-2.5 py-1 rounded text-xs font-semibold bg-rose-100 text-rose-800 border border-rose-300">
                        DUAL mismatch — held for Admin ({row.vendorVerdict})
                      </span>
                    )}
                    {draftSaved && (
                      <span className="px-2.5 py-1 rounded text-xs font-semibold bg-sky-100 text-sky-800 border border-sky-300">
                        Draft saved
                      </span>
                    )}
                    {locked ? (
                      <span
                        className={`px-2.5 py-1 rounded text-xs font-bold ${
                          row.status === 'PASSED'
                            ? 'bg-emerald-100 text-emerald-800 border border-emerald-300'
                            : row.vendorVerdictStatus === 'WAITING_RM'
                              ? 'bg-sky-100 text-sky-800 border border-sky-300'
                              : 'bg-rose-100 text-rose-800 border border-rose-300'
                        }`}
                      >
                        {row.vendorVerdictStatus === 'WAITING_RM' || row.vendorVerdictStatus === 'DUAL_MISMATCH'
                          ? `${row.vendorVerdictStatus} — Locked`
                          : `${row.status} — Locked`}
                      </span>
                    ) : (
                      <span className="px-2.5 py-1 rounded text-xs font-semibold bg-amber-100 text-amber-800 border border-amber-300">
                        {row.status}
                      </span>
                    )}
                  </div>
                </div>

                {!isBlindVendorScreen && !row.vendorRouted && viewOnlyParams.length > 0 && (
                  <div>
                    <h3 className="text-xs font-semibold uppercase tracking-wide text-slate-500 mb-2">
                      Operator Static Values &amp; Checklists (View-Only)
                    </h3>
                    <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-2">
                      {viewOnlyParams.map((p) => {
                        const cell = cellByParam.get(p.parameterId);
                        const opText = formatOperatorValue(p, cell?.operatorValue);
                        return (
                          <div
                            key={p.parameterId}
                            className="rounded border border-slate-200 bg-slate-50 px-3 py-2 text-xs"
                          >
                            <div className="flex flex-wrap items-center gap-1.5 font-semibold text-slate-700">
                              <span>
                                {getParamLabel(p)}
                                {p.unit ? ` (${p.unit})` : ''}
                              </span>
                              <span className="px-1.5 py-0.5 rounded text-[10px] font-semibold uppercase tracking-wide bg-indigo-50 text-indigo-700 border border-indigo-200">
                                {getParamTypeLabel(p.dataType)}
                              </span>
                            </div>
                            <div className="text-slate-600 mt-0.5">{opText}</div>
                          </div>
                        );
                      })}
                    </div>
                  </div>
                )}

                {toleranceParams.length === 0 ? (
                  isNoTolVendor ? (
                    <div className="rounded border border-slate-200 bg-slate-50 px-4 py-3 space-y-2">
                      <div className="text-xs font-semibold text-slate-700">
                        No tolerance fields configured — select verdict (Fail requires description):
                      </div>
                      <div className="flex items-center gap-2">
                        <button
                          type="button"
                          disabled={locked || isSaving || busyAll}
                          onClick={() => {
                            setManualVerdicts((prev) => ({ ...prev, [row.pieceOperationId]: 'PASS' }));
                            setRowErrors((prev) => {
                              const c = { ...prev };
                              delete c[row.pieceOperationId];
                              return c;
                            });
                          }}
                          className={`px-4 py-2 rounded text-sm font-semibold border disabled:opacity-50 ${
                            chosenVerdict === 'PASS'
                              ? 'bg-emerald-600 text-white border-emerald-600'
                              : 'bg-white text-emerald-700 border-emerald-300 hover:bg-emerald-50'
                          }`}
                        >
                          Pass
                        </button>
                        <button
                          type="button"
                          disabled={locked || isSaving || busyAll}
                          onClick={() => {
                            setManualVerdicts((prev) => ({ ...prev, [row.pieceOperationId]: 'FAIL' }));
                            setRowErrors((prev) => {
                              const c = { ...prev };
                              delete c[row.pieceOperationId];
                              return c;
                            });
                          }}
                          className={`px-4 py-2 rounded text-sm font-semibold border disabled:opacity-50 ${
                            chosenVerdict === 'FAIL'
                              ? 'bg-rose-600 text-white border-rose-600'
                              : 'bg-white text-rose-700 border-rose-300 hover:bg-rose-50'
                          }`}
                        >
                          Fail
                        </button>
                      </div>
                    </div>
                  ) : (
                    <div className="rounded border border-dashed border-slate-300 bg-slate-50 px-4 py-3 text-xs text-slate-600">
                      No tolerance fields configured — click <strong>Submit</strong> to complete inspection (PASS).
                    </div>
                  )
                ) : (
                  <div>
                    <h3 className="text-xs font-semibold uppercase tracking-wide text-slate-500 mb-2">
                      Tolerance Inspection
                    </h3>
                    <div className="overflow-x-auto">
                      <table className="min-w-full divide-y divide-slate-200 text-sm border rounded">
                        <thead className="bg-slate-50 text-xs">
                          <tr>
                            <th className="px-3 py-2 text-left">Parameter</th>
                            <th className="px-3 py-2 text-left">Min / Max / Target</th>
                            <th className="px-3 py-2 text-left">Operator Value (Read-Only)</th>
                            <th className="px-3 py-2 text-left">QC Value *</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-slate-200">
                          {toleranceParams.map((p) => {
                            const cell = cellByParam.get(p.parameterId);
                            const opVal = cell?.operatorValue;
                            const opOutOfRange = opVal?.result === 'FAIL' || opVal?.toleranceFlag === 'OUT_OF_TOLERANCE';
                            const rawVal = inputs[p.parameterId] ?? '';
                            const numVal = rawVal.trim() !== '' ? Number(rawVal) : NaN;
                            const minVal = getParamMin(p);
                            const maxVal = getParamMax(p);
                            const targetVal = getParamTarget(p);
                            const qcOutOfRange =
                              !Number.isNaN(numVal) &&
                              ((minVal != null && numVal < minVal) || (maxVal != null && numVal > maxVal));

                            return (
                              <tr key={p.parameterId}>
                                <td className="px-3 py-2 font-medium text-slate-800">
                                  {getParamLabel(p)}
                                  {p.unit ? <span className="text-xs text-slate-500"> ({p.unit})</span> : null}
                                </td>
                                <td className="px-3 py-2 font-mono text-xs text-slate-700">
                                  Min: {minVal ?? '-'} | Max: {maxVal ?? '-'} | Target: {targetVal ?? '-'}
                                </td>
                                <td className="px-3 py-2">
                                  <div className="flex items-center gap-2">
                                    <span className="font-mono text-xs text-slate-800">
                                      {formatOperatorValue(p, opVal)}
                                    </span>
                                    {opOutOfRange && (
                                      <span className="px-1.5 py-0.5 rounded bg-amber-100 text-amber-800 text-[10px] font-semibold">
                                        Out of range
                                      </span>
                                    )}
                                  </div>
                                </td>
                                <td className="px-3 py-2">
                                  <div className="flex items-center gap-2">
                                    <input
                                      type="number"
                                      step="any"
                                      disabled={locked || isSaving || busyAll}
                                      value={rawVal}
                                      placeholder="Enter value"
                                      onChange={(e) => setInput(row.pieceOperationId, p.parameterId, e.target.value)}
                                      className={`border rounded px-2.5 py-1.5 text-sm w-32 bg-white disabled:bg-slate-100 disabled:text-slate-500 ${
                                        qcOutOfRange ? 'border-rose-500 ring-1 ring-rose-400' : 'border-slate-300'
                                      }`}
                                    />
                                    {qcOutOfRange && (
                                      <span className="text-[11px] font-medium text-rose-700">
                                        Outside Min/Max → auto-FAIL (description required)
                                      </span>
                                    )}
                                  </div>
                                </td>
                              </tr>
                            );
                          })}
                        </tbody>
                      </table>
                    </div>
                  </div>
                )}

                <div>
                  <label className="block text-xs font-semibold text-slate-700 mb-1">
                    Description / Fail Reason
                    {(anyQcOutOfRange || (isNoTolVendor && chosenVerdict === 'FAIL')) && !locked && (
                      <span className="ml-2 text-rose-700 font-medium">
                        (Required)
                      </span>
                    )}
                  </label>
                  <textarea
                    rows={2}
                    disabled={locked || isSaving || busyAll}
                    value={remark}
                    placeholder="Optional for in-range PASS. Required if any value is outside Min/Max."
                    onChange={(e) => setRemark(row.pieceOperationId, e.target.value)}
                    className="w-full border border-slate-300 rounded px-3 py-2 text-sm bg-white disabled:bg-slate-100 disabled:text-slate-600"
                  />
                </div>

                {rowErrors[row.pieceOperationId] && (
                  <div className="p-2.5 rounded bg-red-50 border border-red-200 text-red-700 text-xs">
                    {rowErrors[row.pieceOperationId]}
                  </div>
                )}

                <div className="flex flex-wrap items-center justify-end gap-2 pt-2 border-t">
                  <button
                    type="button"
                    disabled={locked || isSaving || busyAll}
                    onClick={() => void handleSaveDraftPiece(row)}
                    className="px-4 py-2 rounded border border-slate-300 bg-white text-slate-800 text-sm font-semibold hover:bg-slate-50 disabled:opacity-50 disabled:cursor-not-allowed"
                  >
                    Save Draft
                  </button>
                  <button
                    type="button"
                    disabled={locked || isSaving || busyAll}
                    onClick={() => void handleSubmitPiece(row)}
                    className="px-4 py-2 rounded bg-emerald-600 text-white text-sm font-semibold hover:bg-emerald-500 disabled:opacity-50 disabled:cursor-not-allowed"
                  >
                    {isSaving ? 'Submitting...' : 'Submit'}
                  </button>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </div>
  );
}
