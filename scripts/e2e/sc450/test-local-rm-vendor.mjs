import fs from 'node:fs';
import crypto from 'node:crypto';
import { assertAllLocal } from './assert-local.mjs';

const API_BASE = process.env.E2E_API_BASE || 'http://localhost:8085';
const env = {};
for (const l of fs.readFileSync('.env', 'utf8').split(/\r?\n/)) {
  const m = l.match(/^\s*([A-Za-z0-9_]+)\s*=\s*(.*)\s*$/);
  if (m) env[m[1]] = m[2].replace(/^"|"$/g, '');
}
assertAllLocal({ rmBase: env.RM_API_BASE_URL, prodBase: API_BASE, env });
const idem = (tag) => `lrm-${tag}-${crypto.randomBytes(3).toString('hex')}`;

async function api(method, path, token, body, extraHeaders = {}) {
  const headers = { Accept: 'application/json', ...extraHeaders };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const res = await fetch(`${API_BASE}${path}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { json = { raw: text }; }
  return { status: res.status, json, text };
}

const adminAuth = (await api('POST', '/api/v1/auth/login', null, {
  login: env.E2E_ADMIN_LOGIN,
  password: env.E2E_ADMIN_PASSWORD,
})).json;
const token = adminAuth.accessToken;

const origCfg = (await api('GET', '/api/v1/vendor-requests/config', token)).json;
console.log('Original vendor config:', JSON.stringify(origCfg));

const rmVendorsRes = await api('GET', '/api/v1/vendor-requests/rm-vendors', token);
console.log('rm-vendors status:', rmVendorsRes.status, 'count:', rmVendorsRes.json?.length);
const rmVendor = rmVendorsRes.json?.[0];
if (!rmVendor) throw new Error('No RM vendor returned from local RM');
console.log('Using local RM vendor:', rmVendor.id, rmVendor.name);

const last = JSON.parse(fs.readFileSync('scripts/e2e/sc450/last-report.json', 'utf8'));
const scNumber = last.scNumber;
const scStages = (await api('GET', `/api/v1/sc-stages?q=${encodeURIComponent(scNumber)}&page=0&size=100`, token)).json.items;
const srgRow = scStages.find((i) => i.scNumber === scNumber && i.productName === 'SRG 45 (HM & LM)' && i.stageStatus === 'VENDOR_PENDING');
console.log('Found SRG VENDOR_PENDING row:', srgRow ? { scId: srgRow.scId, scProductId: srgRow.scProductId, qty: srgRow.stageQty } : null);

if (!srgRow) {
  throw new Error('Could not find SRG 45 VENDOR_PENDING row from last SC-450 run');
}

const stepsRes = await api('GET', `/api/v1/worklists/sc-steps?scId=${srgRow.scId}`, token);
const heatStep = (stepsRes.json?.steps || []).find((s) => s.scProductId === srgRow.scProductId && s.stepOrder === 3);
console.log('Heat Treatment step:', { snapshotStepId: heatStep?.snapshotStepId, operationId: heatStep?.operationId, kind: heatStep?.operationKind });

async function testWithQcMode(modeLabel, productionQcEnabled) {
  console.log(`\n--- Testing Vendor Flow with QC switch ${modeLabel} (productionQcEnabled=${productionQcEnabled}) ---`);
  const setRes = await api('PUT', '/api/v1/vendor-requests/settings', token, { productionQcEnabled });
  console.log('Set qcMode status:', setRes.status, setRes.json);

  // Mark 2 pieces via Production -> Local RM vendor request API
  const allocRes = await api('POST', '/api/v1/pm/waiting-queue/schedule-allocations', token, {
    allocations: [{
      scId: srgRow.scId,
      scProductId: srgRow.scProductId,
      snapshotStepId: heatStep.snapshotStepId,
      operationId: heatStep.operationId,
      type: 'VENDOR',
      quantity: 2,
      rmVendorId: rmVendor.id,
      date: null,
    }],
  });
  console.log('schedule-allocations VENDOR status:', allocRes.status, allocRes.text.slice(0, 400));

  // Wait 2s for async dispatch
  await new Promise((r) => setTimeout(r, 2500));

  const marksRes = await api('GET', `/api/v1/vendor-marks?scNumber=${encodeURIComponent(scNumber)}&page=0&size=50`, token);
  const marks = marksRes.json?.items || [];
  console.log('vendor-marks count for SC:', marks.length, 'statuses:', marks.map((m) => ({
    id: m.id, status: m.status, rmRequestStatus: m.rmRequestStatus, rmError: m.rmRequestError || m.lastError, qty: m.pieceCount || m.quantity,
  })).slice(0, 5));

  const stagesNow = (await api('GET', `/api/v1/sc-stages?q=${encodeURIComponent(scNumber)}&page=0&size=100`, token)).json.items
    .filter((i) => i.productName === 'SRG 45 (HM & LM)')
    .map((i) => `${i.stageStatus}:${i.stageQty}`);
  console.log('SRG 45 SC Stage now:', stagesNow);
}

try {
  await testWithQcMode('ON (PRODUCTION)', true);
  await testWithQcMode('OFF (RM)', false);
} finally {
  // Always restore original qcMode
  await api('PUT', '/api/v1/vendor-requests/settings', token, {
    productionQcEnabled: origCfg.productionQcEnabled,
  });
  console.log('\nRestored vendor qcMode to original:', origCfg.qcMode);
}
