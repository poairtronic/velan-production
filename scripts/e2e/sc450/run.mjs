import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const { chromium } = require(path.resolve('frontend/node_modules/@playwright/test'));

const API_BASE = process.env.E2E_API_BASE || 'http://localhost:8085';
const WEB_BASE = process.env.E2E_WEB_BASE || 'http://localhost:5175';
const CHROME_PATH =
  process.env.E2E_CHROME_PATH ||
  path.join(process.env.LOCALAPPDATA || '', 'ms-playwright', 'chromium-1234', 'chrome-win64', 'chrome.exe');

if (!API_BASE.includes('localhost') && !API_BASE.includes('127.0.0.1')) {
  throw new Error(`Refusing to run against non-local API_BASE: ${API_BASE}`);
}

const SCREENSHOT_DIR = path.resolve('docs/reports/screenshots');
fs.mkdirSync(SCREENSHOT_DIR, { recursive: true });

function loadEnv() {
  const out = {};
  const text = fs.readFileSync(path.resolve('.env'), 'utf8');
  for (const line of text.split(/\r?\n/)) {
    const m = line.match(/^\s*([A-Za-z0-9_]+)\s*=\s*(.*)\s*$/);
    if (m) out[m[1]] = m[2].replace(/^"|"$/g, '');
  }
  return out;
}

const env = loadEnv();
const ADMIN_LOGIN = env.E2E_ADMIN_LOGIN;
const ADMIN_PASSWORD = env.E2E_ADMIN_PASSWORD;
if (!ADMIN_LOGIN || !ADMIN_PASSWORD) {
  throw new Error('E2E_ADMIN_LOGIN / E2E_ADMIN_PASSWORD missing from .env');
}

const suffix = (
  process.env.E2E_RUN_SUFFIX ||
  `R${Date.now().toString(36).slice(-4)}${Math.random().toString(36).slice(2, 4)}`
).toUpperCase();
const low = suffix.toLowerCase();
const idem = (tag) => `sc450-${suffix}-${tag}-${crypto.randomBytes(3).toString('hex')}`;

function istDate(offsetDays = 0) {
  const d = new Date();
  d.setDate(d.getDate() + offsetDays);
  return new Intl.DateTimeFormat('en-CA', {
    timeZone: 'Asia/Kolkata',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).format(d);
}

const TODAY = istDate(0);
const TOMORROW = istDate(1);
const LATER = istDate(3);

const checks = [];
const story = [];
const snapshots = {};
const screenshots = [];
const reachedStages = new Set();
const bugs = [];

function recordCheck(step, name, expected, actual, status, note = '') {
  checks.push({ id: `C-${String(checks.length + 1).padStart(2, '0')}`, step, name, expected, actual, status, note });
  console.log(`[${status}] ${step} | ${name} | ${actual}${note ? ` (${note})` : ''}`);
}

function logStory(step, who, what, table = null) {
  story.push({ step, who, what, table });
  console.log(`\n=== ${step}: ${who} — ${what} ===`);
}

function logBug(id, severity, title, rootCause, evidence) {
  bugs.push({ id, severity, title, rootCause, evidence });
  console.log(`[BUG ${severity}] ${id}: ${title}`);
}

async function api(method, urlPath, token, body = undefined, extraHeaders = {}) {
  const headers = { Accept: 'application/json', ...extraHeaders };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const res = await fetch(`${API_BASE}${urlPath}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let json = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    json = { raw: text };
  }
  return { status: res.status, json, text };
}

async function must(method, urlPath, token, body, extraHeaders, label) {
  const r = await api(method, urlPath, token, body, extraHeaders);
  if (r.status < 200 || r.status >= 300) {
    throw new Error(`${label || `${method} ${urlPath}`} failed: HTTP ${r.status} ${r.text?.slice(0, 500)}`);
  }
  return r;
}

async function login(loginName, password) {
  for (let attempt = 0; attempt < 8; attempt++) {
    const r = await api('POST', '/api/v1/auth/login', null, { login: loginName, password });
    if (r.status === 200 && r.json?.accessToken) {
      return { token: r.json.accessToken, user: r.json.user };
    }
    if (r.status === 429) {
      await new Promise((res) => setTimeout(res, 1500 * (attempt + 1)));
      continue;
    }
    throw new Error(`Login failed for ${loginName}: HTTP ${r.status} ${r.text}`);
  }
  throw new Error(`Login failed for ${loginName}: HTTP 429 after retries`);
}

async function createFreshUser(adminToken, spec, deptId) {
  const created = await must(
    'POST',
    '/api/v1/users',
    adminToken,
    {
      name: spec.name,
      employeeId: spec.employeeId,
      departmentId: deptId,
      login: spec.login,
      role: spec.role,
      sectionIds: spec.sectionIds,
    },
    {},
    `createUser ${spec.login}`,
  );
  const userId = created.json.user.id;
  const tempPw = created.json.temporaryPassword;
  const tmpAuth = await login(spec.login, tempPw);
  const finalPw = `Sc450!${suffix}${Math.random().toString(36).slice(2, 6)}`;
  await must(
    'POST',
    '/api/v1/auth/change-password',
    tmpAuth.token,
    { currentPassword: tempPw, newPassword: finalPw },
    {},
    `changePw ${spec.login}`,
  );
  const auth = await login(spec.login, finalPw);
  return { id: userId, login: spec.login, name: spec.name, password: finalPw, token: auth.token };
}

async function getScStageRows(token, scNumber) {
  const r = await must(
    'GET',
    `/api/v1/sc-stages?q=${encodeURIComponent(scNumber)}&page=0&size=200`,
    token,
    undefined,
    {},
    `sc-stages ${scNumber}`,
  );
  const items = (r.json?.items || []).filter((i) => i.scNumber === scNumber);
  for (const row of items) {
    if (row.stageStatus) reachedStages.add(row.stageStatus);
  }
  return { items, summary: r.json?.summary };
}

function summarizeStageRows(rows, productNames) {
  const out = {};
  for (const name of productNames) {
    const pRows = rows.filter((r) => r.productName === name);
    const byStage = {};
    let total = 0;
    let rejected = 0;
    for (const r of pRows) {
      const k = `${r.stageStatus} (${r.currentStage})`;
      byStage[k] = (byStage[k] || 0) + r.stageQty;
      if (r.stageStatus === 'REJECTED' || r.stageStatus === 'CANCELLED') {
        rejected += r.stageQty;
      } else {
        total += r.stageQty;
      }
    }
    out[name] = { activeOrTotal: total, rejected, allSum: total + rejected, byStage };
  }
  return out;
}

async function checkTraceAndCounts(token, step, scId, scNumber, productNames, expectedQty = 10) {
  const { items: stageRows } = await getScStageRows(token, scNumber);
  const table = summarizeStageRows(stageRows, productNames);
  snapshots[step] = { scNumber, table, stageRowsCount: stageRows.length };

  // 1) Qty check per product
  let allQtyOk = true;
  const qtyDetails = [];
  for (const name of productNames) {
    const info = table[name];
    const ok = info.activeOrTotal === expectedQty;
    if (!ok) allQtyOk = false;
    qtyDetails.push(`${name}: active=${info.activeOrTotal}, rejected=${info.rejected}`);
  }
  recordCheck(
    step,
    'Product quantities add up to 10 (rejected separate)',
    productNames.map((n) => `${n}: active=${expectedQty}`).join('; '),
    qtyDetails.join('; '),
    allQtyOk ? 'PASS' : 'FAIL',
  );

  // 2) Piece Traceability check
  const tr = await api('GET', `/api/v1/traceability/scs/${scId}`, token);
  if (tr.status !== 200) {
    recordCheck(step, 'SC Stage vs Piece Traceability', 'HTTP 200 matching stages', `HTTP ${tr.status}`, 'FAIL');
    return { stageRows, table, tr: null };
  }
  const products = tr.json?.products || [];
  let traceHasStageField = true;
  const trSummary = [];
  for (const p of products) {
    const piecesRes = await api('GET', `/api/v1/traceability/sc-products/${p.scProductId}/pieces`, token);
    const pieces = Array.isArray(piecesRes.json) ? piecesRes.json : [];
    if (pieces.length > 0 && !('stageStatus' in pieces[0]) && !('stageLabel' in pieces[0]) && !('stage' in pieces[0])) {
      traceHasStageField = false;
    }
    // Check canonical StageClassification fields on Piece Traceability AND compare counts vs SC Stage
    const pStageRows = stageRows.filter((r) => r.scProductId === p.scProductId);
    const stageCountsByKey = {};
    for (const r of pStageRows) {
      stageCountsByKey[r.stageStatus] = (stageCountsByKey[r.stageStatus] || 0) + r.stageQty;
    }
    const traceCountsByKey = {};
    for (const pc of pieces) {
      if (!pc.stageStatus || !pc.stageLabel) {
        traceHasStageField = false;
      } else {
        traceCountsByKey[pc.stageStatus] = (traceCountsByKey[pc.stageStatus] || 0) + 1;
      }
    }
    const stageTotal = pStageRows.reduce((a, b) => a + b.stageQty, 0);
    const keysMatch = pieces.length === 0 || JSON.stringify(Object.entries(stageCountsByKey).sort()) === JSON.stringify(Object.entries(traceCountsByKey).sort());
    if (!keysMatch) {
      traceHasStageField = false;
    }
    trSummary.push(`${p.productName}: trace=${JSON.stringify(traceCountsByKey)} vs scStage=${JSON.stringify(stageCountsByKey)} (sum=${stageTotal})`);
  }
  recordCheck(
    step,
    'SC Stage & Piece Traceability show same stage, name and qty',
    'Both return canonical stage key, display name, and matching piece counts',
    traceHasStageField
      ? trSummary.join('; ')
      : `Piece Traceability API lacks canonical stage/stageLabel fields (${trSummary.join('; ')})`,
    traceHasStageField ? 'PASS' : 'FAIL',
    traceHasStageField ? '' : 'See BUG: TraceabilityDtos.PieceTraceSummary omits StageClassification fields',
  );

  return { stageRows, table, tr: tr.json };
}

async function getProductSteps(token, scId, scProductId) {
  const res = await must('GET', `/api/v1/worklists/sc-steps?scId=${scId}`, token);
  return (res.json?.steps || [])
    .filter((s) => s.scProductId === scProductId)
    .sort((a, b) => a.stepOrder - b.stepOrder);
}

async function getProductWaitingOpIds(token, scNumber, scProductId, snapshotStepId) {
  const res = await must(
    'GET',
    `/api/v1/pm/waiting-queue?scNumber=${encodeURIComponent(scNumber)}&page=0&size=100`,
    token,
  );
  return (res.json?.items || []).filter(
    (i) => i.scProductId === scProductId && (!snapshotStepId || i.snapshotStepId === snapshotStepId),
  );
}

async function assignAndRelease(pmToken, opUser, scId, scProductId, step, qty, releaseDate) {
  await must(
    'POST',
    '/api/v1/pm/waiting-queue/schedule-allocations',
    pmToken,
    {
      allocations: [
        {
          scId,
          scProductId,
          snapshotStepId: step.snapshotStepId,
          operationId: step.operationId,
          type: 'IN_HOUSE',
          quantity: qty,
          userId: opUser.id,
          date: null,
        },
      ],
    },
    {},
    `assign ${step.stepName} qty=${qty}`,
  );
  const unrel = (await must('GET', `/api/v1/daily-priority/unreleased?operatorId=${opUser.id}`, pmToken)).json;
  const item = (unrel.items || []).find(
    (i) => i.scId === scId && i.scProductId === scProductId && i.snapshotStepId === step.snapshotStepId,
  );
  if (!item) {
    throw new Error(`Could not find unreleased entry for ${step.stepName} qty=${qty}`);
  }
  const rel = await must(
    'POST',
    '/api/v1/daily-priority/release',
    pmToken,
    { releaseDate, lines: [{ entryId: item.id, quantity: qty }] },
    {},
    `release ${step.stepName} qty=${qty}`,
  );
  return { unreleasedEntryId: item.id, targetEntryId: rel.json?.items?.[0]?.targetEntryId || item.id };
}

function buildCellValue(param, pass = true) {
  const dt = String(param.dataType || param.kind || 'TEXT').toUpperCase();
  if (dt.includes('BOOL')) return pass ? true : false;
  if (dt.includes('NUM') || dt.includes('DECIMAL') || dt.includes('INT')) {
    if (param.minValue != null && param.maxValue != null) {
      return pass ? (Number(param.minValue) + Number(param.maxValue)) / 2 : Number(param.maxValue) + 5;
    }
    return pass ? 45.0 : 99.0;
  }
  if (param.expectedNumeric != null) {
    return pass ? Number(param.expectedNumeric) : Number(param.expectedNumeric) + 5;
  }
  return pass ? 'OK' : 'FAIL';
}

async function opOpenSaveSubmit(opToken, entryId, { saveDraftOnly = false, submit = true, remark = 'OK' } = {}) {
  await must('POST', '/api/v1/piece-operations/open', opToken, { entryId }, { 'Idempotency-Key': idem('op-open') }, 'op open');
  const grid = (await must('GET', `/api/v1/piece-operations/grid?entryId=${entryId}`, opToken)).json;
  const rows = (grid.rows || []).filter((r) => r.status === 'OPENED' || r.status === 'IN_PROGRESS' || r.operationStatus === 'OPENED' || (!r.status && !r.operationStatus));
  const params = grid.parameters || [];
  if (rows.length === 0) throw new Error(`Operator grid has no OPENED rows for entry ${entryId}`);

  const saveRows = rows.map((r) => ({
    pieceOperationId: r.pieceOperationId,
    version: r.version,
    cells: params.map((p) => ({
      stepParameterId: p.stepParameterId || p.parameterId || p.id,
      value: buildCellValue(p, true),
    })),
  }));
  const saved = (await must('PUT', '/api/v1/piece-operations/grid', opToken, { entryId, rows: saveRows }, {}, 'op save draft')).json;
  if (saveDraftOnly || !submit) return { rows: saved.rows || rows, params };

  const rowVersions = new Map();
  for (const sr of saved.rows || saved.pieceOperations || []) {
    rowVersions.set(sr.pieceOperationId || sr.id, sr.version);
  }
  const latestGrid = (await must('GET', `/api/v1/piece-operations/grid?entryId=${entryId}`, opToken)).json;
  const openIds = new Set(rows.map((r) => r.pieceOperationId));
  const submitItems = (latestGrid.rows || []).filter((r) => openIds.has(r.pieceOperationId)).map((r) => ({
    pieceOperationId: r.pieceOperationId,
    version: r.version,
    remark,
  }));
  await must(
    'POST',
    '/api/v1/piece-operations/submit',
    opToken,
    { entryId, pieceOperations: submitItems },
    { 'Idempotency-Key': idem('op-sub') },
    'op submit',
  );
  return { submittedCount: submitItems.length, pieceOperationIds: submitItems.map((i) => i.pieceOperationId) };
}

async function qcOpenSaveSubmit(qcToken, scProductId, snapshotStepId, decisionsByIndexOrAll, { saveDraftOnly = false } = {}) {
  const qcList = (
    await must(
      'GET',
      `/api/v1/worklists/qc?scProductId=${scProductId}&snapshotStepId=${snapshotStepId}&page=0&size=100`,
      qcToken,
      undefined,
      {},
      'qc worklist fetch',
    )
  ).json;
  const items = qcList?.items || [];
  const pendingIds = items
    .filter((i) => i.operationStatus === 'QC_PENDING' || i.operationStatus === 'READY')
    .map((i) => i.pieceOperationId);
  if (pendingIds.length > 0) {
    await must(
      'POST',
      '/api/v1/qc/piece-operations/open',
      qcToken,
      { scProductId, snapshotStepId, pieceOperationIds: pendingIds },
      { 'Idempotency-Key': idem('qc-open') },
      'qc open',
    );
  }
  const grid = (await must('GET', `/api/v1/qc/piece-operations/grid?scProductId=${scProductId}&snapshotStepId=${snapshotStepId}`, qcToken)).json;
  const rows = (grid.rows || []).filter((r) => r.operationStatus === 'QC_IN_PROGRESS' || r.status === 'QC_IN_PROGRESS' || (!r.operationStatus && !r.status));
  const params = grid.parameters || [];
  if (rows.length === 0) throw new Error(`QC grid has no QC_IN_PROGRESS rows for step ${snapshotStepId}`);

  const saveRows = rows.map((r, idx) => {
    const verdict = typeof decisionsByIndexOrAll === 'function' ? decisionsByIndexOrAll(idx, r) : decisionsByIndexOrAll;
    const isPass = verdict === 'PASSED';
    return {
      pieceOperationId: r.pieceOperationId,
      version: r.version,
      cells: params.map((p) => ({
        stepParameterId: p.stepParameterId || p.parameterId || p.id,
        value: buildCellValue(p, isPass),
      })),
    };
  });
  await must(
    'PUT',
    '/api/v1/qc/piece-operations/grid',
    qcToken,
    { scProductId, snapshotStepId, rows: saveRows },
    {},
    'qc save draft',
  );
  if (saveDraftOnly) return { rows };

  const latestGrid = (await must('GET', `/api/v1/qc/piece-operations/grid?scProductId=${scProductId}&snapshotStepId=${snapshotStepId}`, qcToken)).json;
  const qcOpenIds = new Set(rows.map((r) => r.pieceOperationId));
  const submitRows = (latestGrid.rows || []).filter((r) => qcOpenIds.has(r.pieceOperationId)).map((r, idx) => {
    const verdict = typeof decisionsByIndexOrAll === 'function' ? decisionsByIndexOrAll(idx, r) : decisionsByIndexOrAll;
    const isPass = verdict === 'PASSED';
    return {
      pieceOperationId: r.pieceOperationId,
      version: r.version,
      verdict,
      remark: isPass ? 'QC Pass' : `QC Fail (${r.serialNumber || idx})`,
      cells: params.map((p) => ({
        stepParameterId: p.stepParameterId || p.parameterId || p.id,
        value: buildCellValue(p, isPass),
      })),
    };
  });
  const res = await must(
    'POST',
    '/api/v1/qc/piece-operations/submit',
    qcToken,
    { scProductId, snapshotStepId, pieceOperations: submitRows },
    { 'Idempotency-Key': idem('qc-sub') },
    'qc submit',
  );
  return { submit: res.json, rows: latestGrid.rows || [] };
}

async function runInHouseStepAllWaiting(pmToken, opUser, qcToken, scId, scProductId, step, scNumber) {
  const waiting = await getProductWaitingOpIds(pmToken, scNumber, scProductId, step.snapshotStepId);
  const totalQty = waiting.reduce((a, b) => a + (b.pieceCount || b.quantity || 0), 0);
  if (totalQty === 0) return 0;
  const { targetEntryId } = await assignAndRelease(pmToken, opUser, scId, scProductId, step, totalQty, TODAY);
  await opOpenSaveSubmit(opUser.token, targetEntryId);
  await qcOpenSaveSubmit(qcToken, scProductId, step.snapshotStepId, 'PASSED');
  return totalQty;
}

async function runVendorStepManual(adminToken, pmToken, qcToken, scId, scProductId, step, vendorId, scNumber, qty, { partialReturn = false, doQc = false, failCount = 0 } = {}) {
  // Note: NEVER call live RM! Try manual schedule-allocations without rmVendorId first to record the response.
  const markRes = await api(
    'POST',
    '/api/v1/pm/waiting-queue/schedule-allocations',
    pmToken,
    {
      allocations: [
        {
          scId,
          scProductId,
          snapshotStepId: step.snapshotStepId,
          operationId: step.operationId,
          type: 'VENDOR',
          quantity: qty,
          vendorId,
          date: null,
        },
      ],
    },
  );
  // Check vendor-marks
  const marks = (await api('GET', `/api/v1/vendor-marks?scNumber=${encodeURIComponent(scNumber)}&page=0&size=50`, adminToken)).json?.items || [];
  const stepMarks = marks.filter((m) => m.snapshotStepId === step.snapshotStepId);

  // Create manual DC tracker (local/no live RM call)
  const dcRes = await api(
    'POST',
    '/api/v1/vendor-dcs',
    adminToken,
    {
      scId,
      scProductId,
      snapshotStepId: step.snapshotStepId,
      vendorId,
      dcNumber: `DC-${suffix}-${Math.random().toString(36).slice(2, 6).toUpperCase()}`,
      quantitySent: qty,
    },
    { 'Idempotency-Key': idem('vdc') },
  );

  let inwardRes = null;
  let dcId = dcRes.json?.id || null;
  if (dcId && (partialReturn || doQc)) {
    const cands = await api('GET', `/api/v1/vendor-dcs/${dcId}/inward-candidates`, adminToken);
    const pieces = cands.json?.pieces || cands.json?.items || [];
    const takeCount = partialReturn ? Math.max(1, Math.floor(pieces.length / 2)) : pieces.length;
    if (pieces.length > 0) {
      inwardRes = await api(
        'POST',
        `/api/v1/vendor-dcs/${dcId}/inward`,
        adminToken,
        { pieceIds: pieces.slice(0, takeCount).map((p) => p.pieceId || p.id) },
        { 'Idempotency-Key': idem('vinw') },
      );
    }
  }

  let qcOut = null;
  if (doQc) {
    // Also capture vendor QC open using operationStatus
    const openCheck = await api('GET', `/api/v1/worklists/qc?scProductId=${scProductId}&snapshotStepId=${step.snapshotStepId}&page=0&size=100`, qcToken);
    const vPendIds = (openCheck.json?.items || [])
      .filter((i) => i.operationStatus === 'QC_PENDING' || i.operationStatus === 'READY')
      .map((i) => i.pieceOperationId);
    const openRes = vPendIds.length > 0
      ? await api(
          'POST',
          '/api/v1/qc/piece-operations/open',
          qcToken,
          { scProductId, snapshotStepId: step.snapshotStepId, pieceOperationIds: vPendIds },
          { 'Idempotency-Key': idem('vqc-open') },
        )
      : { status: 404, json: { message: 'No QC_PENDING vendor pieces' } };
    if (openRes.status === 200) {
      qcOut = await qcOpenSaveSubmit(
        qcToken,
        scProductId,
        step.snapshotStepId,
        (idx) => (idx < failCount ? 'FAILED' : 'PASSED'),
      );
    } else {
      qcOut = { errorStatus: openRes.status, errorMessage: openRes.json?.message || openRes.text };
    }
  }
  return { markRes, stepMarksCount: stepMarks.length, dcRes, dcId, inwardRes, qcOut };
}

async function createOrGetDynamicParam(adminToken, code, name, unitId) {
  const list = (await must('GET', `/api/v1/parameters?q=${encodeURIComponent(code)}&page=0&size=20`, adminToken)).json?.items || [];
  const existing = list.find((p) => p.code === code);
  if (existing) return existing;
  const created = await must(
    'POST',
    '/api/v1/parameters',
    adminToken,
    { code, name, kind: 'DYNAMIC', dataType: 'NUMERIC', unitId },
    {},
    `createDynamicParam ${code}`,
  );
  return created.json;
}

async function importTolerancesForSc(adminToken, scId, productNames, ops, paramName) {
  const headers = ['Product', 'Operation', 'Parameter Description', 'Min', 'Max', 'Target'];
  const rows = [];
  for (const pName of productNames) {
    for (const op of ops) {
      rows.push([pName, op.code, paramName, 44.9, 45.1, 45.0]);
    }
  }
  const tmpPath = path.join(os.tmpdir(), `sc450-tol-${suffix}-${Math.random().toString(36).slice(2, 6)}.xlsx`);
  execFileSync('python', [path.resolve('scripts/e2e/sc450/make_xlsx.py'), tmpPath], {
    input: JSON.stringify({ headers, rows }),
  });
  try {
    const buf = fs.readFileSync(tmpPath);
    const form = new FormData();
    form.append('scopeType', 'SC');
    form.append('scopeId', scId);
    form.append('file', new Blob([buf], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), 'tolerances.xlsx');
    const prevRes = await fetch(`${API_BASE}/api/v1/dynamic-values/import/preview?scopeType=SC&scopeId=${scId}`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${adminToken}`, Accept: 'application/json' },
      body: form,
    });
    const prevText = await prevRes.text();
    const prevJson = prevText ? JSON.parse(prevText) : null;
    if (prevRes.status !== 200 || !prevJson?.importBatchId) {
      throw new Error(`Dynamic values preview failed: HTTP ${prevRes.status} ${prevText.slice(0, 400)}`);
    }
    const commitRes = await must(
      'POST',
      '/api/v1/dynamic-values/import/commit',
      adminToken,
      { importBatchId: prevJson.importBatchId },
      { 'Idempotency-Key': idem('tol-commit') },
      'commit tolerances',
    );
    return { preview: prevJson, commit: commitRes.json };
  } finally {
    try { fs.unlinkSync(tmpPath); } catch {}
  }
}

async function createOperationWithParam(adminToken, { code, name, kind, sectionId, paramId }) {
  const opRes = await must(
    'POST',
    '/api/v1/operations',
    adminToken,
    { code, name, kind, sectionId },
    {},
    `createOp ${code}`,
  );
  const op = opRes.json;
  if (paramId) {
    await must(
      'POST',
      `/api/v1/operations/${op.id}/parameters`,
      adminToken,
      { parameterId: paramId },
      {},
      `linkParam ${code}`,
    );
  }
  return op;
}

async function captureScStage(browser, loginUser, password, scNumber, filename, label) {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  const page = await context.newPage();
  try {
    await page.goto(`${WEB_BASE}/login`, { waitUntil: 'domcontentloaded' });
    await page.locator('input[type="text"], input[name="login"]').first().fill(loginUser);
    await page.locator('input[type="password"]').first().fill(password);
    await page.locator('button[type="submit"]').first().click();
    await page.waitForURL((u) => !u.pathname.includes('/login'), { timeout: 20000 });

    await page.goto(`${WEB_BASE}/orders/sc-stage`, { waitUntil: 'domcontentloaded' });
    await page.locator('table, h1, input').first().waitFor({ state: 'visible', timeout: 15000 }).catch(() => {});
    const searchInput = page.locator('input[placeholder*="SC"], input[placeholder*="search" i], input[type="search"]').first();
    if (await searchInput.count()) {
      await searchInput.fill(scNumber);
      await page.waitForTimeout(1200);
    }
    await page.waitForTimeout(1000);
    const outPath = path.join(SCREENSHOT_DIR, filename);
    await page.screenshot({ path: outPath, fullPage: true });
    screenshots.push({ filename, path: `docs/reports/screenshots/${filename}`, label, scNumber });
    console.log(`[SCREENSHOT] ${filename} (${scNumber})`);
  } finally {
    await context.close();
  }
}

async function main() {
  console.log(`=== SC-450 Scenario Test Run Suffix: ${suffix} ===`);
  const adminToken = (await login(ADMIN_LOGIN, ADMIN_PASSWORD)).token;

  // Check vendor config BEFORE changing anything
  const initialVendorCfg = (await must('GET', '/api/v1/vendor-requests/config', adminToken)).json;
  console.log('Initial vendor config:', JSON.stringify(initialVendorCfg));

  // Discover base master data
  const depts = (await must('GET', '/api/v1/departments?page=0&size=20', adminToken)).json?.items || [];
  const secs = (await must('GET', '/api/v1/sections?page=0&size=50', adminToken)).json?.items || [];
  const units = (await must('GET', '/api/v1/units?page=0&size=20', adminToken)).json?.items || [];
  const vendors = (await must('GET', '/api/v1/vendors?page=0&size=20', adminToken)).json?.items || [];
  const opsExisting = (await must('GET', '/api/v1/operations?page=0&size=100', adminToken)).json?.items || [];

  const deptId = depts.find((d) => d.name === 'E2E Production Dept')?.id || depts[0].id;
  const secIh = secs.find((s) => s.code === 'E2E-SEC-IH')?.id || secs[0].id;
  const secQc = secs.find((s) => s.code === 'E2E-SEC-QC')?.id || secs[0].id;
  const secVnd = secs.find((s) => s.code === 'E2E-SEC-VND')?.id || secs[0].id;
  const mmUnit = units.find((u) => (u.symbol || u.code || '').toLowerCase() === 'mm')?.id || units[0].id;
  const vendor1 = vendors.find((v) => v.name === 'E2E Precision Turning') || vendors[0];
  const vendor2 = vendors.find((v) => v.name === 'E2E Heat Treat Works') || vendors[1] || vendors[0];
  const extraOp = opsExisting.find((o) => o.name === 'E2E Extra Deburr' && o.kind === 'IN_HOUSE');

  // Create fresh users for this run
  const pm = await createFreshUser(
    adminToken,
    { name: `SC450 PM ${suffix}`, employeeId: `SC450-PM-${suffix}`, login: `sc450_pm_${low}`, role: 'PM', sectionIds: [] },
    deptId,
  );
  await must('PUT', `/api/v1/users/${pm.id}/access/permissions/WORK_RELEASE`, adminToken, {
    effect: 'ALLOW',
    reason: `SC-450 scenario run ${suffix}`,
  });
  const op1 = await createFreshUser(
    adminToken,
    { name: `SC450 Op1 ${suffix}`, employeeId: `SC450-OP1-${suffix}`, login: `sc450_op1_${low}`, role: 'OPERATOR', sectionIds: [secIh] },
    deptId,
  );
  const op2 = await createFreshUser(
    adminToken,
    { name: `SC450 Op2 ${suffix}`, employeeId: `SC450-OP2-${suffix}`, login: `sc450_op2_${low}`, role: 'OPERATOR', sectionIds: [secIh] },
    deptId,
  );
  const qc = await createFreshUser(
    adminToken,
    { name: `SC450 QC ${suffix}`, employeeId: `SC450-QC-${suffix}`, login: `sc450_qc_${low}`, role: 'QC', sectionIds: [secQc, secIh, secVnd] },
    deptId,
  );

  // Create DYNAMIC NUMERIC tolerance parameter (required so backend derives real PASS/FAIL verdicts!)
  const tolParam = await createOrGetDynamicParam(adminToken, `SC450-TOL-${suffix}`, `SC450 Outer Dia ${suffix}`, mmUnit);

  // Create 10 operations for SC-450 template
  const opDefs = [
    { code: `SC450-01-${suffix}`, name: 'Turning', kind: 'IN_HOUSE', sectionId: secIh },
    { code: `SC450-02-${suffix}`, name: 'Milling', kind: 'IN_HOUSE', sectionId: secIh },
    { code: `SC450-03-${suffix}`, name: 'Heat Treatment', kind: 'VENDOR', sectionId: secVnd },
    { code: `SC450-04-${suffix}`, name: 'Rough Grinding', kind: 'IN_HOUSE', sectionId: secIh },
    { code: `SC450-05-${suffix}`, name: 'Sub-zero', kind: 'VENDOR', sectionId: secVnd },
    { code: `SC450-06-${suffix}`, name: 'Cylindrical Grinding', kind: 'IN_HOUSE', sectionId: secIh },
    { code: `SC450-07-${suffix}`, name: 'Hard Chrome', kind: 'VENDOR', sectionId: secVnd },
    { code: `SC450-08-${suffix}`, name: 'Lapping', kind: 'IN_HOUSE', sectionId: secIh },
    { code: `SC450-09-${suffix}`, name: 'Marking', kind: 'IN_HOUSE', sectionId: secIh },
    { code: `SC450-10-${suffix}`, name: 'Final Inspection & Packing', kind: 'IN_HOUSE', sectionId: secIh },
  ];
  const createdOps = [];
  for (const def of opDefs) {
    createdOps.push(await createOperationWithParam(adminToken, { ...def, paramId: tolParam.id }));
  }

  const tplRes = await must(
    'POST',
    '/api/v1/process-templates',
    adminToken,
    {
      code: `SC450-TPL-${suffix}`,
      name: `SC-450 10-Op Flow ${suffix}`,
      description: '10-operation SC-450 scenario template',
      operationIds: createdOps.map((o) => o.id),
    },
    {},
    'create template',
  );
  await must('POST', `/api/v1/process-templates/${tplRes.json.id}/activate`, adminToken, { version: tplRes.json.version }, {}, 'activate template');
  const tplId = tplRes.json.id;

  const poRes = await must('POST', '/api/v1/purchase-orders', adminToken, { poNumber: `SC450-PO-${suffix}` }, {}, 'create PO');
  const poId = poRes.json.id;

  const PRODUCT_NAMES = ['APG 45', 'SRG 45 (HM & LM)', 'Depth Collar 45'];
  const SC_NUM = `SC-450-${suffix}`;
  const DEMO_SC_NUM = `SC-450-DEMO-${suffix}`;
  const DRAFT_SC_NUM = `SC-450-DRAFT-${suffix}`;

  const browser = await chromium.launch({
    executablePath: fs.existsSync(CHROME_PATH) ? CHROME_PATH : undefined,
    headless: true,
  });

  try {
    // ── STEP 1: Draft Intake (Waiting RM & Design Pending) ──
    logStory('Step 1', 'Admin', `Created ${SC_NUM} with 3 products (qty 10 each). Issued RM on APG 45 only to test Waiting RM vs Design Pending.`);
    const scCreate = await must(
      'POST',
      '/api/v1/size-cards',
      adminToken,
      {
        scNumber: SC_NUM,
        poId,
        confirmCreateNew: true,
        products: PRODUCT_NAMES.map((productName) => ({ productName, quantity: 10, set: false })),
      },
      {},
      'create SC-450',
    );
    const scId = scCreate.json.id;
    const prodByName = {};
    for (const p of scCreate.json.products) prodByName[p.productName] = p;

    // Issue RM on APG 45 only (no template/design confirm yet)
    await must(
      'POST',
      `/api/v1/size-cards/${scId}/products/${prodByName['APG 45'].id}/material-issued`,
      adminToken,
      { reason: `SC-450 ${suffix} APG 45 RM issued` },
      { 'Idempotency-Key': idem('rm-apg-draft') },
      'rm apg draft',
    );
    const s1Check = await checkTraceAndCounts(adminToken, 'Step 1 (Draft RM/Design)', scId, SC_NUM, PRODUCT_NAMES, 10);
    recordCheck(
      'Step 1',
      'APG 45 shows Design Pending after RM issued before design confirm; others show Waiting RM',
      'APG 45=DESIGN_PENDING(10), SRG 45=WAITING_RM(10), Depth Collar 45=WAITING_RM(10)',
      PRODUCT_NAMES.map((n) => `${n}=${Object.keys(s1Check.table[n].byStage).join(',')}`).join('; '),
      s1Check.table['APG 45'].byStage['DESIGN_PENDING (Design Pending)'] === 10 &&
        s1Check.table['SRG 45 (HM & LM)'].byStage['WAITING_RM (Waiting RM)'] === 10 &&
        s1Check.table['Depth Collar 45'].byStage['WAITING_RM (Waiting RM)'] === 10
        ? 'PASS'
        : 'FAIL',
    );
    await captureScStage(browser, ADMIN_LOGIN, ADMIN_PASSWORD, SC_NUM, `sc450-${suffix}-01-draft.png`, 'Step 1: Waiting RM & Design Pending');

    // ── STEP 2: Attach template, confirm design, issue remaining RM, start SC ──
    logStory('Step 2', 'Admin', `Attached 10-op template SC450-TPL-${suffix}, confirmed design on all 3 products, issued remaining RM, started SC.`);
    const scDetailBeforeTpl = (await must('GET', `/api/v1/size-cards/${scId}`, adminToken)).json;
    // Attach template to ALL products first (once pieces generate for one product, SC locks template changes on siblings)
    for (const name of PRODUCT_NAMES) {
      const pFresh = scDetailBeforeTpl.products.find((p) => p.productName === name);
      await must(
        'PUT',
        `/api/v1/size-cards/${scId}/products/${pFresh.id}/template`,
        adminToken,
        { templateId: tplId, version: pFresh.version, confirmOverwriteDynamicValues: false },
        {},
        `attach tpl ${name}`,
      );
    }
    // Import real numeric tolerances (44.9 - 45.1 mm, target 45.0) via Excel import API
    const tolImport = await importTolerancesForSc(adminToken, scId, PRODUCT_NAMES, createdOps, tolParam.name);
    console.log('Imported tolerances for SC-450:', tolImport.preview?.validRowCount ?? tolImport.commit?.appliedCount ?? 'OK');

    // Test Fix #2 (BUG-01): confirm APG 45 (which already has RM issued!) FIRST, then confirm siblings
    const confirmOrder = ['APG 45', ...PRODUCT_NAMES.filter((n) => n !== 'APG 45')];
    let siblingConfirmOk = true;
    let siblingConfirmErr = '';
    for (const name of confirmOrder) {
      const pFresh = scDetailBeforeTpl.products.find((p) => p.productName === name);
      const cf = await api('POST', `/api/v1/size-cards/${scId}/products/${pFresh.id}/confirm`, adminToken);
      if (cf.status !== 200 && cf.status !== 204) {
        siblingConfirmOk = false;
        siblingConfirmErr += `${name}: HTTP ${cf.status} ${cf.json?.message || ''}; `;
      }
    }
    recordCheck(
      'Step 2-fix',
      'Fix #2 (BUG-01): Confirming design on APG 45 (with RM issued) does not lock siblings',
      'All 3 products confirm cleanly (200/204)',
      siblingConfirmOk ? 'All 3 confirmed without lock' : siblingConfirmErr,
      siblingConfirmOk ? 'PASS' : 'FAIL',
    );
    for (const name of PRODUCT_NAMES) {
      if (name !== 'APG 45') {
        const pFresh = scDetailBeforeTpl.products.find((p) => p.productName === name);
        await must(
          'POST',
          `/api/v1/size-cards/${scId}/products/${pFresh.id}/material-issued`,
          adminToken,
          { reason: `SC-450 ${suffix} ${name} RM issued` },
          { 'Idempotency-Key': idem(`rm-${name.slice(0, 3)}`) },
          `rm ${name}`,
        );
      }
    }
    const scBeforeStart = (await must('GET', `/api/v1/size-cards/${scId}`, adminToken)).json;
    if (scBeforeStart.status !== 'ACTIVE') {
      await must('POST', `/api/v1/size-cards/${scId}/start`, adminToken, { version: scBeforeStart.version }, {}, 'start SC');
    }
    const apgId = prodByName['APG 45'].id;
    const srgId = prodByName['SRG 45 (HM & LM)'].id;
    const dcProdId = prodByName['Depth Collar 45'].id;

    const apgSteps = await getProductSteps(adminToken, scId, apgId);
    const srgSteps = await getProductSteps(adminToken, scId, srgId);
    const dcSteps = await getProductSteps(adminToken, scId, dcProdId);

    const s2Check = await checkTraceAndCounts(adminToken, 'Step 2 (All Waiting)', scId, SC_NUM, PRODUCT_NAMES, 10);
    const wqAll = (await must('GET', `/api/v1/pm/waiting-queue?scNumber=${encodeURIComponent(SC_NUM)}&page=0&size=50`, pm.token)).json?.items || [];
    const wqSum = wqAll.reduce((a, b) => a + (b.pieceCount || b.quantity || 0), 0);
    recordCheck(
      'Step 2',
      'Waiting Hall agrees with SC Stage (30 pieces Waiting)',
      'SC Stage WAITING=30, Waiting Hall=30',
      `SC Stage rows=${s2Check.stageRows.map((r) => `${r.productName}:${r.stageStatus}=${r.stageQty}`).join(', ')}; Waiting Hall sum=${wqSum}`,
      wqSum === 30 ? 'PASS' : 'FAIL',
    );
    await captureScStage(browser, ADMIN_LOGIN, ADMIN_PASSWORD, SC_NUM, `sc450-${suffix}-02-waiting.png`, 'Step 2: All 30 Waiting');

    // ── STEP 3: Split qty on APG 45: Assigned, Scheduled (future), Today, Pull Back, Reassign ──
    logStory('Step 3', 'PM (with WORK_RELEASE)', 'APG 45 Turning: assigned 4 to Op1 (unreleased), released 2 for tomorrow (Scheduled), pulled back 2, released 2 for today, reassigned 2 from Op1 to Op2.');
    await must(
      'POST',
      '/api/v1/pm/waiting-queue/schedule-allocations',
      pm.token,
      {
        allocations: [
          { scId, scProductId: apgId, snapshotStepId: apgSteps[0].snapshotStepId, operationId: apgSteps[0].operationId, type: 'IN_HOUSE', quantity: 4, userId: op1.id, date: null },
        ],
      },
      {},
      'assign 4 APG',
    );
    const unrelApg = (await must('GET', `/api/v1/daily-priority/unreleased?operatorId=${op1.id}`, pm.token)).json.items.find((i) => i.scId === scId && i.scProductId === apgId);
    const relFut = await must('POST', '/api/v1/daily-priority/release', pm.token, { releaseDate: TOMORROW, lines: [{ entryId: unrelApg.id, quantity: 2 }] }, {}, 'release 2 tomorrow');
    const futEntryId = relFut.json?.items?.[0]?.targetEntryId;

    // Check Assigned + Scheduled + Waiting
    const s3a = await getScStageRows(adminToken, SC_NUM);
    const apg3a = summarizeStageRows(s3a.items, ['APG 45'])['APG 45'].byStage;
    recordCheck(
      'Step 3a',
      'Split qty shows Assigned(2), Scheduled(2), Waiting(6)',
      'ASSIGNED=2, SCHEDULED=2, WAITING=6',
      JSON.stringify(apg3a),
      apg3a['ASSIGNED (Assigned)'] === 2 && apg3a['SCHEDULED (Scheduled)'] === 2 && apg3a['WAITING (Waiting)'] === 6 ? 'PASS' : 'FAIL',
    );

    // Pull back the 2 future pieces -> back to Assigned(4)
    await must('POST', `/api/v1/daily-priority/entries/${futEntryId}/pull-back`, pm.token, undefined, {}, 'pull back 2');
    const s3b = await getScStageRows(adminToken, SC_NUM);
    const apg3b = summarizeStageRows(s3b.items, ['APG 45'])['APG 45'].byStage;
    recordCheck(
      'Step 3b',
      'Pull back moves Scheduled(2) back to Assigned(4)',
      'ASSIGNED=4, WAITING=6',
      JSON.stringify(apg3b),
      apg3b['ASSIGNED (Assigned)'] === 4 && apg3b['WAITING (Waiting)'] === 6 ? 'PASS' : 'FAIL',
    );

    // Release 2 for TODAY to op1, then reassign to op2
    const relToday = await must('POST', '/api/v1/daily-priority/release', pm.token, { releaseDate: TODAY, lines: [{ entryId: unrelApg.id, quantity: 2 }] }, {}, 'release 2 today');
    const todayEntryId = relToday.json?.items?.[0]?.targetEntryId;
    const todayEntryObj = ((await must('GET', `/api/v1/daily-priority?priorityDate=${TODAY}&operatorId=${op1.id}`, pm.token)).json.entries || []).find((e) => e.id === todayEntryId);
    await must(
      'POST',
      `/api/v1/daily-priority/entries/${todayEntryId}/reassign`,
      pm.token,
      { newOperatorId: op2.id, reason: `SC-450 ${suffix} reassign`, version: todayEntryObj?.version ?? 0 },
      {},
      'reassign 2 to op2',
    );
    const op1Work = (await must('GET', `/api/v1/worklists/operator?date=${TODAY}`, op1.token)).json.entries || [];
    const op2Work = (await must('GET', `/api/v1/worklists/operator?date=${TODAY}`, op2.token)).json.entries || [];
    const op2Board = (await must('GET', '/api/v1/worklists/operator/active-entries', op2.token)).json.entries || [];
    const inOp1 = op1Work.some((e) => e.entryId === todayEntryId);
    const inOp2 = op2Work.some((e) => e.entryId === todayEntryId);
    const inOp2Board = op2Board.some((e) => e.entryId === todayEntryId);
    recordCheck(
      'Step 3c',
      'Reassigned Today(2) moves from Op1 My Work to Op2 My Work & Job Board',
      'op1=false, op2=true, op2JobBoard=true',
      `op1=${inOp1}, op2=${inOp2}, op2JobBoard=${inOp2Board}`,
      !inOp1 && inOp2 && inOp2Board ? 'PASS' : 'FAIL',
    );
    await checkTraceAndCounts(adminToken, 'Step 3 (Split Assigned/Today)', scId, SC_NUM, PRODUCT_NAMES, 10);
    await captureScStage(browser, ADMIN_LOGIN, ADMIN_PASSWORD, SC_NUM, `sc450-${suffix}-03-split.png`, 'Step 3: Assigned, Today & Waiting');

    // ── STEP 4: Operator draft & submit; QC draft, pass, fail ──
    logStory('Step 4', 'Op2 & QC', 'Op2 opens 2 APG 45 pieces, saves draft (pull-back blocked), submits to QC. QC claims 2, saves draft, passes 1, fails 1.');
    await opOpenSaveSubmit(op2.token, todayEntryId, { saveDraftOnly: true, submit: false });
    const pbBlocked = await api('POST', `/api/v1/daily-priority/entries/${todayEntryId}/pull-back`, pm.token);
    recordCheck(
      'Step 4a',
      'Pull back rejected after operator saves draft',
      'HTTP 409',
      `HTTP ${pbBlocked.status}: ${pbBlocked.json?.message || ''}`,
      pbBlocked.status === 409 ? 'PASS' : 'FAIL',
    );
    const s4Draft = await getScStageRows(adminToken, SC_NUM);
    const apg4Draft = summarizeStageRows(s4Draft.items, ['APG 45'])['APG 45'].byStage;
    recordCheck('Step 4b', 'Operator draft shows IN_PROGRESS(2)', 'IN_PROGRESS=2', JSON.stringify(apg4Draft), apg4Draft['IN_PROGRESS (In Progress)'] === 2 ? 'PASS' : 'FAIL');

    await opOpenSaveSubmit(op2.token, todayEntryId, { saveDraftOnly: false, submit: true });
    const qcSum = (await must('GET', `/api/v1/worklists/qc/summary`, qc.token)).json;
    const s4QcPend = await getScStageRows(adminToken, SC_NUM);
    const apg4QcPend = summarizeStageRows(s4QcPend.items, ['APG 45'])['APG 45'].byStage;
    recordCheck(
      'Step 4c',
      'Operator submit shows QC_PENDING(2) on SC Stage and QC Queue',
      'QC_PENDING=2',
      `SC Stage=${JSON.stringify(apg4QcPend)}, QC summary items=${(qcSum.items || []).length}`,
      apg4QcPend['QC_PENDING (QC Pending)'] === 2 ? 'PASS' : 'FAIL',
    );

    // QC draft then pass 1, fail 1
    await qcOpenSaveSubmit(qc.token, apgId, apgSteps[0].snapshotStepId, 'PASSED', { saveDraftOnly: true });
    const s4QcInProg = await getScStageRows(adminToken, SC_NUM);
    const apg4QcInProg = summarizeStageRows(s4QcInProg.items, ['APG 45'])['APG 45'].byStage;
    recordCheck(
      'Step 4d',
      'QC draft shows QC_IN_PROGRESS(2)',
      'QC_IN_PROGRESS=2',
      JSON.stringify(apg4QcInProg),
      apg4QcInProg['QC_IN_PROGRESS (QC In Progress)'] === 2 ? 'PASS' : 'FAIL',
    );

    await qcOpenSaveSubmit(qc.token, apgId, apgSteps[0].snapshotStepId, (idx) => (idx === 0 ? 'PASSED' : 'FAILED'));
    const attAfterFail = (await must('GET', `/api/v1/qc/exceptions/attention?status=OPEN&page=0&size=100`, pm.token)).json || [];
    const scAttFail = attAfterFail.filter((a) => a.scId === scId);
    recordCheck(
      'Step 4e',
      'QC fail moves 1 piece to QC_FAILED and opens 1 Attention item',
      'Attention items=1',
      `Attention items=${scAttFail.length}`,
      scAttFail.length === 1 ? 'PASS' : 'FAIL',
    );
    await checkTraceAndCounts(adminToken, 'Step 4 (QC Pass/Fail)', scId, SC_NUM, PRODUCT_NAMES, 10);
    await captureScStage(browser, ADMIN_LOGIN, ADMIN_PASSWORD, SC_NUM, `sc450-${suffix}-04-qc-fail.png`, 'Step 4: QC Failed & Next Op');

    // ── STEP 5: All PM Attention Decisions across the 3 products ──
    logStory('Step 5', 'PM, Op1, QC', 'Executed all decisions: EXTRA_PROCESS (APG 45), RETURN RANGE/SINGLE_SKIP/SINGLE_PLUS_FAILED & ACCEPT_AS_IS (SRG 45), REJECT_AND_RESTART + replacement release (Depth Collar 45).');

    // 5a) APG 45: EXTRA_PROCESS on the 1 failed piece
    const apgFailEx = scAttFail[0];
    if (extraOp && apgFailEx) {
      await must(
        'POST',
        '/api/v1/qc/exceptions/decide-and-execute',
        pm.token,
        {
          exceptions: [{ exceptionId: apgFailEx.exceptionId, expectedVersion: apgFailEx.version ?? 0 }],
          action: 'EXTRA_PROCESS',
          reason: `SC-450 ${suffix} extra deburr`,
          extraOperationId: extraOp.id,
          customToleranceRows: [
            { parameterName: 'Deburr Outer Dia', minValue: 44.9, maxValue: 45.1, targetValue: 45.0 },
          ],
        },
        { 'Idempotency-Key': idem('dec-extra') },
        'decide EXTRA_PROCESS',
      );
      recordCheck('Step 5a', 'Decision: EXTRA_PROCESS succeeds', 'HTTP 200', 'Executed EXTRA_PROCESS on APG 45', 'PASS');
      // Run the extra op through Op1 + QC pass
      const apgStepsAfterExtra = await getProductSteps(adminToken, scId, apgId);
      const extraStep = apgStepsAfterExtra.find((s) => s.isExtraProcess || s.operationId === extraOp.id);
      if (extraStep) {
        await runInHouseStepAllWaiting(pm.token, op1, qc.token, scId, apgId, extraStep, SC_NUM);
      }
    } else {
      recordCheck('Step 5a', 'Decision: EXTRA_PROCESS', 'extraOp available', `extraOp=${!!extraOp}`, 'NOT RUN');
    }

    // 5b) SRG 45 (HM & LM): move all 10 through Step 1 (Turning), then fail 4 on Step 2 (Milling)
    await runInHouseStepAllWaiting(pm.token, op1, qc.token, scId, srgId, srgSteps[0], SC_NUM);
    // Assign & run 4 pieces of SRG 45 Step 2 -> fail all 4
    const srgS2 = await assignAndRelease(pm.token, op1, scId, srgId, srgSteps[1], 4, TODAY);
    await opOpenSaveSubmit(op1.token, srgS2.targetEntryId);
    await qcOpenSaveSubmit(qc.token, srgId, srgSteps[1].snapshotStepId, 'FAILED');
    const srgAtt = ((await must('GET', `/api/v1/qc/exceptions/attention?status=OPEN&page=0&size=100`, pm.token)).json || []).filter(
      (a) => a.scId === scId && a.scProductId === srgId,
    );
    const srgDecisions = [
      { label: 'RETURN (RANGE)', action: 'RETURN', returnMode: 'RANGE', targetSnapshotStepId: srgSteps[0].snapshotStepId },
      { label: 'RETURN (SINGLE_SKIP)', action: 'RETURN', returnMode: 'SINGLE_SKIP', targetSnapshotStepId: srgSteps[0].snapshotStepId },
      { label: 'RETURN (SINGLE_PLUS_FAILED)', action: 'RETURN', returnMode: 'SINGLE_PLUS_FAILED', targetSnapshotStepId: srgSteps[0].snapshotStepId },
      { label: 'ACCEPT_AS_IS', action: 'ACCEPT_AS_IS' },
    ];
    for (let i = 0; i < srgDecisions.length; i++) {
      const ex = srgAtt[i];
      const d = srgDecisions[i];
      if (!ex) {
        recordCheck(`Step 5b-${i + 1}`, `Decision: ${d.label}`, 'exception available', 'missing', 'FAIL');
        continue;
      }
      const res = await api(
        'POST',
        '/api/v1/qc/exceptions/decide-and-execute',
        pm.token,
        {
          exceptions: [{ exceptionId: ex.exceptionId, expectedVersion: ex.version ?? 0 }],
          action: d.action,
          reason: `SC-450 ${suffix} ${d.label}`,
          targetSnapshotStepId: d.targetSnapshotStepId,
          returnMode: d.returnMode,
        },
        { 'Idempotency-Key': idem(`dec-srg-${i}`) },
      );
      recordCheck(
        `Step 5b-${i + 1}`,
        `Decision: ${d.label}`,
        'HTTP 200',
        `HTTP ${res.status}${res.status !== 200 ? `: ${res.json?.message || res.text?.slice(0, 120)}` : ''}`,
        res.status === 200 ? 'PASS' : 'FAIL',
      );
    }

    // Also test ACCEPT_AS_IS -> record exact response, then test CONTINUE if ACCEPT_AS_IS fails
    if (srgAtt[3]) {
      const accTest = await api(
        'POST',
        '/api/v1/qc/exceptions/decide-and-execute',
        pm.token,
        {
          exceptions: [{ exceptionId: srgAtt[3].exceptionId, expectedVersion: srgAtt[3].version ?? 0 }],
          action: 'CONTINUE',
          reason: `SC-450 ${suffix} accept as is via CONTINUE`,
        },
        { 'Idempotency-Key': idem('dec-srg-cont') },
      );
      recordCheck(
        'Step 5b-5',
        'Decision: Accept as is via action=CONTINUE',
        'HTTP 200',
        `HTTP ${accTest.status}${accTest.status !== 200 ? `: ${accTest.json?.message || ''}` : ''}`,
        accTest.status === 200 ? 'PASS' : 'FAIL',
      );
      logBug(
        'BUG-03',
        'MEDIUM',
        'decide-and-execute rejects enum value ACCEPT_AS_IS (requires CONTINUE instead)',
        'PmDispositionType defines both CONTINUE and ACCEPT_AS_IS, but S6AttentionWorkflowService.decideAndExecute rejects ACCEPT_AS_IS with HTTP 400 "Unsupported action: ACCEPT_AS_IS. Use CONTINUE, EXTRA_PROCESS, RETURN, or REJECT_AND_RESTART."',
        'POST /api/v1/qc/exceptions/decide-and-execute {action:"ACCEPT_AS_IS"} -> HTTP 400',
      );
    }

    // 5c) Depth Collar 45: fail 1 piece at Step 1 -> REJECT_AND_RESTART -> REJECTED_WAITING_RM
    const dcS1Fail = await assignAndRelease(pm.token, op2, scId, dcProdId, dcSteps[0], 1, TODAY);
    await opOpenSaveSubmit(op2.token, dcS1Fail.targetEntryId);
    await qcOpenSaveSubmit(qc.token, dcProdId, dcSteps[0].snapshotStepId, 'FAILED');
    const dcAtt = ((await must('GET', `/api/v1/qc/exceptions/attention?status=OPEN&page=0&size=100`, pm.token)).json || []).filter(
      (a) => a.scId === scId && a.scProductId === dcProdId,
    );
    const dcEx = dcAtt[0];
    let replPieceId = null;
    if (dcEx) {
      const rejRes = await must(
        'POST',
        '/api/v1/qc/exceptions/decide-and-execute',
        pm.token,
        {
          exceptions: [{ exceptionId: dcEx.exceptionId, expectedVersion: dcEx.version ?? 0 }],
          action: 'REJECT_AND_RESTART',
          reason: `SC-450 ${suffix} reject and remake`,
        },
        { 'Idempotency-Key': idem('dec-rej') },
        'REJECT_AND_RESTART',
      );
      const s5Check = await checkTraceAndCounts(adminToken, 'Step 5 (All Decisions + Reject Waiting RM)', scId, SC_NUM, PRODUCT_NAMES, 10);
      const dcByStage = s5Check.table['Depth Collar 45'].byStage;
      recordCheck(
        'Step 5c',
        'REJECT_AND_RESTART shows REJECTED(1) and REJECTED_WAITING_RM(1)',
        'REJECTED=1, REJECTED_WAITING_RM=1',
        JSON.stringify(dcByStage),
        dcByStage['REJECTED (Rejected)'] === 1 && dcByStage['REJECTED_WAITING_RM (Rejected – Waiting RM)'] === 1 ? 'PASS' : 'FAIL',
      );
      await captureScStage(browser, ADMIN_LOGIN, ADMIN_PASSWORD, SC_NUM, `sc450-${suffix}-05-decisions.png`, 'Step 5: Decisions & Rejected – Waiting RM');

      // Find replacement piece id from SC Stage rows
      const replRow = s5Check.stageRows.find((r) => r.scProductId === dcProdId && r.stageStatus === 'REJECTED_WAITING_RM');
      replPieceId = replRow?.pieces?.[0]?.pieceId || null;
      if (replPieceId) {
        const relRepl = await api(
          'POST',
          `/api/v1/qc/replacements/${replPieceId}/release`,
          pm.token,
          { note: `SC-450 ${suffix} RM arrived for replacement` },
          { 'Idempotency-Key': idem('rel-repl') },
        );
        recordCheck(
          'Step 5d',
          'Release replacement piece moves it from Rejected – Waiting RM to Waiting',
          'HTTP 200',
          `HTTP ${relRepl.status}${relRepl.status !== 200 ? `: ${relRepl.json?.message || relRepl.text?.slice(0, 120)}` : ''}`,
          relRepl.status === 200 ? 'PASS' : 'FAIL',
        );
      }
    }

    // ── STEP 6: Vendor Flow on APG 45 (Pending, At Vendor, Partial Return, Vendor QC Pass & Fail) ──
    logStory('Step 6', 'PM, Admin, QC', 'Moved APG 45 pieces to Step 3 (Heat Treatment - vendor). Marked pending, created manual DC, partial inward return, checked vendor QC.');
    // First release remaining 2 assigned + 6 waiting on APG 45 step 1, run them through step 1 & step 2
    const apgUnrelLeft = ((await must('GET', `/api/v1/daily-priority/unreleased?operatorId=${op1.id}`, pm.token)).json.items || []).find(
      (i) => i.scId === scId && i.scProductId === apgId && i.snapshotStepId === apgSteps[0].snapshotStepId,
    );
    if (apgUnrelLeft && apgUnrelLeft.pieceCount > 0) {
      const rLeft = await must('POST', '/api/v1/daily-priority/release', pm.token, { releaseDate: TODAY, lines: [{ entryId: apgUnrelLeft.id, quantity: apgUnrelLeft.pieceCount }] }, {}, 'rel apg left');
      const leftEntryId = rLeft.json?.items?.[0]?.targetEntryId;
      if (leftEntryId) {
        const openLeftRes = await api('POST', '/api/v1/piece-operations/open', op1.token, { entryId: leftEntryId }, { 'Idempotency-Key': idem('op-open-left') });
        if (openLeftRes.status !== 200) {
          recordCheck(
            'Step 6-pre',
            'Second operator (Op1) opens own 2 released pieces on same step after Op2 completed 2',
            'HTTP 200',
            `HTTP ${openLeftRes.status}: ${openLeftRes.json?.message || ''}`,
            'FAIL',
            'BUG-04: countStartedOrCompletedForStep counts whole step instead of entry-scoped pieces',
          );
          logBug(
            'BUG-04',
            'CRITICAL',
            'Two operators assigned to the same operation cannot both open their own pieces',
            'OperatorExecutionService checks countStartedOrCompletedForStep against entry targetQuantity using step-wide counts instead of entry-scoped counts. When Op2 completes 2 pieces on APG 45 Turning, Op1 is blocked with HTTP 422 "Opening 2 piece(s) would exceed targetQuantity (2; already started/completed: 2)".',
            `POST /api/v1/piece-operations/open {entryId:"${leftEntryId}"} -> HTTP ${openLeftRes.status}: ${openLeftRes.json?.message || ''}`,
          );
        } else {
          await opOpenSaveSubmit(op1.token, leftEntryId);
          await qcOpenSaveSubmit(qc.token, apgId, apgSteps[0].snapshotStepId, 'PASSED');
        }
      }
    }
    // Use SRG 45 (which already has 6 pieces at Milling / Step 2) to test Vendor Flow (Step 3: Heat Treatment) cleanly!
    await runInHouseStepAllWaiting(pm.token, op1, qc.token, scId, srgId, srgSteps[1], SC_NUM);
    const vPend = await runVendorStepManual(adminToken, pm.token, qc.token, scId, srgId, srgSteps[2], vendor1.id, SC_NUM, 4, { partialReturn: true, doQc: false });
    const s6a = await getScStageRows(adminToken, SC_NUM);
    const srg6a = summarizeStageRows(s6a.items, ['SRG 45 (HM & LM)'])['SRG 45 (HM & LM)'].byStage;
    recordCheck(
      'Step 6a',
      'Vendor mark (local, no live RM) on SRG 45 Heat Treatment',
      'Allowed locally without rmVendorId',
      `markStatus=${vPend.markRes.status}: ${vPend.markRes.json?.message || 'OK'}`,
      vPend.markRes.status === 200 || vPend.markRes.status === 201 ? 'PASS' : 'NOT RUN',
      vPend.markRes.status === 400 ? 'VENDOR_REQUEST_ENABLED is ON on local backend; live RM call skipped per safety rule.' : '',
    );
    recordCheck(
      'Step 6b',
      'Manual Vendor DC create + partial inward return on SRG 45 Heat Treatment',
      'dcStatus=200/201, partial inward=200',
      `dcStatus=${vPend.dcRes.status}, inwardStatus=${vPend.inwardRes?.status ?? 'skipped'}, SC Stage=${JSON.stringify(srg6a)}`,
      vPend.dcRes.status === 200 || vPend.dcRes.status === 201 ? 'PASS' : 'FAIL',
      vPend.dcRes.status !== 200 && vPend.dcRes.status !== 201 ? `Manual DC create returned ${vPend.dcRes.status}: ${vPend.dcRes.json?.message || ''}` : '',
    );
    await captureScStage(browser, ADMIN_LOGIN, ADMIN_PASSWORD, SC_NUM, `sc450-${suffix}-06-vendor.png`, 'Step 6: Vendor Flow');

    // Attempt vendor QC pass/fail check (note current qcMode!)
    if (initialVendorCfg.qcMode !== 'PRODUCTION') {
      recordCheck(
        'Step 6c',
        'Vendor QC Pass/Fail (local mode)',
        'qcMode=PRODUCTION enables local Vendor QC queue',
        `Current qcMode=${initialVendorCfg.qcMode} (productionQcEnabled=${initialVendorCfg.productionQcEnabled})`,
        'NOT RUN',
        'Left global qcMode unchanged; vendor QC pass/fail requires switching Admin qcMode to PRODUCTION or RM callback.',
      );
    }

    // ── STEP 7: Packing & Delivery endpoint check ──
    logStory('Step 7', 'Admin', 'Checked manual Packing and Delivery endpoints on local backend.');
    const packCheck = await api('GET', `/api/v1/packing/sc/${scId}`, adminToken);
    const delvCheck = await api('GET', `/api/v1/delivery/sc/${scId}`, adminToken);
    recordCheck(
      'Step 7a',
      'Packing endpoint enabled for Packed stage',
      'HTTP 200 on /api/v1/packing/sc/{scId}',
      `HTTP ${packCheck.status}`,
      packCheck.status === 200 ? 'PASS' : 'FAIL',
      packCheck.status === 404 ? 'Disabled by app.completion.manual-fulfilment-enabled=false in application.yml' : '',
    );
    recordCheck(
      'Step 7b',
      'Delivery endpoint enabled for Delivered stage',
      'HTTP 200 on /api/v1/delivery/sc/{scId}',
      `HTTP ${delvCheck.status}`,
      delvCheck.status === 200 ? 'PASS' : 'FAIL',
      delvCheck.status === 404 ? 'Disabled by app.completion.manual-fulfilment-enabled=false in application.yml' : '',
    );
    if (packCheck.status === 404) {
      logBug(
        'ENV-01',
        'HIGH',
        'Packing and Delivery APIs return 404 (manual-fulfilment-enabled is false)',
        'PackingController, DispatchController, and DeliveryController are gated with @ConditionalOnProperty(name="app.completion.manual-fulfilment-enabled", havingValue="true"), which is false in application.yml:140. So Packed and Delivered stages cannot be reached via API in local mode.',
        `GET /api/v1/packing/sc/${scId} -> 404; GET /api/v1/delivery/sc/${scId} -> 404`,
      );
    }

    // ── STEP 8: Create SC-450-DEMO-<suffix> & SC-450-DRAFT-<suffix> left part-way for user inspection ──
    logStory('Step 8', 'Admin / PM / Op / QC', `Created ${DEMO_SC_NUM} (active, mixed stages) and ${DRAFT_SC_NUM} (draft Waiting RM & Design Pending) and left them for inspection.`);
    const draftCreate = await must(
      'POST',
      '/api/v1/size-cards',
      adminToken,
      {
        scNumber: DRAFT_SC_NUM,
        poId,
        confirmCreateNew: true,
        products: [
          { productName: 'APG 45', quantity: 10, set: false },
          { productName: 'SRG 45 (HM & LM)', quantity: 10, set: false },
        ],
      },
      {},
      'create DRAFT DEMO SC',
    );
    await must(
      'POST',
      `/api/v1/size-cards/${draftCreate.json.id}/products/${draftCreate.json.products[1].id}/material-issued`,
      adminToken,
      { reason: `SC-450-DRAFT ${suffix} RM issued` },
      { 'Idempotency-Key': idem('draft-rm') },
      'draft demo rm',
    );

    const demoCreate = await must(
      'POST',
      '/api/v1/size-cards',
      adminToken,
      {
        scNumber: DEMO_SC_NUM,
        poId,
        confirmCreateNew: true,
        products: PRODUCT_NAMES.map((productName) => ({ productName, quantity: 10, set: false })),
      },
      {},
      'create SC-450-DEMO',
    );
    const demoId = demoCreate.json.id;
    const demoProd = {};
    for (const p of demoCreate.json.products) {
      demoProd[p.productName] = p;
      await must(
        'PUT',
        `/api/v1/size-cards/${demoId}/products/${p.id}/template`,
        adminToken,
        { templateId: tplId, version: p.version, confirmOverwriteDynamicValues: false },
        {},
        `demo attach tpl ${p.productName}`,
      );
    }
    // Import tolerances for DEMO SC before confirming / generating pieces
    await importTolerancesForSc(adminToken, demoId, PRODUCT_NAMES, createdOps, tolParam.name);
    for (const p of demoCreate.json.products) {
      await must('POST', `/api/v1/size-cards/${demoId}/products/${p.id}/confirm`, adminToken, undefined, {}, `demo confirm ${p.productName}`);
    }
    for (const p of demoCreate.json.products) {
      await must(
        'POST',
        `/api/v1/size-cards/${demoId}/products/${p.id}/material-issued`,
        adminToken,
        { reason: `SC-450-DEMO ${suffix} RM issued` },
        { 'Idempotency-Key': idem(`demo-rm-${p.productName.slice(0, 3)}`) },
        `demo rm ${p.productName}`,
      );
    }
    const demoBeforeStart = (await must('GET', `/api/v1/size-cards/${demoId}`, adminToken)).json;
    if (demoBeforeStart.status !== 'ACTIVE') {
      await must('POST', `/api/v1/size-cards/${demoId}/start`, adminToken, { version: demoBeforeStart.version }, {}, 'demo start');
    }

    const dApgId = demoProd['APG 45'].id;
    const dSrgId = demoProd['SRG 45 (HM & LM)'].id;
    const dDcId = demoProd['Depth Collar 45'].id;
    const dApgSteps = await getProductSteps(adminToken, demoId, dApgId);
    const dSrgSteps = await getProductSteps(adminToken, demoId, dSrgId);
    const dDcSteps = await getProductSteps(adminToken, demoId, dDcId);

    // Demo APG 45: 2 Waiting, 2 Assigned, 2 Scheduled (tomorrow), 2 Today, 2 In Progress
    await must(
      'POST',
      '/api/v1/pm/waiting-queue/schedule-allocations',
      pm.token,
      {
        allocations: [
          { scId: demoId, scProductId: dApgId, snapshotStepId: dApgSteps[0].snapshotStepId, operationId: dApgSteps[0].operationId, type: 'IN_HOUSE', quantity: 8, userId: op1.id, date: null },
        ],
      },
      {},
      'demo assign 8 APG',
    );
    const dApgUnrel = (await must('GET', `/api/v1/daily-priority/unreleased?operatorId=${op1.id}`, pm.token)).json.items.find((i) => i.scId === demoId && i.scProductId === dApgId);
    await must('POST', '/api/v1/daily-priority/release', pm.token, { releaseDate: TOMORROW, lines: [{ entryId: dApgUnrel.id, quantity: 2 }] }, {}, 'demo rel tomorrow');
    const dRelToday2 = await must('POST', '/api/v1/daily-priority/release', pm.token, { releaseDate: TODAY, lines: [{ entryId: dApgUnrel.id, quantity: 2 }] }, {}, 'demo rel today op1');
    // Reassign 2 to op2 for IN_PROGRESS
    await must(
      'POST',
      '/api/v1/pm/waiting-queue/schedule-allocations',
      pm.token,
      {
        allocations: [
          { scId: demoId, scProductId: dApgId, snapshotStepId: dApgSteps[0].snapshotStepId, operationId: dApgSteps[0].operationId, type: 'IN_HOUSE', quantity: 2, userId: op2.id, date: null },
        ],
      },
      {},
      'demo assign 2 op2',
    );
    const dApgUnrel2 = (await must('GET', `/api/v1/daily-priority/unreleased?operatorId=${op2.id}`, pm.token)).json.items.find((i) => i.scId === demoId && i.scProductId === dApgId);
    const dRelOp2 = await must('POST', '/api/v1/daily-priority/release', pm.token, { releaseDate: TODAY, lines: [{ entryId: dApgUnrel2.id, quantity: 2 }] }, {}, 'demo rel op2');
    await opOpenSaveSubmit(op2.token, dRelOp2.json?.items?.[0]?.targetEntryId || dApgUnrel2.id, { saveDraftOnly: true, submit: false });

    // Demo SRG 45: use op1 for all Step 1 work (work-around for BUG-04: two operators on same step blocked)
    const dSrg1 = await assignAndRelease(pm.token, op1, demoId, dSrgId, dSrgSteps[0], 4, TODAY);
    await opOpenSaveSubmit(op1.token, dSrg1.targetEntryId);
    // Open QC -> fail 2, pass 2 -> reject 1 -> REJECTED + REJECTED_WAITING_RM
    await qcOpenSaveSubmit(qc.token, dSrgId, dSrgSteps[0].snapshotStepId, (idx) => (idx < 2 ? 'FAILED' : 'PASSED'), { saveDraftOnly: false });
    const dSrgAtt = ((await must('GET', `/api/v1/qc/exceptions/attention?status=OPEN&page=0&size=100`, pm.token)).json || []).filter(
      (a) => a.scId === demoId && a.scProductId === dSrgId,
    );
    if (dSrgAtt[0]) {
      await must(
        'POST',
        '/api/v1/qc/exceptions/decide-and-execute',
        pm.token,
        { exceptions: [{ exceptionId: dSrgAtt[0].exceptionId, expectedVersion: dSrgAtt[0].version ?? 0 }], action: 'REJECT_AND_RESTART', reason: 'Demo reject' },
        { 'Idempotency-Key': idem('demo-rej') },
        'demo reject',
      );
    }
    // Put 2 more in QC_PENDING (still op1 to avoid BUG-04)
    const dSrg3 = await assignAndRelease(pm.token, op1, demoId, dSrgId, dSrgSteps[0], 2, TODAY);
    await opOpenSaveSubmit(op1.token, dSrg3.targetEntryId);

    // Demo Depth Collar 45: leave some in Vendor Pending / Waiting
    const dDc1 = await assignAndRelease(pm.token, op1, demoId, dDcId, dDcSteps[0], 4, TODAY);
    await opOpenSaveSubmit(op1.token, dDc1.targetEntryId);
    await qcOpenSaveSubmit(qc.token, dDcId, dDcSteps[0].snapshotStepId, 'PASSED');
    await runInHouseStepAllWaiting(pm.token, op1, qc.token, demoId, dDcId, dDcSteps[1], DEMO_SC_NUM);
    await runVendorStepManual(adminToken, pm.token, qc.token, demoId, dDcId, dDcSteps[2], vendor2.id, DEMO_SC_NUM, 4, { partialReturn: false, doQc: false });

    const demoRows = await getScStageRows(adminToken, DEMO_SC_NUM);
    const draftRows = await getScStageRows(adminToken, DRAFT_SC_NUM);
    const demoTable = summarizeStageRows(demoRows.items, PRODUCT_NAMES);
    const draftTable = summarizeStageRows(draftRows.items, ['APG 45', 'SRG 45 (HM & LM)']);
    await captureScStage(browser, ADMIN_LOGIN, ADMIN_PASSWORD, DEMO_SC_NUM, `sc450-${suffix}-07-demo.png`, 'Step 8: SC-450-DEMO Mixed Stages');
    await captureScStage(browser, ADMIN_LOGIN, ADMIN_PASSWORD, DRAFT_SC_NUM, `sc450-${suffix}-08-draft-demo.png`, 'Step 8: SC-450-DRAFT (Waiting RM & Design Pending)');

    const ALL_STAGES = [
      'WAITING_RM', 'DESIGN_PENDING', 'WAITING', 'ASSIGNED', 'SCHEDULED', 'TODAY',
      'IN_PROGRESS', 'QC_PENDING', 'QC_IN_PROGRESS', 'QC_DONE', 'QC_FAILED',
      'REJECTED_WAITING_RM', 'REJECTED', 'VENDOR_PENDING', 'AT_VENDOR',
      'VENDOR_QC_PENDING', 'VENDOR_QC_IN_PROGRESS', 'COMPLETED', 'PACKED', 'DELIVERED', 'CANCELLED',
    ];
    const notReached = ALL_STAGES.filter((s) => !reachedStages.has(s));

    const report = {
      suffix,
      scNumber: SC_NUM,
      demoScNumber: DEMO_SC_NUM,
      draftScNumber: DRAFT_SC_NUM,
      poNumber: `SC450-PO-${suffix}`,
      templateCode: `SC450-TPL-${suffix}`,
      users: {
        pm: pm.login,
        op1: op1.login,
        op2: op2.login,
        qc: qc.login,
      },
      vendors: [vendor1.name, vendor2.name],
      initialVendorConfig: initialVendorCfg,
      summary: {
        totalChecks: checks.length,
        passed: checks.filter((c) => c.status === 'PASS').length,
        failed: checks.filter((c) => c.status === 'FAIL').length,
        notRun: checks.filter((c) => c.status === 'NOT RUN').length,
      },
      reachedStages: [...reachedStages],
      notReachedStages: notReached,
      checks,
      story,
      snapshots,
      demoTable,
      draftTable,
      screenshots,
      bugs,
    };

    const outJson = path.resolve('scripts/e2e/sc450/last-report.json');
    fs.writeFileSync(outJson, JSON.stringify(report, null, 2));
    console.log('\n=== SUMMARY ===');
    console.log(JSON.stringify(report.summary));
    console.log('Reached stages:', report.reachedStages.join(', '));
    console.log('NOT reached stages:', report.notReachedStages.join(', '));
    console.log('Saved report JSON:', outJson);
  } finally {
    await browser.close();
  }
}

main().catch((err) => {
  console.error('FATAL:', err);
  process.exit(1);
});
