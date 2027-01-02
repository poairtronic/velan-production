import fs from 'node:fs';
import crypto from 'node:crypto';
import { formatRedacted } from './redact.mjs';
import { assertAllLocal } from './assert-local.mjs';

const RM_BASE = process.env.E2E_RM_BASE || 'http://localhost:3002/api';
const PROD_BASE = process.env.E2E_API_BASE || 'http://localhost:8085';
const idem = (tag) => `lrmc-${tag}-${crypto.randomBytes(3).toString('hex')}`;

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

const SC_NUM = 'SC-RM-LRMV2';
const RM_SC_ID = 'ffc81d60-5796-48b7-b476-c2efe5b67aea';
const RM_ITEM_ID = '342d6b68-7b03-4d09-a9e5-4411d4dbec34';
const RM_PROD_ID = 'eb83ed7a-a732-46d3-b8c6-5dada453a662';
const RM_VENDOR_ID = '487a97e8-ff45-418e-ab53-13d46daa4d01';

async function req(name, method, url, headers = {}, body = undefined) {
  const h = { Accept: 'application/json', ...headers };
  if (body !== undefined) h['Content-Type'] = 'application/json';
  const res = await fetch(url, { method, headers: h, body: body !== undefined ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { json = { raw: text }; }
  console.log(`\n[${name}] ${method} ${url}`);
  if (body !== undefined) console.log('  REQ:', formatRedacted(body, 500));
  console.log(`  RES: HTTP ${res.status}`, formatRedacted(text, 600));
  return { status: res.status, json, text };
}

async function checkStageAndTrace(prodH, label, scId) {
  const stRes = await fetch(`${PROD_BASE}/api/v1/sc-stages?q=${encodeURIComponent(SC_NUM)}&page=0&size=100`, { headers: prodH }).then((r) => r.json());
  const rows = (stRes.items || []).filter((i) => i.scNumber === SC_NUM);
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
  console.log(`  [STAGE ${label}] SC Stage=${JSON.stringify(stageMap)} | Trace=${JSON.stringify(traceMap)} | MATCH=${match}`);
  return { stageMap, traceMap, match, rows };
}

const rmAuth = await req('RM login', 'POST', `${RM_BASE}/auth/login`, {}, {
  email: 'admin@airtronic.com',
  password: rmEnv.SEED_DEFAULT_PASSWORD,
});
const rmH = { Authorization: `Bearer ${rmAuth.json.accessToken}` };

const prodAuth = await req('PROD login', 'POST', `${PROD_BASE}/api/v1/auth/login`, {}, {
  login: env.E2E_ADMIN_LOGIN,
  password: env.E2E_ADMIN_PASSWORD,
});
const prodH = { Authorization: `Bearer ${prodAuth.json.accessToken}` };

const origCfg = (await req('PROD vendor config', 'GET', `${PROD_BASE}/api/v1/vendor-requests/config`, prodH)).json;

try {
  // 1. Trigger Production RM sync refresh AND on-demand import of SC-RM-LRMV2
  await req('PROD rm refresh', 'POST', `${PROD_BASE}/api/v1/admin/integrations/rm/refresh`, prodH, {});
  const importRes = await req('PROD rm-intake import', 'POST', `${PROD_BASE}/api/v1/rm-intake/available/${RM_SC_ID}/import`, prodH, {});
  if (importRes.status !== 200 && importRes.status !== 201 && importRes.status !== 409) {
    console.error('STOP: On-demand import failed.');
    process.exit(2);
  }
  const scListRes = await req('PROD find SC', 'GET', `${PROD_BASE}/api/v1/size-cards?q=${encodeURIComponent(SC_NUM)}&page=0&size=10`, prodH);
  const scRow = (scListRes.json?.items || []).find((s) => s.scNumber === SC_NUM);
  const prodScId = importRes.json?.id || scRow?.id;
  if (!prodScId) {
    console.error('STOP: Could not locate imported SC-RM-LRMV2 in Production.');
    process.exit(2);
  }
  const prodSc = (await req('PROD get SC', 'GET', `${PROD_BASE}/api/v1/size-cards/${prodScId}`, prodH)).json;
  console.log('Production SC:', { id: prodSc.id, scNumber: prodSc.scNumber, source: prodSc.source, status: prodSc.status, rmScRef: prodSc.rmScRef, products: prodSc.products.map((p) => ({ id: p.id, name: p.productName, qty: p.quantity, ver: p.version })) });

  // 2. Attach template (Heat Treatment VENDOR -> E2E Final QC), confirm design, issue material in Production
  const opsRes = await fetch(`${PROD_BASE}/api/v1/operations?page=0&size=50`, { headers: prodH }).then((r) => r.json());
  const opVnd = opsRes.items.find((o) => o.kind === 'VENDOR' && o.active);
  const opQc = opsRes.items.find((o) => o.kind === 'QC' && o.active);
  const tplRes = await req('PROD create 2-step vendor tpl', 'POST', `${PROD_BASE}/api/v1/process-templates`, prodH, {
    code: `LRMV2-TPL-${crypto.randomBytes(2).toString('hex').toUpperCase()}`,
    name: `LRMV2 Vendor Flow`,
    operationIds: [opVnd.id, opQc.id],
  });
  await req('PROD activate tpl', 'POST', `${PROD_BASE}/api/v1/process-templates/${tplRes.json.id}/activate`, prodH, { version: tplRes.json.version });

  const prodItem = prodSc.products[0];
  await req('PROD attach tpl', 'PUT', `${PROD_BASE}/api/v1/size-cards/${prodSc.id}/products/${prodItem.id}/template`, prodH, {
    templateId: tplRes.json.id, version: prodItem.version, confirmOverwriteDynamicValues: false,
  });
  await req('PROD confirm design', 'POST', `${PROD_BASE}/api/v1/size-cards/${prodSc.id}/products/${prodItem.id}/confirm`, prodH);
  await req('PROD material-issued', 'POST', `${PROD_BASE}/api/v1/size-cards/${prodSc.id}/products/${prodItem.id}/material-issued`, { ...prodH, 'Idempotency-Key': idem('rm') }, { reason: 'LRMV2 local RM proof' });

  const scAfterMat = (await fetch(`${PROD_BASE}/api/v1/size-cards/${prodSc.id}`, { headers: prodH }).then((r) => r.json()));
  if (scAfterMat.status !== 'ACTIVE') {
    await req('PROD start SC', 'POST', `${PROD_BASE}/api/v1/size-cards/${prodSc.id}/start`, prodH, { version: scAfterMat.version });
  }
  await checkStageAndTrace(prodH, 'After Start (Waiting)', prodSc.id);

  // Get vendor step
  const steps = (await fetch(`${PROD_BASE}/api/v1/worklists/sc-steps?scId=${prodSc.id}`, { headers: prodH }).then((r) => r.json())).steps || [];
  const vStep = steps.find((s) => s.stepOrder === 1);

  // 3. Test QC switch ON (PRODUCTION) -> mark 2 pieces for vendor -> check RM vendor-dc-requests!
  await req('PROD QC ON (PRODUCTION)', 'PUT', `${PROD_BASE}/api/v1/vendor-requests/settings`, prodH, { productionQcEnabled: true });
  const markOn = await req('PROD mark 2 vendor (QC ON)', 'POST', `${PROD_BASE}/api/v1/pm/waiting-queue/schedule-allocations`, prodH, {
    allocations: [{
      scId: prodSc.id, scProductId: prodItem.id, snapshotStepId: vStep.snapshotStepId,
      operationId: vStep.operationId, type: 'VENDOR', quantity: 2, rmVendorId: RM_VENDOR_ID, date: null,
    }],
  });
  await new Promise((r) => setTimeout(r, 4000));
  const marksOn = await req('PROD vendor-marks (after QC ON mark)', 'GET', `${PROD_BASE}/api/v1/vendor-marks?scNumber=${encodeURIComponent(SC_NUM)}`, prodH);
  await checkStageAndTrace(prodH, 'After Vendor Mark (QC ON)', prodSc.id);

  const rmReqsOn = await req('RM vendor-dc-requests', 'GET', `${RM_BASE}/vendor-dc-requests?vendorId=${RM_VENDOR_ID}`, rmH);
  const matchingReqs = (Array.isArray(rmReqsOn.json) ? rmReqsOn.json : rmReqsOn.json?.items || rmReqsOn.json?.data || [])
    .filter((r) => r.scNumber === SC_NUM || r.rmScId === RM_SC_ID);
  console.log('Matching requests in local RM:', JSON.stringify(matchingReqs).slice(0, 600));

  if (matchingReqs.length === 0) {
    console.log('\nSTOP: Vendor mark did not create a vendor-dc-request in local RM yet. Check mark lastError above.');
    process.exit(3);
  }

  // 4. Raise Type-1 DC in local RM linked to requestId!
  const reqId = matchingReqs[0].requestId || matchingReqs[0].id;
  const dcRes = await req('RM create Type-1 DC', 'POST', `${RM_BASE}/delivery-challans/type-1`, rmH, {
    type: 'TYPE_1',
    vendorId: RM_VENDOR_ID,
    scId: RM_SC_ID,
    dispatchDate: new Date().toISOString(),
    notes: `LRMV2 local RM proof for ${SC_NUM}`,
    items: [{
      productId: RM_PROD_ID,
      rmItemId: RM_ITEM_ID,
      scId: RM_SC_ID,
      quantityDispatched: 2,
      requestId: reqId,
      processName: 'Heat Treatment',
    }],
  });
  if (dcRes.status >= 300) {
    console.error('STOPPED at RM create Type-1 DC — exact request and response above.');
    process.exit(4);
  }
  const dcId = dcRes.json.id;
  const dcItemId = dcRes.json.items?.[0]?.id;

  // Poll/wait for Production to pick up DC -> AT_VENDOR
  await new Promise((r) => setTimeout(r, 5000));
  await checkStageAndTrace(prodH, 'After DC raised in RM (AT_VENDOR?)', prodSc.id);

  // 5. Partial return (1 of 2) in local RM
  const retRes = await req('RM partial return (1 of 2)', 'POST', `${RM_BASE}/delivery-challans/${dcId}/return`, rmH, {
    actualReceiptDate: new Date().toISOString(),
    verificationRemarks: 'LRMV2 partial return 1/2',
    items: [{ itemId: dcItemId, quantityToReturn: 1 }],
  });
  if (retRes.status >= 300) {
    console.error('STOPPED at RM partial return — exact request and response above.');
    process.exit(5);
  }
  await new Promise((r) => setTimeout(r, 4000));
  await checkStageAndTrace(prodH, 'After Partial Return (1/2)', prodSc.id);

  console.log('\nDONE vendor continue script!');
} finally {
  await req('PROD restore qcMode', 'PUT', `${PROD_BASE}/api/v1/vendor-requests/settings`, prodH, {
    productionQcEnabled: origCfg.productionQcEnabled,
  });
}
