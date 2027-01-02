import fs from 'node:fs';
import crypto from 'node:crypto';
import { formatRedacted } from './redact.mjs';
import { assertAllLocal } from './assert-local.mjs';

const RM_BASE = process.env.E2E_RM_BASE || 'http://localhost:3002/api';
const PROD_BASE = process.env.E2E_API_BASE || 'http://localhost:8085';
const suffix = (process.env.E2E_RUN_SUFFIX || 'LRMV1').toUpperCase();
const idem = (tag) => `lrm-${suffix}-${tag}-${crypto.randomBytes(3).toString('hex')}`;

const env = {};
for (const l of fs.readFileSync('.env', 'utf8').split(/\r?\n/)) {
  const m = l.match(/^\s*([A-Za-z0-9_]+)\s*=\s*(.*)\s*$/);
  if (m) env[m[1]] = m[2].replace(/^"|"$/g, '');
}
assertAllLocal({ rmBase: RM_BASE, prodBase: PROD_BASE, env });
const rmEnv = {};
for (const l of fs.readFileSync('C:\\Users\\Admin\\OneDrive\\Desktop\\rm-workflow-system\\backend\\.env', 'utf8').split(/\r?\n/)) {
  const m = l.match(/^\s*([A-Za-z0-9_]+)\s*=\s*(.*)\s*$/);
  if (m) rmEnv[m[1]] = m[2].replace(/^"|"$/g, '');
}
const rmKey = rmEnv.INTEGRATION_API_KEY;
const rmAdminPass = rmEnv.SEED_DEFAULT_PASSWORD;

async function req(name, method, url, headers = {}, body = undefined) {
  const h = { Accept: 'application/json', ...headers };
  if (body !== undefined) h['Content-Type'] = 'application/json';
  const res = await fetch(url, { method, headers: h, body: body !== undefined ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { json = { raw: text }; }
  console.log(`\n[${name}] ${method} ${url}`);
  if (body !== undefined) console.log('  REQ:', formatRedacted(body, 600));
  console.log(`  RES: HTTP ${res.status}`, formatRedacted(text, 700));
  return { status: res.status, json, text };
}

async function checkStageAndTrace(prodH, label, scId, scNumber) {
  const stRes = await fetch(`${PROD_BASE}/api/v1/sc-stages?q=${encodeURIComponent(scNumber)}&page=0&size=100`, { headers: prodH }).then((r) => r.json());
  const rows = (stRes.items || []).filter((i) => i.scNumber === scNumber);
  const stageMap = {};
  for (const r of rows) stageMap[`${r.stageStatus} (${r.currentStage})`] = (stageMap[`${r.stageStatus} (${r.currentStage})`] || 0) + r.stageQty;
  const tr = await fetch(`${PROD_BASE}/api/v1/traceability/scs/${scId}`, { headers: prodH }).then((r) => r.json());
  const traceMap = {};
  for (const p of tr.products || []) {
    const pieces = await fetch(`${PROD_BASE}/api/v1/traceability/sc-products/${p.scProductId}/pieces`, { headers: prodH }).then((r) => r.json());
    for (const pc of Array.isArray(pieces) ? pieces : []) {
      const k = `${pc.stageStatus} (${pc.stageLabel})`;
      traceMap[k] = (traceMap[k] || 0) + 1;
    }
  }
  const match = JSON.stringify(Object.entries(stageMap).sort()) === JSON.stringify(Object.entries(traceMap).sort());
  console.log(`  [CHECK ${label}] SC Stage=${JSON.stringify(stageMap)} | Trace=${JSON.stringify(traceMap)} | MATCH=${match}`);
  return { stageMap, traceMap, match, rows };
}

// Use real local RM admin user (dev-token uses a non-existent FK UUID)
let rmAuth = await req('RM login', 'POST', `${RM_BASE}/auth/login`, {}, {
  email: 'admin@airtronic.com',
  password: rmAdminPass,
});
if (rmAuth.status !== 200 && rmAuth.status !== 201) {
  rmAuth = await req('RM dev-token fallback', 'POST', `${RM_BASE}/auth/dev-token`, {}, {});
}
const rmH = { Authorization: `Bearer ${rmAuth.json.accessToken}` };
const prodAuth = await req('PROD login', 'POST', `${PROD_BASE}/api/v1/auth/login`, {}, {
  login: env.E2E_ADMIN_LOGIN,
  password: env.E2E_ADMIN_PASSWORD,
});
const prodH = { Authorization: `Bearer ${prodAuth.json.accessToken}` };

const origCfg = (await req('PROD vendor config', 'GET', `${PROD_BASE}/api/v1/vendor-requests/config`, prodH)).json;
const rmVendors = (await req('PROD rm-vendors', 'GET', `${PROD_BASE}/api/v1/vendor-requests/rm-vendors`, prodH)).json;
const rmVendor = rmVendors[0];
console.log('Using local RM vendor:', rmVendor.id, rmVendor.name);

// Find a stocked product + bin in local RM so material issue succeeds cleanly
const invRes = await req('RM inventory/products', 'GET', `${RM_BASE}/products`, rmH);
const products = Array.isArray(invRes.json) ? invRes.json : invRes.json?.items || invRes.json?.data || [];
const pickedProd = products.find((p) => Number(p.totalStock ?? p.availableStock ?? p.stock ?? 0) >= 10) || products[0];
console.log('Picked RM product:', pickedProd ? { id: pickedProd.id, name: pickedProd.name, stock: pickedProd.totalStock ?? pickedProd.availableStock ?? pickedProd.stock } : null);

if (!pickedProd) {
  console.error('STOP: No products found in local RM');
  process.exit(2);
}

// 1. Create Draft RM (creates PO + SC + RM items in one call per CreateDraftRmDto!)
const poNum = `RM-PO-${suffix}`;
const scNum = `SC-RM-${suffix}`;
const draftRes = await req('RM createDraftRm', 'POST', `${RM_BASE}/rm/draft`, rmH, {
  poNumber: poNum,
  scs: [{
    scNumber: scNum,
    productName: 'APG 45',
    targetQuantity: 4,
    items: [{
      productId: pickedProd.id,
      quantity: 4,
      description: `Local RM vendor proof ${suffix}`,
    }],
  }],
});
if (draftRes.status >= 300) {
  console.error('STOPPED at RM createDraftRm');
  process.exit(3);
}
const rmPoId = draftRes.json.poId || draftRes.json.po?.id || draftRes.json.id;
const rmScId = draftRes.json.scs?.[0]?.id || draftRes.json.salesOrderComponents?.[0]?.id;
console.log('Created in local RM:', { rmPoId, rmScId, poNum, scNum });

// 2. Submit RM draft so stores can issue
const subRes = await req('RM submitDraftRm', 'POST', `${RM_BASE}/rm/po/${rmPoId}/submit`, rmH, {});
if (subRes.status >= 300) {
  console.error('STOPPED at RM submitDraftRm');
  process.exit(4);
}

// 3. Fetch RM SC detail to get rmItemId
const scDetail = await req('RM get SC', 'GET', `${RM_BASE}/sc/${rmScId || ''}`, rmH);
const scList = await req('RM list SCs', 'GET', `${RM_BASE}/sc?search=${encodeURIComponent(scNum)}`, rmH);
const scObj = scDetail.status === 200 ? scDetail.json : (Array.isArray(scList.json) ? scList.json : scList.json?.items || scList.json?.data || []).find((s) => s.scNumber === scNum);
const rmReqItems = scObj?.rmRequests?.[0]?.items || scObj?.rmItems || scObj?.items || [];
console.log('SC object rmReqItems:', JSON.stringify(rmReqItems).slice(0, 400));

// Save state for next step
fs.writeFileSync('scripts/e2e/sc450/last-lrm-state.json', JSON.stringify({
  suffix, poNum, scNum, rmPoId, rmScId: scObj?.id || rmScId, rmVendorId: rmVendor.id, rmVendorName: rmVendor.name,
  rmProductId: pickedProd.id, rmReqItems, origQcMode: origCfg.qcMode, origProductionQcEnabled: origCfg.productionQcEnabled,
}, null, 2));
