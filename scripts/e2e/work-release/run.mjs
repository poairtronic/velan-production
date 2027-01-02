import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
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

const runId = `${Date.now().toString(36).slice(-5)}${Math.random().toString(36).slice(2, 4)}`.toUpperCase();
const idem = (tag) => `wr-${runId}-${tag}-${crypto.randomBytes(3).toString('hex')}`;

const results = [];
function record(id, item, expected, actual, status, evidence = '') {
  results.push({ id, item, expected, actual, status, evidence });
  console.log(`[${status}] ${id} | ${item} | ${actual}${evidence ? ` | ${evidence}` : ''}`);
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

async function login(loginName, password) {
  for (let attempt = 0; attempt < 6; attempt++) {
    const r = await api('POST', '/api/v1/auth/login', null, { login: loginName, password });
    if (r.status === 200 && r.json?.accessToken) {
      return { token: r.json.accessToken, user: r.json.user };
    }
    if (r.status === 429) {
      await new Promise((res) => setTimeout(res, 1500 * (attempt + 1)));
      continue;
    }
    throw new Error(`Login failed for ${loginName}: HTTP ${r.status}`);
  }
  throw new Error(`Login failed for ${loginName}: HTTP 429 after retries`);
}

async function createFreshUser(adminToken, spec, deptId) {
  const created = await api('POST', '/api/v1/users', adminToken, {
    name: spec.name,
    employeeId: spec.employeeId,
    departmentId: deptId,
    login: spec.login,
    role: spec.role,
    sectionIds: spec.sectionIds,
  });
  if (created.status !== 201) {
    throw new Error(`Create user failed for ${spec.login}: HTTP ${created.status} ${created.text}`);
  }
  const userId = created.json.user.id;
  const tempPw = created.json.temporaryPassword;
  const tmpAuth = await login(spec.login, tempPw);
  const finalPw = `E2eWr!${runId}${Math.random().toString(36).slice(2, 6)}`;
  const ch = await api('POST', '/api/v1/auth/change-password', tmpAuth.token, {
    currentPassword: tempPw,
    newPassword: finalPw,
  });
  if (ch.status !== 200 && ch.status !== 204) {
    throw new Error(`change-password failed for ${spec.login}: HTTP ${ch.status} ${ch.text}`);
  }
  const auth = await login(spec.login, finalPw);
  return { id: userId, login: spec.login, password: finalPw, token: auth.token };
}

async function createFreshSc(adminToken, poId, scNumber, productName, quantity, templateId) {
  const scRes = await api('POST', '/api/v1/size-cards', adminToken, {
    scNumber,
    poId,
    confirmCreateNew: true,
    products: [{ productName, quantity, set: false }],
  });
  if (scRes.status !== 201) {
    throw new Error(`Create SC ${scNumber} failed: HTTP ${scRes.status} ${scRes.text}`);
  }
  const scId = scRes.json.id;
  const prod = scRes.json.products[0];
  const sel = await api('PUT', `/api/v1/size-cards/${scId}/products/${prod.id}/template`, adminToken, {
    templateId,
    version: prod.version,
    confirmOverwriteDynamicValues: false,
  });
  if (sel.status !== 200) {
    throw new Error(`Attach template to ${scNumber} failed: HTTP ${sel.status} ${sel.text}`);
  }
  const conf = await api('POST', `/api/v1/size-cards/${scId}/products/${prod.id}/confirm`, adminToken);
  if (conf.status !== 200 && conf.status !== 204) {
    throw new Error(`Confirm design on ${scNumber} failed: HTTP ${conf.status} ${conf.text}`);
  }
  const mat = await api(
    'POST',
    `/api/v1/size-cards/${scId}/products/${prod.id}/material-issued`,
    adminToken,
    { reason: `WR E2E ${runId} material issued` },
    { 'Idempotency-Key': idem(`mat-${scNumber}`) },
  );
  if (mat.status !== 200 && mat.status !== 201 && mat.status !== 204) {
    throw new Error(`Material issue on ${scNumber} failed: HTTP ${mat.status} ${mat.text}`);
  }
  const detailBeforeStart = await api('GET', `/api/v1/size-cards/${scId}`, adminToken);
  if (detailBeforeStart.json.status !== 'ACTIVE') {
    const start = await api('POST', `/api/v1/size-cards/${scId}/start`, adminToken, {
      version: detailBeforeStart.json.version,
    });
    if (start.status !== 200) {
      throw new Error(`Start SC ${scNumber} failed: HTTP ${start.status} ${start.text}`);
    }
  }
  const stepsRes = await api('GET', `/api/v1/worklists/sc-steps?scId=${scId}`, adminToken);
  const steps = (stepsRes.json?.steps || []).sort((a, b) => a.stepOrder - b.stepOrder);
  return { scId, scNumber, scProductId: prod.id, productName, quantity, steps };
}

async function uiLogin(page, loginName, password) {
  await page.goto(`${WEB_BASE}/login`, { waitUntil: 'domcontentloaded' });
  await page.locator('input[type="text"], input[name="login"]').first().fill(loginName);
  await page.locator('input[type="password"]').first().fill(password);
  await page.locator('button[type="submit"]').first().click();
  await page.waitForURL((u) => !u.pathname.includes('/login'), { timeout: 15000 });
}

async function main() {
  const adminToken = (await login(ADMIN_LOGIN, ADMIN_PASSWORD)).token;
  const deptsRes = await api('GET', '/api/v1/departments?page=0&size=20', adminToken);
  const opsRes = await api('GET', '/api/v1/operations?page=0&size=50', adminToken);
  const vendorsRes = await api('GET', '/api/v1/vendors?page=0&size=10', adminToken);

  const deptId = deptsRes.json?.items?.[0]?.id;
  const ops = opsRes.json?.items || [];
  const opIh = ops.find((o) => o.name === 'E2E Turning' && o.kind === 'IN_HOUSE' && o.active);
  const opQc = ops.find((o) => o.name === 'E2E Final QC' && o.kind === 'QC' && o.active);
  const secIh = opIh.sectionId;
  const secQc = opQc.sectionId;
  const localVendorId = vendorsRes.json?.items?.[0]?.id;

  const low = runId.toLowerCase();
  const pmNoRel = await createFreshUser(
    adminToken,
    { name: `WR PM NoRel ${runId}`, employeeId: `WR-PMN-${runId}`, login: `wr_pmn_${low}`, role: 'PM', sectionIds: [] },
    deptId,
  );
  const pmRel = await createFreshUser(
    adminToken,
    { name: `WR PM Rel ${runId}`, employeeId: `WR-PMR-${runId}`, login: `wr_pmr_${low}`, role: 'PM', sectionIds: [] },
    deptId,
  );
  const op1 = await createFreshUser(
    adminToken,
    { name: `WR Op1 ${runId}`, employeeId: `WR-OP1-${runId}`, login: `wr_op1_${low}`, role: 'OPERATOR', sectionIds: [secIh] },
    deptId,
  );
  const op2 = await createFreshUser(
    adminToken,
    { name: `WR Op2 ${runId}`, employeeId: `WR-OP2-${runId}`, login: `wr_op2_${low}`, role: 'OPERATOR', sectionIds: [secIh] },
    deptId,
  );
  const qc1 = await createFreshUser(
    adminToken,
    { name: `WR QC1 ${runId}`, employeeId: `WR-QC1-${runId}`, login: `wr_qc1_${low}`, role: 'QC', sectionIds: [secQc, secIh] },
    deptId,
  );

  await api('PUT', `/api/v1/users/${pmRel.id}/access/permissions/WORK_RELEASE`, adminToken, {
    effect: 'ALLOW',
    reason: `Grant WORK_RELEASE alone for run ${runId}`,
  });

  const tplRes = await api('POST', '/api/v1/process-templates', adminToken, {
    code: `WR-TPL-${runId}`,
    name: `WR E2E Flow ${runId}`,
    description: '2-step E2E template (IN_HOUSE -> QC)',
    operationIds: [opIh.id, opQc.id],
  });
  if (tplRes.status !== 201) throw new Error(`Create template failed: HTTP ${tplRes.status} ${tplRes.text}`);
  await api('POST', `/api/v1/process-templates/${tplRes.json.id}/activate`, adminToken, { version: tplRes.json.version });
  const tplId = tplRes.json.id;

  const poRes = await api('POST', '/api/v1/purchase-orders', adminToken, { poNumber: `WR-PO-${runId}` });
  if (poRes.status !== 201) throw new Error(`Create PO failed: HTTP ${poRes.status} ${poRes.text}`);
  const poId = poRes.json.id;

  const scMain = await createFreshSc(adminToken, poId, `WR-SC-MAIN-${runId}`, `WR Part Main ${runId}`, 12, tplId);
  const scFuture = await createFreshSc(adminToken, poId, `WR-SC-FUT-${runId}`, `WR Part Future ${runId}`, 2, tplId);
  const scPull = await createFreshSc(adminToken, poId, `WR-SC-PB-${runId}`, `WR Part PullBack ${runId}`, 2, tplId);
  const scReassign = await createFreshSc(adminToken, poId, `WR-SC-RA-${runId}`, `WR Part Reassign ${runId}`, 2, tplId);
  const scVendor = await createFreshSc(adminToken, poId, `WR-SC-VND-${runId}`, `WR Part Vendor ${runId}`, 2, tplId);

  const mainStep1 = scMain.steps[0];
  const futStep1 = scFuture.steps[0];
  const pullStep1 = scPull.steps[0];
  const raStep1 = scReassign.steps[0];
  const vndStep1 = scVendor.steps[0];

  const today = istDate(0);
  const tomorrow = istDate(1);
  const laterDate = istDate(3);

  const unrelBefore = (await api('GET', '/api/v1/daily-priority/unreleased', pmRel.token)).json.totalCount;
  const auditBefore = (await api('GET', '/api/v1/admin/audit-logs?page=0&size=20', adminToken)).json?.totalElements ?? 0;

  await api('POST', '/api/v1/pm/waiting-queue/schedule-allocations', pmNoRel.token, {
    allocations: [
      { scId: scMain.scId, scProductId: scMain.scProductId, snapshotStepId: mainStep1.snapshotStepId, operationId: mainStep1.operationId, type: 'IN_HOUSE', quantity: 10, userId: op1.id, date: null },
      { scId: scFuture.scId, scProductId: scFuture.scProductId, snapshotStepId: futStep1.snapshotStepId, operationId: futStep1.operationId, type: 'IN_HOUSE', quantity: 2, userId: op1.id, date: null },
      { scId: scPull.scId, scProductId: scPull.scProductId, snapshotStepId: pullStep1.snapshotStepId, operationId: pullStep1.operationId, type: 'IN_HOUSE', quantity: 2, userId: op1.id, date: null },
      { scId: scReassign.scId, scProductId: scReassign.scProductId, snapshotStepId: raStep1.snapshotStepId, operationId: raStep1.operationId, type: 'IN_HOUSE', quantity: 2, userId: op1.id, date: null },
    ],
  });

  const unrelAfterAssign = (await api('GET', '/api/v1/daily-priority/unreleased', pmRel.token)).json;
  const mainUnrel = unrelAfterAssign.items.find((i) => i.scId === scMain.scId);
  const futUnrel = unrelAfterAssign.items.find((i) => i.scId === scFuture.scId);
  const pullUnrel = unrelAfterAssign.items.find((i) => i.scId === scPull.scId);
  const raUnrel = unrelAfterAssign.items.find((i) => i.scId === scReassign.scId);

  // ── 3. PARTIAL RELEASE 4 + 3 = 7, 3 UNRELEASED ──
  const rel4 = await api('POST', '/api/v1/daily-priority/release', pmRel.token, {
    releaseDate: today,
    lines: [{ entryId: mainUnrel.id, quantity: 4 }],
  });
  const rel3 = await api('POST', '/api/v1/daily-priority/release', pmRel.token, {
    releaseDate: today,
    lines: [{ entryId: mainUnrel.id, quantity: 3 }],
  });
  const unrelAfterPartial = (await api('GET', '/api/v1/daily-priority/unreleased', pmRel.token)).json;
  const mainRemaining = unrelAfterPartial.items.find((i) => i.id === mainUnrel.id);
  const releasedToday = (await api('GET', `/api/v1/daily-priority?priorityDate=${today}&operatorId=${op1.id}`, pmRel.token)).json;
  const mainReleasedEntry = (releasedToday.entries || []).find((e) => e.scId === scMain.scId);
  record(
    '3',
    'Partial release 4 + 3 merges to 7 released, 3 left unreleased, rank at end',
    'rel4=200, rel3=200 (merged=true), released=7, unreleased=3',
    `rel4=${rel4.status}, rel3=${rel3.status} (merged=${rel3.json?.items?.[0]?.merged}), released=${mainReleasedEntry?.targetQuantity}, unreleased=${mainRemaining?.pieceCount}, rank=${mainReleasedEntry?.priorityRank}`,
    rel4.status === 200 && rel3.status === 200 && rel3.json?.items?.[0]?.merged === true && mainReleasedEntry?.targetQuantity === 7 && mainRemaining?.pieceCount === 3 ? 'PASS' : 'FAIL',
  );

  // ── 4. DOUBLE-CLICK / CONCURRENT RELEASE ──
  const [c1, c2] = await Promise.all([
    api('POST', '/api/v1/daily-priority/release', pmRel.token, {
      releaseDate: today,
      lines: [{ entryId: mainUnrel.id, quantity: 2 }],
    }),
    api('POST', '/api/v1/daily-priority/release', adminToken, {
      releaseDate: today,
      lines: [{ entryId: mainUnrel.id, quantity: 2 }],
    }),
  ]);
  const statuses = [c1.status, c2.status].sort((a, b) => a - b);
  const afterRaceEntry = ((await api('GET', `/api/v1/daily-priority?priorityDate=${today}&operatorId=${op1.id}`, pmRel.token)).json.entries || []).find((e) => e.scId === scMain.scId);
  const afterRaceUnrel = (await api('GET', '/api/v1/daily-priority/unreleased', pmRel.token)).json.items.find((i) => i.id === mainUnrel.id);
  const totalAfterRace = (afterRaceEntry?.targetQuantity ?? 0) + (afterRaceUnrel?.pieceCount ?? 0);
  record(
    '4',
    'Double-click & concurrent 2-user release: no duplicate or over-release',
    'one 200 + one 4xx, total=10',
    `statuses=[${statuses.join(',')}], released=${afterRaceEntry?.targetQuantity}, unreleased=${afterRaceUnrel?.pieceCount}, total=${totalAfterRace}`,
    statuses[0] === 200 && statuses[1] >= 400 && totalAfterRace === 10 ? 'PASS' : 'FAIL',
  );

  // ── 1. RELEASE TODAY -> MY WORK -> JOB BOARD -> OPEN -> SAVE ──
  const op1MyWork = (await api('GET', `/api/v1/worklists/operator?date=${today}`, op1.token)).json;
  const inMyWork = (op1MyWork.entries || []).some((e) => e.entryId === mainReleasedEntry.id);
  const op1Board = (await api('GET', '/api/v1/worklists/operator/active-entries', op1.token)).json;
  const inJobBoard = (op1Board.entries || []).some((e) => e.entryId === mainReleasedEntry.id);
  const gridRes = await api('GET', `/api/v1/piece-operations/grid?entryId=${mainReleasedEntry.id}`, op1.token);
  const openRes = await api('POST', '/api/v1/piece-operations/open', op1.token, { entryId: mainReleasedEntry.id }, { 'Idempotency-Key': idem('open') });
  record(
    '1',
    'Released today visible in My Work & Job Board, opens cleanly',
    'inMyWork=true, inJobBoard=true, grid=200, open=200',
    `inMyWork=${inMyWork}, inJobBoard=${inJobBoard}, grid=${gridRes.status}, open=${openRes.status}`,
    inMyWork && inJobBoard && gridRes.status === 200 && openRes.status === 200 ? 'PASS' : 'FAIL',
  );

  // ── 2. RELEASE TOMORROW / LATER -> UPCOMING IN MY WORK, HIDDEN FROM JOB BOARD, BLOCKED ON OPEN ──
  const relFut = await api('POST', '/api/v1/daily-priority/release', pmRel.token, {
    releaseDate: tomorrow,
    lines: [{ entryId: futUnrel.id, quantity: 2 }],
  });
  const op1MyWorkToday = (await api('GET', `/api/v1/worklists/operator?date=${today}`, op1.token)).json;
  const futInToday = (op1MyWorkToday.entries || []).some((e) => e.entryId === futUnrel.id);
  const op1MyWorkTomorrow = (await api('GET', `/api/v1/worklists/operator?date=${tomorrow}`, op1.token)).json;
  const futInTomorrow = (op1MyWorkTomorrow.entries || []).some((e) => e.entryId === futUnrel.id);
  const unrelInTomorrow = (op1MyWorkTomorrow.entries || []).some((e) => e.entryId === mainUnrel.id);
  const op1JobBoard = (await api('GET', '/api/v1/worklists/operator/active-entries', op1.token)).json;
  const futInJobBoard = (op1JobBoard.entries || []).some((e) => e.entryId === futUnrel.id);
  const futGrid = await api('GET', `/api/v1/piece-operations/grid?entryId=${futUnrel.id}`, op1.token);
  const pastRel = await api('POST', '/api/v1/daily-priority/release', pmRel.token, {
    releaseDate: istDate(-1),
    lines: [{ entryId: futUnrel.id, quantity: 1 }],
  });
  record(
    'UPCOMING',
    'Future date shows RELEASED job as Upcoming in My Work; unreleased absent; Job Board unchanged; open/save blocked',
    'futInTomorrow=true, unrelInTomorrow=false, futInToday=false, futInJobBoard=false, futGrid=422',
    `futInTomorrow=${futInTomorrow}, unrelInTomorrow=${unrelInTomorrow}, futInToday=${futInToday}, futInJobBoard=${futInJobBoard}, futGrid=${futGrid.status}, pastRel=${pastRel.status}`,
    relFut.status === 200 && futInTomorrow && !unrelInTomorrow && !futInToday && !futInJobBoard && futGrid.status === 422 && pastRel.status === 400 ? 'PASS' : 'FAIL',
  );

  // ── 5. WRONG OPERATOR ON A RELEASED JOB -> BLOCKED ──
  const wrongOpRes = await api('GET', `/api/v1/piece-operations/grid?entryId=${mainReleasedEntry.id}`, op2.token);
  record(
    '5',
    'Wrong operator blocked on RELEASED job',
    'HTTP 403',
    `HTTP ${wrongOpRes.status}: ${wrongOpRes.json?.message || ''}`,
    wrongOpRes.status === 403 ? 'PASS' : 'FAIL',
  );

  // ── 6. PULL BACK: UNTOUCHED WORKS + REJECTED AFTER LIVE DRAFT SAVE ──
  const relPull = await api('POST', '/api/v1/daily-priority/release', pmRel.token, {
    releaseDate: today,
    lines: [{ entryId: pullUnrel.id, quantity: 2 }],
  });
  const pbOk = await api('POST', `/api/v1/daily-priority/entries/${pullUnrel.id}/pull-back`, pmRel.token);
  const unrelAfterPb = (await api('GET', '/api/v1/daily-priority/unreleased', pmRel.token)).json.items.some((i) => i.id === pullUnrel.id);
  record(
    'PB-OK',
    'Pull back untouched released entry returns it to Unreleased',
    'rel=200, pullBack=200, backInUnreleased=true',
    `rel=${relPull.status}, pullBack=${pbOk.status}, backInUnreleased=${unrelAfterPb}`,
    relPull.status === 200 && pbOk.status === 200 && unrelAfterPb ? 'PASS' : 'FAIL',
  );

  // Live draft save on mainReleasedEntry -> pull back MUST be rejected with 409!
  const gridForSave = (await api('GET', `/api/v1/piece-operations/grid?entryId=${mainReleasedEntry.id}`, op1.token)).json;
  const firstRow = gridForSave?.rows?.[0];
  const firstParam = gridForSave?.parameters?.[0];
  let pbDraftStatus = 'NOT RUN';
  let pbDraftDetail = 'no parameter or row found';
  if (firstRow && firstParam) {
    const paramId = firstParam.parameterId || firstParam.id || firstParam.stepParameterId;
    const paramKind = String(firstParam.dataType || firstParam.kind || '').toUpperCase();
    const draftVal = paramKind.includes('BOOL') ? true : paramKind.includes('NUM') || paramKind.includes('DYNAMIC') ? 10.5 : 'OK';
    const saveRes = await api('PUT', '/api/v1/piece-operations/grid', op1.token, {
      entryId: mainReleasedEntry.id,
      rows: [
        {
          pieceOperationId: firstRow.pieceOperationId,
          version: firstRow.version,
          cells: [{ stepParameterId: paramId, value: draftVal }],
        },
      ],
    });
    const pbAfterDraft = await api('POST', `/api/v1/daily-priority/entries/${mainReleasedEntry.id}/pull-back`, pmRel.token);
    pbDraftStatus = saveRes.status === 200 && pbAfterDraft.status === 409 ? 'PASS' : 'FAIL';
    pbDraftDetail = `save=${saveRes.status}${saveRes.status !== 200 ? ` (${JSON.stringify(saveRes.json?.fieldErrors || saveRes.json?.message)} param=${JSON.stringify(firstParam)})` : ''}, pullBackAfterDraft=${pbAfterDraft.status}: ${pbAfterDraft.json?.message || ''}`;
  }
  record(
    'PB-DRAFT',
    'Pull back rejected live after operator saves a draft value',
    'save=200, pullBack=409 Conflict',
    pbDraftDetail,
    pbDraftStatus,
  );

  // ── 7. REASSIGN RELEASED ENTRY (keeps isReleased=true, no 500) + PM w/o WORK_RELEASE blocked ──
  const relRa = await api('POST', '/api/v1/daily-priority/release', pmRel.token, {
    releaseDate: laterDate,
    lines: [{ entryId: raUnrel.id, quantity: 2 }],
  });
  const raTargetId = relRa.json?.items?.[0]?.targetEntryId;
  const raEntryBefore = ((await api('GET', `/api/v1/daily-priority?priorityDate=${laterDate}`, pmRel.token)).json.entries || []).find((e) => e.id === raTargetId);
  const reassignRes = await api('POST', `/api/v1/daily-priority/entries/${raTargetId}/reassign`, pmRel.token, {
    newOperatorId: op2.id,
    reason: `E2E reassign released entry ${runId}`,
    version: raEntryBefore?.version ?? 0,
  });
  const pmNoRelReassign = await api('POST', `/api/v1/daily-priority/entries/${raTargetId}/reassign`, pmNoRel.token, {
    newOperatorId: op1.id,
    reason: `Blocked without WORK_RELEASE ${runId}`,
    version: reassignRes.json?.version ?? 0,
  });
  const pmNoRelRemove = await api('POST', `/api/v1/daily-priority/entries/${raTargetId}/remove`, pmNoRel.token, {
    reason: `Blocked without WORK_RELEASE ${runId}`,
    version: reassignRes.json?.version ?? 0,
  });
  record(
    '7',
    'Reassign released keeps isReleased=true; PM w/o WORK_RELEASE blocked on reassign & remove',
    'reassign=200 & isReleased=true, pmNoRel=403',
    `reassign=${reassignRes.status}, isReleased=${reassignRes.json?.isReleased}, pmNoRelReassign=${pmNoRelReassign.status}, pmNoRelRemove=${pmNoRelRemove.status}`,
    reassignRes.status === 200 && reassignRes.json?.isReleased === true && pmNoRelReassign.status === 403 && pmNoRelRemove.status === 403 ? 'PASS' : 'FAIL',
  );

  // ── 8. CARRY-FORWARD ──
  const cfRes = await api('GET', `/api/v1/worklists/operator?date=${today}`, op1.token);
  record(
    '8',
    'Carry-forward query keeps released unfinished work visible on My Work',
    'HTTP 200 with released entries',
    `HTTP ${cfRes.status}, entries=${(cfRes.json?.entries || []).length}`,
    cfRes.status === 200 && (cfRes.json?.entries || []).length >= 1 ? 'PASS' : 'FAIL',
  );

  // ── 9. QC VERIFICATION QUEUE ──
  const qcSummary = await api('GET', '/api/v1/worklists/qc/summary', qc1.token);
  record(
    '9',
    'QC verification queue never hidden by release flag',
    'HTTP 200',
    `HTTP ${qcSummary.status}, items=${(qcSummary.json?.items || []).length}`,
    qcSummary.status === 200 ? 'PASS' : 'FAIL',
  );

  // ── REORDER on today's released list for op1 ──
  const relPull2 = await api('POST', '/api/v1/daily-priority/release', pmRel.token, {
    releaseDate: today,
    lines: [{ entryId: pullUnrel.id, quantity: 2 }],
  });
  const op1TodayList = (await api('GET', `/api/v1/daily-priority?priorityDate=${today}&operatorId=${op1.id}`, pmRel.token)).json.entries || [];
  const activeOp1 = op1TodayList.filter((e) => e.status === 'ACTIVE').sort((a, b) => a.priorityRank - b.priorityRank);
  if (activeOp1.length >= 2) {
    const reversed = [...activeOp1].reverse().map((e) => ({ id: e.id, version: e.version }));
    const reorderRes = await api('PUT', '/api/v1/daily-priority/reorder', pmRel.token, {
      priorityDate: today,
      operatorId: op1.id,
      items: reversed,
    });
    const newFirst = reorderRes.json?.entries?.[0]?.id;
    record(
      'REORDER',
      'Reorder released entries swaps rank cleanly',
      `200, first=${reversed[0].id}`,
      `HTTP ${reorderRes.status}, first=${newFirst}`,
      reorderRes.status === 200 && newFirst === reversed[0].id ? 'PASS' : 'FAIL',
    );
  } else {
    record('REORDER', 'Reorder released entries', '>=2 active entries', `only ${activeOp1.length}`, 'NOT RUN');
  }

  // ── 10. VENDOR MARKING WITH VALID rmVendorId SUCCEEDS ──
  const rmVendorsRes = await api('GET', '/api/v1/vendor-requests/rm-vendors', adminToken);
  const firstRmVendor = (rmVendorsRes.json || []).find((v) => v.active !== false);
  if (firstRmVendor) {
    const vRes = await api('POST', '/api/v1/pm/waiting-queue/schedule-allocations', pmNoRel.token, {
      allocations: [
        {
          scId: scVendor.scId,
          scProductId: scVendor.scProductId,
          snapshotStepId: vndStep1.snapshotStepId,
          operationId: vndStep1.operationId,
          type: 'VENDOR',
          quantity: 2,
          userId: null,
          date: null,
          vendorId: null,
          rmVendorId: firstRmVendor.id,
          rmVendorCode: firstRmVendor.code,
          rmVendorName: firstRmVendor.name,
        },
      ],
    });
    record(
      'VENDOR-LIVE',
      'Vendor marking with valid rmVendorId succeeds',
      'HTTP 200, totalScheduled=2',
      `HTTP ${vRes.status}: ${vRes.json?.message || `totalScheduled=${vRes.json?.totalScheduled}`}`,
      vRes.status === 200 && vRes.json?.totalScheduled === 2 ? 'PASS' : 'FAIL',
    );
  } else {
    record('VENDOR-LIVE', 'Vendor marking with valid rmVendorId', 'active RM vendor', `rmVendors HTTP ${rmVendorsRes.status}`, 'NOT RUN');
  }

  // ── 11. TOTALS & AUDIT ROWS ──
  const auditAfter = (await api('GET', '/api/v1/admin/audit-logs?page=0&size=50', adminToken)).json;
  const auditTotalAfter = auditAfter?.totalElements ?? 0;
  const auditItems = auditAfter?.items || auditAfter?.content || [];
  const hasAssignAudit = auditItems.some((a) => JSON.stringify(a).includes('WORK_ASSIGNED_UNRELEASED'));
  const hasReleaseAudit = auditItems.some((a) => JSON.stringify(a).includes('WORK_RELEASED'));
  record(
    '11',
    'Totals & audit rows updated after assign and release',
    'auditTotalAfter > auditBefore, assign & release audits present',
    `auditBefore=${auditBefore}, auditAfter=${auditTotalAfter}, hasAssign=${hasAssignAudit}, hasRelease=${hasReleaseAudit}, unrelBefore=${unrelBefore}, unrelAfter=${unrelAfterAssign.totalCount}`,
    auditTotalAfter > auditBefore && hasAssignAudit && hasReleaseAudit && unrelAfterAssign.totalCount > unrelBefore ? 'PASS' : 'FAIL',
  );

  // ── PLAYWRIGHT: Operator sees released-today SC and hides tomorrow-released SC ──
  const browser = await chromium.launch({
    headless: true,
    executablePath: fs.existsSync(CHROME_PATH) ? CHROME_PATH : undefined,
  });
  try {
    const ctx = await browser.newContext();
    const page = await ctx.newPage();
    await uiLogin(page, op1.login, op1.password);
    await page.goto(`${WEB_BASE}/execution/my-work`, { waitUntil: 'domcontentloaded' });
    await page.waitForTimeout(2000);
    const mwText = (await page.locator('body').textContent()) || '';
    const seesScMain = mwText.includes(scMain.scNumber);
    const hidesScFuture = !mwText.includes(scFuture.scNumber);
    record(
      'PW1',
      'Playwright: Operator My Work shows today-released SC & hides tomorrow-released SC',
      `shows ${scMain.scNumber}, hides ${scFuture.scNumber}`,
      `seesScMain=${seesScMain}, hidesScFuture=${hidesScFuture}`,
      seesScMain && hidesScFuture ? 'PASS' : 'FAIL',
    );
    // Select tomorrow on My Work -> MUST show "Upcoming – opens on <tomorrow>" and NO Open Job button!
    await page.locator('input[type="date"]').first().fill(tomorrow);
    await page.waitForTimeout(1500);
    const tmrText = (await page.locator('body').textContent()) || '';
    const seesFutureSc = tmrText.includes(scFuture.scNumber);
    const seesUpcomingLabel = tmrText.includes(`Upcoming – opens on ${tomorrow}`);
    const openBtnCount = await page.getByRole('button', { name: 'Open Job' }).count();
    record(
      'PW-UPCOMING',
      'Playwright: Tomorrow view shows released SC as Upcoming with NO Open Job button',
      `shows ${scFuture.scNumber}, Upcoming label, 0 Open Job buttons`,
      `seesFutureSc=${seesFutureSc}, seesUpcomingLabel=${seesUpcomingLabel}, openBtnCount=${openBtnCount}`,
      seesFutureSc && seesUpcomingLabel && openBtnCount === 0 ? 'PASS' : 'FAIL',
    );
    await ctx.close();
  } finally {
    await browser.close();
  }

  const passed = results.filter((r) => r.status === 'PASS').length;
  const failed = results.filter((r) => r.status === 'FAIL').length;
  const notRun = results.filter((r) => r.status === 'NOT RUN').length;
  console.log(`\nSUMMARY: ${passed} PASS, ${failed} FAIL, ${notRun} NOT RUN (total ${results.length})`);
  fs.writeFileSync(
    path.resolve('scripts/e2e/work-release/last-report.json'),
    JSON.stringify({ runId, timestamp: new Date().toISOString(), passed, failed, notRun, results }, null, 2),
  );
  if (failed > 0) process.exit(1);
}

main().catch((err) => {
  console.error('E2E ERROR:', err.message);
  process.exit(1);
});
