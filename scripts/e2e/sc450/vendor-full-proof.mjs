import fs from 'node:fs';
import crypto from 'node:crypto';

const RM_BASE = 'http://localhost:3002/api';
const PROD_BASE = 'http://localhost:8085';
const suffix = (process.env.E2E_RUN_SUFFIX || 'VPRF1').toUpperCase();
const low = suffix.toLowerCase();
const idem = (tag) => `vp-${suffix}-${tag}-${crypto.randomBytes(3).toString('hex')}`;

const env = {};
for (const l of fs.readFileSync('.env', 'utf8').split(/\r?\n/)) {
  const m = l.match(/^\s*([A-Za-z0-9_]+)\s*=\s*(.*)\s*$/);
  if (m) env[m[1]] = m[2].replace(/^"|"$/g, '');
}
const rmEnv = {};
for (const l of fs.readFileSync('C:\\Users\\Admin\\OneDrive\\Desktop\\rm-workflow-system\\backend\\.env', 'utf8').split(/\r?\n/)) {
  const m = l.match(/^\s*([A-Za-z0-9_]+)\s*=\s*(.*)\s*$/);
  if (m) rmEnv[m[1]] = m[2].replace(/^"|"$/g, '');
}

const log = [];
async function req(name, method, url, headers = {}, body = undefined) {
  const h = { Accept: 'application/json', ...headers };
  if (body !== undefined) h['Content-Type'] = 'application/json';
  const res = await fetch(url, { method, headers: h, body: body !== undefined ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { json = { raw: text }; }
  console.log(`\n[${name}] ${method} ${url}`);
  if (body !== undefined) console.log('  REQ:', JSON.stringify(body).slice(0, 450));
  console.log(`  RES: HTTP ${res.status}`, text.slice(0, 500));
  return { status: res.status, json, text };
}

async function checkStageAndTrace(prodH, label, scId, scNum) {
  const stRes = await fetch(`${PROD_BASE}/api/v1/sc-stages?q=${encodeURIComponent(scNum)}&page=0&size=100`, { headers: prodH }).then((r) => r.json());
  const rows = (stRes.items || []).filter((i) => i.scNumber === scNum);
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
  log.push({ label, scNum, stageMap, traceMap, match });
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
const rmVendors = (await req('PROD rm-vendors', 'GET', `${PROD_BASE}/api/v1/vendor-requests/rm-vendors`, prodH)).json;
const rmVendor = rmVendors[0];

// Pick RM product
const prodsRes = await req('RM products', 'GET', `${RM_BASE}/products`, rmH);
const rmProds = Array.isArray(prodsRes.json) ? prodsRes.json : prodsRes.json?.data || prodsRes.json?.items || [];
const rmProd = rmProds[0];

// Create a 2-step template (Heat Treatment VENDOR -> Final QC) + QC user
const depts = (await fetch(`${PROD_BASE}/api/v1/departments?page=0&size=20`, { headers: prodH }).then((r) => r.json())).items;
const secs = (await fetch(`${PROD_BASE}/api/v1/sections?page=0&size=50`, { headers: prodH }).then((r) => r.json())).items;
const ops = (await fetch(`${PROD_BASE}/api/v1/operations?page=0&size=50`, { headers: prodH }).then((r) => r.json())).items;
const deptId = depts.find((d) => d.name === 'E2E Production Dept')?.id || depts[0].id;
const secVnd = secs.find((s) => s.code === 'E2E-SEC-VND')?.id || secs[0].id;
const secQc = secs.find((s) => s.code === 'E2E-SEC-QC')?.id || secs[0].id;
const opVnd = ops.find((o) => o.kind === 'VENDOR' && o.active);
const opQc = ops.find((o) => o.kind === 'QC' && o.active);

const tplRes = await req('PROD create tpl', 'POST', `${PROD_BASE}/api/v1/process-templates`, prodH, {
  code: `VP-TPL-${suffix}`, name: `Vendor Proof ${suffix}`, operationIds: [opVnd.id, opQc.id],
});
await req('PROD activate tpl', 'POST', `${PROD_BASE}/api/v1/process-templates/${tplRes.json.id}/activate`, prodH, { version: tplRes.json.version });
const tplId = tplRes.json.id;

// Fresh QC user
const qcCreate = await req('PROD create QC user', 'POST', `${PROD_BASE}/api/v1/users`, prodH, {
  name: `VP QC ${suffix}`, employeeId: `VP-QC-${suffix}`, login: `vp_qc_${low}`, role: 'QC', departmentId: deptId, sectionIds: [secQc, secVnd],
});
const qcTmp = await fetch(`${PROD_BASE}/api/v1/auth/login`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ login: `vp_qc_${low}`, password: qcCreate.json.temporaryPassword }) }).then((r) => r.json());
const qcPw = `VpQc!${suffix}9`;
await fetch(`${PROD_BASE}/api/v1/auth/change-password`, { method: 'POST', headers: { Authorization: `Bearer ${qcTmp.accessToken}`, 'Content-Type': 'application/json' }, body: JSON.stringify({ currentPassword: qcCreate.json.temporaryPassword, newPassword: qcPw }) });
const qcAuth = await fetch(`${PROD_BASE}/api/v1/auth/login`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ login: `vp_qc_${low}`, password: qcPw }) }).then((r) => r.json());
const qcH = { Authorization: `Bearer ${qcAuth.accessToken}` };

async function runOneMode(modeTag, productionQcEnabled) {
  console.log(`\n\n==================== ${modeTag} (productionQcEnabled=${productionQcEnabled}) ====================`);
  const poNum = `RM-PO-${suffix}-${modeTag}`;
  const scNum = `SC-RM-${suffix}-${modeTag}`;
  await req(`${modeTag} set qcMode`, 'PUT', `${PROD_BASE}/api/v1/vendor-requests/settings`, prodH, { productionQcEnabled });

  // 1. Create Draft RM in local RM WITH partName + partNumber so RmHttpClient maps it cleanly!
  const draft = await req(`${modeTag} RM createDraftRm`, 'POST', `${RM_BASE}/rm/draft`, rmH, {
    poNumber: poNum,
    scs: [{
      scNumber: scNum,
      productName: 'APG 45',
      targetQuantity: 4,
      items: [{
        productId: rmProd.id,
        partNumber: `APG-45-${modeTag}`,
        partName: 'APG 45',
        quantity: 4,
        description: `Vendor proof ${modeTag} ${suffix}`,
      }],
    }],
  });
  if (draft.status >= 300) throw new Error(`${modeTag} createDraftRm failed`);
  const rmPoId = draft.json.poId;
  const rmScId = draft.json.scs[0].scId;
  const rmItemId = draft.json.scs[0].items[0].id;

  await req(`${modeTag} RM submitDraft`, 'POST', `${RM_BASE}/rm/po/${rmPoId}/submit`, rmH, {});

  // 2. Refresh Production -> should auto-import SC with partName="APG 45"!
  const ref = await req(`${modeTag} PROD rm/refresh`, 'POST', `${PROD_BASE}/api/v1/admin/integrations/rm/refresh`, prodH, {});
  const scList = await req(`${modeTag} PROD find SC`, 'GET', `${PROD_BASE}/api/v1/size-cards?q=${encodeURIComponent(scNum)}`, prodH);
  const prodScRow = (scList.json?.items || []).find((s) => s.scNumber === scNum);
  if (!prodScRow) throw new Error(`${modeTag}: ${scNum} not found in Production after refresh (ref=${JSON.stringify(ref.json)})`);
  const prodSc = (await req(`${modeTag} PROD get SC`, 'GET', `${PROD_BASE}/api/v1/size-cards/${prodScRow.id}`, prodH)).json;
  const prodItem = prodSc.products[0];
  await checkStageAndTrace(prodH, `${modeTag} 1-Imported`, prodSc.id, scNum);

  // 3. Attach template, confirm design, mark material issued in Production
  await req(`${modeTag} attach tpl`, 'PUT', `${PROD_BASE}/api/v1/size-cards/${prodSc.id}/products/${prodItem.id}/template`, prodH, {
    templateId: tplId, version: prodItem.version, confirmOverwriteDynamicValues: false,
  });
  await req(`${modeTag} confirm design`, 'POST', `${PROD_BASE}/api/v1/size-cards/${prodSc.id}/products/${prodItem.id}/confirm`, prodH);
  await req(`${modeTag} material-issued`, 'POST', `${PROD_BASE}/api/v1/size-cards/${prodSc.id}/products/${prodItem.id}/material-issued`, { ...prodH, 'Idempotency-Key': idem(`rm-${modeTag}`) }, { reason: `Local RM proof ${modeTag}` });
  const scAfterMat = (await fetch(`${PROD_BASE}/api/v1/size-cards/${prodSc.id}`, { headers: prodH }).then((r) => r.json()));
  if (scAfterMat.status !== 'ACTIVE') {
    await req(`${modeTag} start SC`, 'POST', `${PROD_BASE}/api/v1/size-cards/${prodSc.id}/start`, prodH, { version: scAfterMat.version });
  }
  await checkStageAndTrace(prodH, `${modeTag} 2-Waiting`, prodSc.id, scNum);

  // 4. Mark 2 pieces to vendor with real local rmVendorId
  const steps = (await fetch(`${PROD_BASE}/api/v1/worklists/sc-steps?scId=${prodSc.id}`, { headers: prodH }).then((r) => r.json())).steps || [];
  const vStep = steps.find((s) => s.operationKind === 'VENDOR') || steps.find((s) => s.nodeType === 'OPERATION') || steps[0];
  await req(`${modeTag} mark 2 vendor`, 'POST', `${PROD_BASE}/api/v1/pm/waiting-queue/schedule-allocations`, prodH, {
    allocations: [{
      scId: prodSc.id, scProductId: prodItem.id, snapshotStepId: vStep.snapshotStepId,
      operationId: vStep.operationId, type: 'VENDOR', quantity: 2, rmVendorId: rmVendor.id, date: null,
    }],
  });
  await checkStageAndTrace(prodH, `${modeTag} 3-VendorMarked`, prodSc.id, scNum);

  // Wait for async dispatch to local RM (up to 15s)
  let matchReq = null;
  for (let i = 0; i < 6; i++) {
    await new Promise((r) => setTimeout(r, 3000));
    const rr = await fetch(`${RM_BASE}/vendor-dc-requests?vendorId=${rmVendor.id}`, { headers: rmH }).then((r) => r.json());
    const arr = Array.isArray(rr) ? rr : rr.items || rr.data || [];
    matchReq = arr.find((x) => x.scNumber === scNum || x.rmScId === rmScId);
    if (matchReq) break;
  }
  const marksNow = await req(`${modeTag} vendor-marks`, 'GET', `${PROD_BASE}/api/v1/vendor-marks?scNumber=${encodeURIComponent(scNum)}`, prodH);
  console.log(`  Matching RM request:`, matchReq ? { requestId: matchReq.requestId || matchReq.id, status: matchReq.status, qty: matchReq.quantity } : null);
  if (!matchReq) throw new Error(`${modeTag}: No vendor-dc-request received in local RM. Marks: ${marksNow.text.slice(0, 400)}`);

  // 5. Raise Type-1 DC in local RM linked to requestId
  const reqId = matchReq.requestId || matchReq.id;
  const dcRes = await req(`${modeTag} RM create Type-1 DC`, 'POST', `${RM_BASE}/delivery-challans/type-1`, rmH, {
    type: 'PRODUCTION_PROCESS_OUTWARD', vendorId: rmVendor.id, scId: rmScId,
    dispatchDate: new Date().toISOString(), notes: `Proof ${modeTag} ${scNum}`,
    items: [{ productId: rmProd.id, rmItemId, scId: rmScId, quantityDispatched: 2, requestId: reqId, processName: 'Surface Coating' }],
  });
  if (dcRes.status >= 300) throw new Error(`${modeTag}: RM create Type-1 DC failed`);
  const dcId = dcRes.json.id;
  const dcItemId = dcRes.json.items?.[0]?.id;

  // Poll Production for AT_VENDOR
  await new Promise((r) => setTimeout(r, 4000));
  await req(`${modeTag} RM refresh after DC`, 'POST', `${PROD_BASE}/api/v1/admin/integrations/rm/refresh`, prodH, {});
  await checkStageAndTrace(prodH, `${modeTag} 4-AfterDcRaised`, prodSc.id, scNum);

  // 6. Partial return (1 of 2) in local RM
  const retRes = await req(`${modeTag} RM partial return 1/2`, 'POST', `${RM_BASE}/delivery-challans/${dcId}/return`, rmH, {
    actualReceiptDate: new Date().toISOString(), verificationRemarks: `Partial return 1/2 ${modeTag}`,
    items: [{ itemId: dcItemId, quantityToReturn: 1 }],
  });
  if (retRes.status >= 300) throw new Error(`${modeTag}: RM partial return failed`);
  await new Promise((r) => setTimeout(r, 4000));
  await checkStageAndTrace(prodH, `${modeTag} 5-AfterPartialReturn`, prodSc.id, scNum);

  // 7. Return remaining 1/2 in local RM so we can test QC pass AND fail!
  const ret2 = await req(`${modeTag} RM return remaining 1/2`, 'POST', `${RM_BASE}/delivery-challans/${dcId}/return`, rmH, {
    actualReceiptDate: new Date().toISOString(), verificationRemarks: `Final return 2/2 ${modeTag}`,
    items: [{ itemId: dcItemId, quantityToReturn: 1 }],
  });
  if (ret2.status >= 300) throw new Error(`${modeTag}: RM final return failed`);
  await new Promise((r) => setTimeout(r, 4000));
  await checkStageAndTrace(prodH, `${modeTag} 6-AfterFullReturn`, prodSc.id, scNum);

  if (productionQcEnabled) {
    // QC switch ON: inspect in Production QC queue (1 PASS, 1 FAIL)
    const ql = await req(`${modeTag} PROD QC worklist`, 'GET', `${PROD_BASE}/api/v1/worklists/qc?scProductId=${prodItem.id}&snapshotStepId=${vStep.snapshotStepId}`, qcH);
    const items = ql.json?.items || [];
    if (items.length >= 2) {
      await req(`${modeTag} PROD QC open`, 'POST', `${PROD_BASE}/api/v1/qc/piece-operations/open`, qcH, {
        scProductId: prodItem.id, snapshotStepId: vStep.snapshotStepId, pieceOperationIds: items.slice(0, 2).map((i) => i.pieceOperationId),
      });
      const grid = (await fetch(`${PROD_BASE}/api/v1/qc/piece-operations/grid?scProductId=${prodItem.id}&snapshotStepId=${vStep.snapshotStepId}`, { headers: qcH }).then((r) => r.json()));
      const subRows = (grid.rows || []).slice(0, 2).map((r, idx) => ({
        pieceOperationId: r.pieceOperationId, version: r.version, verdict: idx === 0 ? 'PASS' : 'FAIL',
        remark: idx === 0 ? 'Vendor QC Pass' : 'Vendor QC Fail defect',
      }));
      await req(`${modeTag} PROD QC submit (1 PASS, 1 FAIL)`, 'POST', `${PROD_BASE}/api/v1/qc/piece-operations/submit`, { ...qcH, 'Idempotency-Key': idem(`vqcs-${modeTag}`) }, {
        scProductId: prodItem.id, snapshotStepId: vStep.snapshotStepId, pieceOperations: subRows,
      });
    }
  } else {
    // QC switch OFF (RM mode): inspect in local RM (1 PASS, 1 FAIL)
    await req(`${modeTag} RM qc-inspect (1 PASS, 1 FAIL)`, 'POST', `${RM_BASE}/delivery-challans/${dcId}/qc-inspect`, rmH, {
      inspectionDate: new Date().toISOString(), remarks: `RM QC 1 pass 1 fail ${modeTag}`,
      items: [{ itemId: dcItemId, passedQty: 1, rejectedQty: 1, qcRemarks: '1 passed, 1 rejected' }],
    });
  }
  await new Promise((r) => setTimeout(r, 4000));
  await checkStageAndTrace(prodH, `${modeTag} 7-AfterQC`, prodSc.id, scNum);
}

try {
  await runOneMode('ON', true);
  await runOneMode('OFF', false);
  fs.writeFileSync('scripts/e2e/sc450/last-vendor-proof.json', JSON.stringify({ suffix, log }, null, 2));
} finally {
  await req('PROD restore qcMode', 'PUT', `${PROD_BASE}/api/v1/vendor-requests/settings`, prodH, {
    productionQcEnabled: origCfg.productionQcEnabled,
  });
}
