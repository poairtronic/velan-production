import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { createRequire } from 'node:module';
import { assertAllLocal } from './assert-local.mjs';

const require = createRequire(import.meta.url);
const { chromium } = require(path.resolve('frontend/node_modules/@playwright/test'));

const API_BASE = process.env.E2E_API_BASE || 'http://localhost:8085';
const WEB_BASE = process.env.E2E_WEB_BASE || 'http://localhost:5175';
const CHROME_PATH = path.join(process.env.LOCALAPPDATA || '', 'ms-playwright', 'chromium-1234', 'chrome-win64', 'chrome.exe');
const SCREENSHOT_DIR = path.resolve('docs/reports/screenshots');
fs.mkdirSync(SCREENSHOT_DIR, { recursive: true });

const env = {};
for (const l of fs.readFileSync('.env', 'utf8').split(/\r?\n/)) {
  const m = l.match(/^\s*([A-Za-z0-9_]+)\s*=\s*(.*)\s*$/);
  if (m) env[m[1]] = m[2].replace(/^"|"$/g, '');
}
assertAllLocal({ rmBase: env.RM_API_BASE_URL, prodBase: API_BASE, env });
const suffix = (process.env.E2E_RUN_SUFFIX || 'S2FIN').toUpperCase();
const low = suffix.toLowerCase();
const idem = (tag) => `comp-${suffix}-${tag}-${crypto.randomBytes(3).toString('hex')}`;
const TODAY = new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Kolkata', year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date());

async function api(method, urlPath, token, body, extraHeaders = {}) {
  const headers = { Accept: 'application/json', ...extraHeaders };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const res = await fetch(`${API_BASE}${urlPath}`, { method, headers, body: body !== undefined ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { json = { raw: text }; }
  return { status: res.status, json, text };
}
async function must(method, urlPath, token, body, extraHeaders, label) {
  const r = await api(method, urlPath, token, body, extraHeaders);
  if (r.status < 200 || r.status >= 300) throw new Error(`${label || `${method} ${urlPath}`} HTTP ${r.status}: ${r.text?.slice(0, 400)}`);
  return r;
}
async function login(u, p) {
  for (let i = 0; i < 6; i++) {
    const r = await api('POST', '/api/v1/auth/login', null, { login: u, password: p });
    if (r.status === 200 && r.json?.accessToken) return r.json.accessToken;
    await new Promise((res) => setTimeout(res, 1200 * (i + 1)));
  }
  throw new Error(`Login failed for ${u}`);
}
async function createUser(adminToken, spec, deptId) {
  const c = await must('POST', '/api/v1/users', adminToken, { ...spec, departmentId: deptId }, {}, `user ${spec.login}`);
  const tmp = await login(spec.login, c.json.temporaryPassword);
  const pw = `Comp!${suffix}${Math.random().toString(36).slice(2, 6)}`;
  await must('POST', '/api/v1/auth/change-password', tmp, { currentPassword: c.json.temporaryPassword, newPassword: pw }, {}, 'pw');
  return { id: c.json.user.id, login: spec.login, token: await login(spec.login, pw) };
}
async function importTolerances(adminToken, scId, productNames, ops, paramName) {
  const rows = [];
  for (const pn of productNames) for (const op of ops) rows.push([pn, op.code, paramName, 44.9, 45.1, 45.0]);
  const tmp = path.join(os.tmpdir(), `comp-tol-${suffix}-${Math.random().toString(36).slice(2, 5)}.xlsx`);
  execFileSync('python', [path.resolve('scripts/e2e/sc450/make_xlsx.py'), tmp], {
    input: JSON.stringify({ headers: ['Product', 'Operation', 'Parameter Description', 'Min', 'Max', 'Target'], rows }),
  });
  try {
    const form = new FormData();
    form.append('scopeType', 'SC');
    form.append('scopeId', scId);
    form.append('file', new Blob([fs.readFileSync(tmp)], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' }), 'tol.xlsx');
    const prev = await fetch(`${API_BASE}/api/v1/dynamic-values/import/preview?scopeType=SC&scopeId=${scId}`, {
      method: 'POST', headers: { Authorization: `Bearer ${adminToken}`, Accept: 'application/json' }, body: form,
    }).then((r) => r.json());
    await must('POST', '/api/v1/dynamic-values/import/commit', adminToken, { importBatchId: prev.importBatchId }, { 'Idempotency-Key': idem('tol') }, 'tol commit');
  } finally { try { fs.unlinkSync(tmp); } catch {} }
}
async function assignReleaseOpenSubmit(pmToken, opUser, scId, scProductId, step, qty) {
  await must('POST', '/api/v1/pm/waiting-queue/schedule-allocations', pmToken, {
    allocations: [{ scId, scProductId, snapshotStepId: step.snapshotStepId, operationId: step.operationId, type: 'IN_HOUSE', quantity: qty, userId: opUser.id, date: null }],
  }, {}, `assign ${step.stepName} q=${qty}`);
  const unrel = (await must('GET', `/api/v1/daily-priority/unreleased?operatorId=${opUser.id}`, pmToken)).json.items || [];
  const item = unrel.find((i) => i.scId === scId && i.scProductId === scProductId && i.snapshotStepId === step.snapshotStepId);
  if (!item) throw new Error(`No unreleased item for ${step.stepName}`);
  const rel = await must('POST', '/api/v1/daily-priority/release', pmToken, { releaseDate: TODAY, lines: [{ entryId: item.id, quantity: qty }] }, {}, `rel ${step.stepName}`);
  const entryId = rel.json.items[0].targetEntryId;
  await must('POST', '/api/v1/piece-operations/open', opUser.token, { entryId }, { 'Idempotency-Key': idem('open') }, 'open');
  const grid = (await must('GET', `/api/v1/piece-operations/grid?entryId=${entryId}`, opUser.token)).json;
  const openRows = (grid.rows || []).filter((r) => r.status === 'OPENED' || r.operationStatus === 'OPENED' || (!r.status && !r.operationStatus));
  const params = grid.parameters || [];
  const saveRows = openRows.map((r) => ({
    pieceOperationId: r.pieceOperationId, version: r.version,
    cells: params.map((p) => ({ stepParameterId: p.stepParameterId || p.parameterId || p.id, value: 45.0 })),
  }));
  await must('PUT', '/api/v1/piece-operations/grid', opUser.token, { entryId, rows: saveRows }, {}, 'save');
  const latest = (await must('GET', `/api/v1/piece-operations/grid?entryId=${entryId}`, opUser.token)).json;
  const openIds = new Set(openRows.map((r) => r.pieceOperationId));
  const submitItems = (latest.rows || []).filter((r) => openIds.has(r.pieceOperationId)).map((r) => ({ pieceOperationId: r.pieceOperationId, version: r.version, remark: 'OK' }));
  await must('POST', '/api/v1/piece-operations/submit', opUser.token, { entryId, pieceOperations: submitItems }, { 'Idempotency-Key': idem('sub') }, 'submit');
}
async function qcDecide(qcToken, scProductId, snapshotStepId, failCount = 0) {
  const ql = (await must('GET', `/api/v1/worklists/qc?scProductId=${scProductId}&snapshotStepId=${snapshotStepId}&page=0&size=100`, qcToken)).json.items || [];
  const pendIds = ql.filter((i) => i.operationStatus === 'QC_PENDING' || i.operationStatus === 'READY').map((i) => i.pieceOperationId);
  if (pendIds.length > 0) {
    await must('POST', '/api/v1/qc/piece-operations/open', qcToken, { scProductId, snapshotStepId, pieceOperationIds: pendIds }, { 'Idempotency-Key': idem('qco') }, 'qc open');
  }
  const grid = (await must('GET', `/api/v1/qc/piece-operations/grid?scProductId=${scProductId}&snapshotStepId=${snapshotStepId}`, qcToken)).json;
  const rows = (grid.rows || []).filter((r) => r.operationStatus === 'QC_IN_PROGRESS' || r.status === 'QC_IN_PROGRESS' || (!r.operationStatus && !r.status));
  const params = grid.parameters || [];
  const saveRows = rows.map((r, i) => ({
    pieceOperationId: r.pieceOperationId, version: r.version,
    cells: params.map((p) => ({ stepParameterId: p.stepParameterId || p.parameterId || p.id, value: i < failCount ? 99.0 : 45.0 })),
  }));
  await must('PUT', '/api/v1/qc/piece-operations/grid', qcToken, { scProductId, snapshotStepId, rows: saveRows }, {}, 'qc save');
  const latest = (await must('GET', `/api/v1/qc/piece-operations/grid?scProductId=${scProductId}&snapshotStepId=${snapshotStepId}`, qcToken)).json;
  const openIds = new Set(rows.map((r) => r.pieceOperationId));
  const subRows = (latest.rows || []).filter((r) => openIds.has(r.pieceOperationId)).map((r, i) => ({
    pieceOperationId: r.pieceOperationId, version: r.version,
    verdict: i < failCount ? 'FAILED' : 'PASSED', remark: i < failCount ? 'OOT fail for remake' : 'Pass',
    cells: params.map((p) => ({ stepParameterId: p.stepParameterId || p.parameterId || p.id, value: i < failCount ? 99.0 : 45.0 })),
  }));
  await must('POST', '/api/v1/qc/piece-operations/submit', qcToken, { scProductId, snapshotStepId, pieceOperations: subRows }, { 'Idempotency-Key': idem('qcs') }, 'qc submit');
}
async function getStages(token, scNumber) {
  const r = (await must('GET', `/api/v1/sc-stages?q=${encodeURIComponent(scNumber)}&page=0&size=200`, token)).json.items || [];
  return r.filter((i) => i.scNumber === scNumber);
}
async function shot(browser, scNumber, filename) {
  const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  const page = await ctx.newPage();
  try {
    await page.goto(`${WEB_BASE}/login`, { waitUntil: 'domcontentloaded' });
    await page.locator('input[type="text"], input[name="login"]').first().fill(env.E2E_ADMIN_LOGIN);
    await page.locator('input[type="password"]').first().fill(env.E2E_ADMIN_PASSWORD);
    await page.locator('button[type="submit"]').first().click();
    await page.waitForURL((u) => !u.pathname.includes('/login'), { timeout: 20000 });
    await page.goto(`${WEB_BASE}/orders/sc-stage`, { waitUntil: 'domcontentloaded' });
    await page.locator('table, h1, input').first().waitFor({ state: 'visible', timeout: 15000 }).catch(() => {});
    const inp = page.locator('input[placeholder*="SC"], input[placeholder*="search" i], input[type="search"]').first();
    if (await inp.count()) { await inp.fill(scNumber); await page.waitForTimeout(1200); }
    await page.waitForTimeout(1000);
    await page.screenshot({ path: path.join(SCREENSHOT_DIR, filename), fullPage: true });
    console.log(`[SCREENSHOT] ${filename}`);
  } finally { await ctx.close(); }
}

const adminToken = await login(env.E2E_ADMIN_LOGIN, env.E2E_ADMIN_PASSWORD);
const depts = (await must('GET', '/api/v1/departments?page=0&size=20', adminToken)).json.items;
const secs = (await must('GET', '/api/v1/sections?page=0&size=50', adminToken)).json.items;
const units = (await must('GET', '/api/v1/units?page=0&size=20', adminToken)).json.items;
const deptId = depts.find((d) => d.name === 'E2E Production Dept')?.id || depts[0].id;
const secIh = secs.find((s) => s.code === 'E2E-SEC-IH')?.id || secs[0].id;
const secQc = secs.find((s) => s.code === 'E2E-SEC-QC')?.id || secs[0].id;
const secVnd = secs.find((s) => s.code === 'E2E-SEC-VND')?.id || secs[0].id;
const mmUnit = units.find((u) => (u.symbol || u.code || '').toLowerCase() === 'mm')?.id || units[0].id;

const pm = await createUser(adminToken, { name: `Comp PM ${suffix}`, employeeId: `CP-PM-${suffix}`, login: `cp_pm_${low}`, role: 'PM', sectionIds: [] }, deptId);
await must('PUT', `/api/v1/users/${pm.id}/access/permissions/WORK_RELEASE`, adminToken, { effect: 'ALLOW', reason: 'comp proof' });
const op1 = await createUser(adminToken, { name: `Comp Op1 ${suffix}`, employeeId: `CP-OP1-${suffix}`, login: `cp_op1_${low}`, role: 'OPERATOR', sectionIds: [secIh, secVnd] }, deptId);
const qc = await createUser(adminToken, { name: `Comp QC ${suffix}`, employeeId: `CP-QC-${suffix}`, login: `cp_qc_${low}`, role: 'QC', sectionIds: [secQc, secIh, secVnd] }, deptId);

const tol = (await must('POST', '/api/v1/parameters', adminToken, { code: `CP-TOL-${suffix}`, name: `Comp Dia ${suffix}`, kind: 'DYNAMIC', dataType: 'NUMERIC', unitId: mmUnit }, {}, 'tol param')).json;
// Note: use existing 10-op template from S2FIN or create fresh 10-op template with ALL 10 ops including the 3 vendor-named ones routed IN_HOUSE
const opDefs = [
  { code: `CP-01-${suffix}`, name: 'Turning', kind: 'IN_HOUSE', sectionId: secIh },
  { code: `CP-02-${suffix}`, name: 'Milling', kind: 'IN_HOUSE', sectionId: secIh },
  { code: `CP-03-${suffix}`, name: 'Heat Treatment', kind: 'IN_HOUSE', sectionId: secIh },
  { code: `CP-04-${suffix}`, name: 'Rough Grinding', kind: 'IN_HOUSE', sectionId: secIh },
  { code: `CP-05-${suffix}`, name: 'Sub-zero', kind: 'IN_HOUSE', sectionId: secIh },
  { code: `CP-06-${suffix}`, name: 'Cylindrical Grinding', kind: 'IN_HOUSE', sectionId: secIh },
  { code: `CP-07-${suffix}`, name: 'Hard Chrome', kind: 'IN_HOUSE', sectionId: secIh },
  { code: `CP-08-${suffix}`, name: 'Lapping', kind: 'IN_HOUSE', sectionId: secIh },
  { code: `CP-09-${suffix}`, name: 'Marking', kind: 'IN_HOUSE', sectionId: secIh },
  { code: `CP-10-${suffix}`, name: 'Final Inspection & Packing', kind: 'IN_HOUSE', sectionId: secIh },
];
const ops = [];
for (const d of opDefs) {
  const o = (await must('POST', '/api/v1/operations', adminToken, d, {}, d.code)).json;
  await must('POST', `/api/v1/operations/${o.id}/parameters`, adminToken, { parameterId: tol.id }, {}, `link ${d.code}`);
  ops.push(o);
}
const tpl = (await must('POST', '/api/v1/process-templates', adminToken, { code: `CP-TPL-${suffix}`, name: `Comp 10-Op ${suffix}`, operationIds: ops.map((o) => o.id) }, {}, 'tpl')).json;
await must('POST', `/api/v1/process-templates/${tpl.id}/activate`, adminToken, { version: tpl.version }, {}, 'act tpl');

const po = (await must('POST', '/api/v1/purchase-orders', adminToken, { poNumber: `CP-PO-${suffix}` }, {}, 'po')).json;
const SC_NUM = `SC-450-COMP-${suffix}`;
const PRODS = ['APG 45', 'Depth Collar 45'];
const sc = (await must('POST', '/api/v1/size-cards', adminToken, {
  scNumber: SC_NUM, poId: po.id, confirmCreateNew: true,
  products: PRODS.map((productName) => ({ productName, quantity: 2, set: false })),
}, {}, 'sc')).json;
const scId = sc.id;
const pA = sc.products.find((p) => p.productName === 'APG 45');
const pB = sc.products.find((p) => p.productName === 'Depth Collar 45');
for (const p of sc.products) {
  await must('PUT', `/api/v1/size-cards/${scId}/products/${p.id}/template`, adminToken, { templateId: tpl.id, version: p.version, confirmOverwriteDynamicValues: false }, {}, 'attach');
}
await importTolerances(adminToken, scId, PRODS, ops, tol.name);
for (const p of sc.products) {
  await must('POST', `/api/v1/size-cards/${scId}/products/${p.id}/confirm`, adminToken, undefined, {}, 'confirm');
  await must('POST', `/api/v1/size-cards/${scId}/products/${p.id}/material-issued`, adminToken, { reason: 'comp proof rm' }, { 'Idempotency-Key': idem(`rm-${p.id}`) }, 'rm');
}
const scStart = (await must('GET', `/api/v1/size-cards/${scId}`, adminToken)).json;
if (scStart.status !== 'ACTIVE') await must('POST', `/api/v1/size-cards/${scId}/start`, adminToken, { version: scStart.version }, {}, 'start');

const allSteps = (await must('GET', `/api/v1/worklists/sc-steps?scId=${scId}`, adminToken)).json.steps;
const stepsA = allSteps.filter((s) => s.scProductId === pA.id).sort((a, b) => a.stepOrder - b.stepOrder);
const stepsB = allSteps.filter((s) => s.scProductId === pB.id).sort((a, b) => a.stepOrder - b.stepOrder);

const browser = await chromium.launch({ executablePath: fs.existsSync(CHROME_PATH) ? CHROME_PATH : undefined, headless: true });
try {
  // Product A Step 1: pass 1, fail 1 -> reject & remake -> release remake -> finish Step 1
  await assignReleaseOpenSubmit(pm.token, op1, scId, pA.id, stepsA[0], 2);
  await qcDecide(qc.token, pA.id, stepsA[0].snapshotStepId, 1);
  const att = ((await must('GET', '/api/v1/qc/exceptions/attention?status=OPEN&page=0&size=100', pm.token)).json || []).filter((a) => a.scId === scId);
  await must('POST', '/api/v1/qc/exceptions/decide-and-execute', pm.token, {
    exceptions: [{ exceptionId: att[0].exceptionId, expectedVersion: att[0].version ?? 0 }],
    action: 'REJECT_AND_RESTART', reason: 'Remake proof',
  }, { 'Idempotency-Key': idem('rej') }, 'reject');

  const stRemake = await getStages(adminToken, SC_NUM);
  const replPiece = stRemake.find((r) => r.scProductId === pA.id && r.stageStatus === 'REJECTED_WAITING_RM')?.pieces?.[0];
  console.log('During pending remake:', stRemake.filter((r) => r.scProductId === pA.id).map((r) => `${r.stageStatus}:${r.stageQty}`));
  await must('POST', `/api/v1/qc/replacements/${replPiece.pieceId}/release`, pm.token, { note: 'RM arrived' }, { 'Idempotency-Key': idem('relrepl') }, 'relrepl');
  await assignReleaseOpenSubmit(pm.token, op1, scId, pA.id, stepsA[0], 1);
  await qcDecide(qc.token, pA.id, stepsA[0].snapshotStepId, 0);

  // Finish Product A steps 2..10
  for (let i = 1; i < stepsA.length; i++) {
    await assignReleaseOpenSubmit(pm.token, op1, scId, pA.id, stepsA[i], 2);
    await qcDecide(qc.token, pA.id, stepsA[i].snapshotStepId, 0);
  }
  const stAPacked = await getStages(adminToken, SC_NUM);
  const compAPacked = (await must('GET', `/api/v1/completion/sc/${scId}`, adminToken)).json;
  console.log('\n=== AFTER PRODUCT A FINISHED ALL 10 OPS ===');
  console.log('SC Stage:', stAPacked.map((r) => `${r.productName}:${r.stageStatus}=${r.stageQty}`));
  console.log('Completion API lifecycleStage:', compAPacked.lifecycleStage);
  await shot(browser, SC_NUM, `sc450-${suffix}-comp-01-product-packed.png`);

  // Finish Product B steps 1..10
  for (let i = 0; i < stepsB.length; i++) {
    await assignReleaseOpenSubmit(pm.token, op1, scId, pB.id, stepsB[i], 2);
    await qcDecide(qc.token, pB.id, stepsB[i].snapshotStepId, 0);
  }
  const stDelivered = await getStages(adminToken, SC_NUM);
  const compDelivered = (await must('GET', `/api/v1/completion/sc/${scId}`, adminToken)).json;
  const traceA = await must('GET', `/api/v1/traceability/sc-products/${pA.id}/pieces`, adminToken);
  const traceB = await must('GET', `/api/v1/traceability/sc-products/${pB.id}/pieces`, adminToken);
  console.log('\n=== AFTER PRODUCT B FINISHED ALL 10 OPS ===');
  console.log('SC Stage:', stDelivered.map((r) => `${r.productName}:${r.stageStatus}=${r.stageQty}`));
  console.log('Completion API lifecycleStage:', compDelivered.lifecycleStage, 'deliveredAt:', compDelivered.deliveredAt);
  console.log('Trace A stages:', traceA.json.map((p) => `${p.serialNumber}:${p.stageStatus}(${p.stageLabel})`));
  console.log('Trace B stages:', traceB.json.map((p) => `${p.serialNumber}:${p.stageStatus}(${p.stageLabel})`));
  await shot(browser, SC_NUM, `sc450-${suffix}-comp-02-delivered.png`);
  fs.writeFileSync(path.resolve('scripts/e2e/sc450/last-comp-proof.json'), JSON.stringify({
    suffix, scNumber: SC_NUM, scId, afterAPacked: { stages: stAPacked, lifecycleStage: compAPacked.lifecycleStage },
    afterDelivered: { stages: stDelivered, lifecycleStage: compDelivered.lifecycleStage, deliveredAt: compDelivered.deliveredAt },
    traceA: traceA.json.map((p) => ({ serial: p.serialNumber, status: p.status, stageStatus: p.stageStatus, stageLabel: p.stageLabel })),
    traceB: traceB.json.map((p) => ({ serial: p.serialNumber, status: p.status, stageStatus: p.stageStatus, stageLabel: p.stageLabel })),
  }, null, 2));
} finally { await browser.close(); }
