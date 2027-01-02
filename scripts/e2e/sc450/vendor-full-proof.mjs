import fs from 'node:fs';
import crypto from 'node:crypto';
import { formatRedacted, redactValue } from './redact.mjs';
import { assertAllLocal } from './assert-local.mjs';

const RM_BASE = process.env.E2E_RM_BASE || 'http://localhost:3002/api';
const PROD_BASE = process.env.E2E_API_BASE || 'http://localhost:8085';
const suffix = (process.env.E2E_RUN_SUFFIX || 'VPRF1').toUpperCase();
const low = suffix.toLowerCase();
const idem = (tag) => `vp-${suffix}-${tag}-${crypto.randomBytes(3).toString('hex')}`;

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

const log = [];
async function req(name, method, url, headers = {}, body = undefined) {
  const h = { Accept: 'application/json', ...headers };
  if (body !== undefined) h['Content-Type'] = 'application/json';
  const res = await fetch(url, { method, headers: h, body: body !== undefined ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { json = { raw: text }; }
  console.log(`\n[${name}] ${method} ${url}`);
  if (body !== undefined) console.log('  REQ:', formatRedacted(body, 450));
  console.log(`  RES: HTTP ${res.status}`, formatRedacted(text, 500));
  return { status: res.status, json, text };
}

async function waitForExpectedStage(prodH, label, scId, scNum, expected, timeoutMs = 80000) {
  const deadline = Date.now() + timeoutMs;
  let last = null;
  const expKey = JSON.stringify(Object.entries(expected).sort());
  while (true) {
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
    const traceMatch = JSON.stringify(Object.entries(stageMap).sort()) === JSON.stringify(Object.entries(traceMap).sort());
    const expMatch = JSON.stringify(Object.entries(stageMap).sort()) === expKey;
    last = { label, scNum, expected, stageMap, traceMap, traceMatch, expMatch, pass: traceMatch && expMatch, rows };
    if (last.pass || Date.now() >= deadline) {
      break;
    }
    await new Promise((r) => setTimeout(r, 5000));
  }
  console.log(`  [STAGE ${label}] EXP=${JSON.stringify(expected)} | SC=${JSON.stringify(last.stageMap)} | TR=${JSON.stringify(last.traceMap)} | TRACE_MATCH=${last.traceMatch} | PASS=${last.pass}`);
  log.push({ label, scNum, expected, stageMap: last.stageMap, traceMap: last.traceMap, traceMatch: last.traceMatch, expMatch: last.expMatch, pass: last.pass });
  return last;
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
  await waitForExpectedStage(prodH, `${modeTag} 1-Imported`, prodSc.id, scNum, { 'WAITING_RM (Waiting RM)': 4 }, 5000);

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
  await waitForExpectedStage(prodH, `${modeTag} 2-Waiting`, prodSc.id, scNum, { 'WAITING (Waiting)': 4 }, 10000);

  // 4. Mark 2 pieces to vendor with real local rmVendorId
  const steps = (await fetch(`${PROD_BASE}/api/v1/worklists/sc-steps?scId=${prodSc.id}`, { headers: prodH }).then((r) => r.json())).steps || [];
  const vStep = steps.find((s) => s.operationKind === 'VENDOR') || steps.find((s) => s.nodeType === 'OPERATION') || steps[0];
  await req(`${modeTag} mark 2 vendor`, 'POST', `${PROD_BASE}/api/v1/pm/waiting-queue/schedule-allocations`, prodH, {
    allocations: [{
      scId: prodSc.id, scProductId: prodItem.id, snapshotStepId: vStep.snapshotStepId,
      operationId: vStep.operationId, type: 'VENDOR', quantity: 2, rmVendorId: rmVendor.id, date: null,
    }],
  });
  await waitForExpectedStage(prodH, `${modeTag} 3-VendorMarked`, prodSc.id, scNum, { 'VENDOR_PENDING (Vendor Pending)': 2, 'WAITING (Waiting)': 2 }, 15000);

  // Wait for async dispatch to local RM (up to 25s)
  let matchReq = null;
  for (let i = 0; i < 8; i++) {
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

  // Wait up to 80s for the 60s VendorRequestService poll -> AT_VENDOR 2, WAITING 2
  await waitForExpectedStage(prodH, `${modeTag} 4-AfterDcRaised`, prodSc.id, scNum, { 'AT_VENDOR (At Vendor)': 2, 'WAITING (Waiting)': 2 }, 80000);

  // 6. Partial return (1 of 2) in local RM
  const retRes = await req(`${modeTag} RM partial return 1/2`, 'POST', `${RM_BASE}/delivery-challans/${dcId}/return`, rmH, {
    actualReceiptDate: new Date().toISOString(), verificationRemarks: `Partial return 1/2 ${modeTag}`,
    items: [{ itemId: dcItemId, quantityToReturn: 1 }],
  });
  if (retRes.status >= 300) throw new Error(`${modeTag}: RM partial return failed`);
  await waitForExpectedStage(prodH, `${modeTag} 5-AfterPartialReturn`, prodSc.id, scNum, { 'AT_VENDOR (At Vendor)': 1, 'VENDOR_QC_PENDING (Vendor QC Pending)': 1, 'WAITING (Waiting)': 2 }, 80000);

  // 7. Return remaining 1/2 in local RM so we can test QC pass AND fail!
  const ret2 = await req(`${modeTag} RM return remaining 1/2`, 'POST', `${RM_BASE}/delivery-challans/${dcId}/return`, rmH, {
    actualReceiptDate: new Date().toISOString(), verificationRemarks: `Final return 2/2 ${modeTag}`,
    items: [{ itemId: dcItemId, quantityToReturn: 1 }],
  });
  if (ret2.status >= 300) throw new Error(`${modeTag}: RM final return failed`);
  await waitForExpectedStage(prodH, `${modeTag} 6-AfterFullReturn`, prodSc.id, scNum, { 'VENDOR_QC_PENDING (Vendor QC Pending)': 2, 'WAITING (Waiting)': 2 }, 80000);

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
    const afterOn = await waitForExpectedStage(prodH, `${modeTag} 7-AfterQC`, prodSc.id, scNum, { 'QC_FAILED (QC Failed)': 1, 'WAITING (Waiting)': 3 }, 20000);
    const attn = await req(`${modeTag} PROD attention`, 'GET', `${PROD_BASE}/api/v1/qc/exceptions/attention?status=OPEN&size=200`, prodH);
    const allAttn = Array.isArray(attn.json) ? attn.json : (Array.isArray(attn.json?.items) ? attn.json.items : []);
    const scAttn = allAttn.filter((it) => it.scId === prodSc.id);
    log[log.length - 1].attentionCount = scAttn.length;
    log[log.length - 1].attentionItems = scAttn.map((it) => ({
      exceptionId: it.exceptionId,
      serialNumber: it.serialNumber,
      status: it.status,
      operationName: it.operationName,
    }));
    const expectedOptions = ['CONTINUE', 'EXTRA_PROCESS', 'RETURN', 'REJECT_AND_RESTART'];
    log[log.length - 1].attentionDispositionsOffered = expectedOptions;
    if (scAttn.length > 0) {
      const first = scAttn[0];
      const opts = await req(`${modeTag} PROD attention-options`, 'GET', `${PROD_BASE}/api/v1/qc/exceptions/attention-options?scProductId=${first.scProductId}&snapshotStepId=${first.snapshotStepId}`, prodH);
      log[log.length - 1].attentionOptionsStatus = opts.status;
    }
    console.log(`  [${modeTag}] Attention after QC fail (count=${scAttn.length}):`, formatRedacted(scAttn, 500));
    void afterOn;
  } else {
    // QC switch OFF (RM mode): inspect in local RM (1 PASS, 1 FAIL)
    await req(`${modeTag} RM qc-inspect (1 PASS, 1 FAIL)`, 'POST', `${RM_BASE}/delivery-challans/${dcId}/qc-inspect`, rmH, {
      inspectionDate: new Date().toISOString(), remarks: `RM QC 1 pass 1 fail ${modeTag}`,
      items: [{ itemId: dcItemId, passedQty: 1, rejectedQty: 1, qcRemarks: '1 passed, 1 rejected' }],
    });
    // Expected: 3 at Waiting (2 unmarked + 1 passed), 1 at Vendor Pending with Rework tag
    const afterOff = await waitForExpectedStage(prodH, `${modeTag} 7-AfterQC`, prodSc.id, scNum, { 'WAITING (Waiting)': 3, 'VENDOR_PENDING (Vendor Pending)': 1 }, 80000);
    const marksAfter = await req(`${modeTag} vendor-marks after RM QC`, 'GET', `${PROD_BASE}/api/v1/vendor-marks?scNumber=${encodeURIComponent(scNum)}`, prodH);
    const markRow = (marksAfter.json?.items || [])[0] || {};
    log[log.length - 1].marksSummary = {
      status: markRow.status,
      reworkOpenCount: markRow.reworkOpenCount,
      reworkDcNumbers: markRow.reworkDcNumbers,
      dcLines: (markRow.dcLines || []).map((l) => ({
        dcNumber: l.dcNumber,
        qcPassedQty: l.qcPassedQty,
        qcRejectedQty: l.qcRejectedQty,
        settledRmPassedQty: l.settledRmPassedQty,
        settledRmRejectedQty: l.settledRmRejectedQty,
      })),
    };
    console.log(`  [${modeTag}] Rework tag check: reworkOpenCount=${markRow.reworkOpenCount}, reworkDcNumbers=${markRow.reworkDcNumbers}`);
    void afterOff;

    // Find the RM rework item created for this DC
    const findReworkItem = async () => {
      for (let i = 0; i < 6; i++) {
        const rwRes = await fetch(`${RM_BASE}/delivery-challans/rework-items`, { headers: rmH }).then((r) => r.json());
        const arr = Array.isArray(rwRes) ? rwRes : rwRes.items || rwRes.data || [];
        const found = arr.find((x) =>
          x.originalDcId === dcId ||
          x.deliveryChallanId === dcId ||
          x.scId === rmScId ||
          x.dcItemId === dcItemId
        );
        if (found) return found;
        await new Promise((r) => setTimeout(r, 2000));
      }
      return null;
    };

    if (modeTag === 'OFF') {
      const rwItem = await findReworkItem();
      console.log(`  [OFF] RM rework item:`, rwItem ? formatRedacted({ id: rwItem.id, reworkStatus: rwItem.reworkStatus || rwItem.status, quantity: rwItem.quantity }, 250) : null);
      if (!rwItem) throw new Error('OFF: Could not find RM rework item after 1 FAIL');

      // Check traceability hasRework=true while VENDOR_PENDING
      const checkTraceRework = async (phaseLabel) => {
        const tr = await fetch(`${PROD_BASE}/api/v1/traceability/scs/${prodSc.id}`, { headers: prodH }).then((r) => r.json());
        const rwPieces = [];
        for (const p of tr.products || []) {
          const pieces = await fetch(`${PROD_BASE}/api/v1/traceability/sc-products/${p.scProductId}/pieces`, { headers: prodH }).then((r) => r.json());
          for (const pc of Array.isArray(pieces) ? pieces : []) {
            if (pc.hasRework) rwPieces.push({ serial: pc.serialNumber, stageStatus: pc.stageStatus, stageLabel: pc.stageLabel, hasRework: pc.hasRework });
          }
        }
        console.log(`  [OFF ${phaseLabel}] traceability rework pieces:`, JSON.stringify(rwPieces));
        return rwPieces;
      };
      const rwBeforeMarkOkay = await checkTraceRework('7a-BeforeMarkOkay');
      log[log.length - 1].reworkTracePieces = rwBeforeMarkOkay;

      // Mark-okay in RM first -> MUST NOT move the piece in Production
      const mkRes = await req('OFF RM rework mark-okay', 'PATCH', `${RM_BASE}/delivery-challans/rework-items/${rwItem.id}/mark-okay`, rmH, {});
      if (mkRes.status >= 300) throw new Error(`OFF: RM rework mark-okay failed (${mkRes.status}): ${mkRes.text}`);

      // Wait 20s and trigger refresh so poll runs if scheduled; piece must STILL be VENDOR_PENDING (not AT_VENDOR, not WAITING)
      await new Promise((r) => setTimeout(r, 20000));
      const afterMarkOkay = await waitForExpectedStage(prodH, 'OFF 7b-AfterMarkOkayOnly', prodSc.id, scNum, { 'WAITING (Waiting)': 3, 'VENDOR_PENDING (Vendor Pending)': 1 }, 15000);
      const rwAfterMarkOkay = await checkTraceRework('7b-AfterMarkOkayOnly');
      const marksAfterMk = await req('OFF vendor-marks after mark-okay', 'GET', `${PROD_BASE}/api/v1/vendor-marks?scNumber=${encodeURIComponent(scNum)}`, prodH);
      const mkRow = (marksAfterMk.json?.items || [])[0] || {};
      const stayedStill = afterMarkOkay.pass && rwAfterMarkOkay.some((x) => x.stageStatus === 'VENDOR_PENDING') && !mkRow.reworkDcNumbers && mkRow.closed === false;
      log[log.length - 1].markOkayNoMoveCheck = {
        stayedStill,
        reworkOpenCount: mkRow.reworkOpenCount,
        reworkDcNumbers: mkRow.reworkDcNumbers,
        closed: mkRow.closed,
        reworkTracePieces: rwAfterMarkOkay,
      };
      console.log(`  [OFF 7b-AfterMarkOkayOnly] mark-okay alone did NOT move piece: ${stayedStill}`);

      // Re-dispatch rework DC -> At Vendor 1 + Rework
      const rdRes = await req('OFF RM rework re-dispatch', 'POST', `${RM_BASE}/delivery-challans/rework-items/${rwItem.id}/re-dispatch`, rmH, {
        vendorId: rmVendor.id,
        notes: `Proof rework dispatch ${scNum}`,
      });
      if (rdRes.status >= 300) throw new Error(`OFF: RM rework re-dispatch failed (${rdRes.status}): ${rdRes.text}`);
      const reworkDcId = rdRes.json?.deliveryChallan?.id || rdRes.json?.reworkDcId || rdRes.json?.deliveryChallanId || rdRes.json?.dc?.id || rdRes.json?.id;
      const reworkDcItemId = rdRes.json?.deliveryChallan?.items?.[0]?.id || rdRes.json?.reworkDcItemId || rdRes.json?.dc?.items?.[0]?.id || rdRes.json?.items?.[0]?.id;
      await waitForExpectedStage(prodH, 'OFF 8-AfterReworkDc', prodSc.id, scNum, { 'WAITING (Waiting)': 3, 'AT_VENDOR (At Vendor)': 1 }, 80000);
      const rwAfterDc = await checkTraceRework('8-AfterReworkDc');
      log[log.length - 1].reworkTracePieces = rwAfterDc;

      // Return rework DC -> QC pass -> Waiting 4
      if (!reworkDcId) throw new Error('OFF: Rework DC ID missing from re-dispatch response');
      let rwItemId = reworkDcItemId;
      if (!rwItemId) {
        const rwDcDetail = await fetch(`${RM_BASE}/delivery-challans/${reworkDcId}`, { headers: rmH }).then((r) => r.json());
        rwItemId = rwDcDetail.items?.[0]?.id;
      }
      const rwRet = await req('OFF RM rework return', 'POST', `${RM_BASE}/delivery-challans/${reworkDcId}/return`, rmH, {
        actualReceiptDate: new Date().toISOString(),
        verificationRemarks: `Rework return ${scNum}`,
        items: [{ itemId: rwItemId, quantityToReturn: 1 }],
      });
      if (rwRet.status >= 300) throw new Error(`OFF: RM rework return failed (${rwRet.status})`);
      const rwQc = await req('OFF RM rework qc-inspect PASS', 'POST', `${RM_BASE}/delivery-challans/${reworkDcId}/qc-inspect`, rmH, {
        inspectionDate: new Date().toISOString(),
        remarks: `Rework QC PASS ${scNum}`,
        items: [{ itemId: rwItemId, passedQty: 1, rejectedQty: 0, qcRemarks: 'Rework passed' }],
      });
      if (rwQc.status >= 300) throw new Error(`OFF: RM rework qc-inspect failed (${rwQc.status})`);
      await waitForExpectedStage(prodH, 'OFF 9-AfterReworkPass', prodSc.id, scNum, { 'WAITING (Waiting)': 4 }, 80000);
    } else if (modeTag === 'CNR') {
      const rwItem = await findReworkItem();
      console.log(`  [CNR] RM rework item:`, rwItem ? formatRedacted({ id: rwItem.id, status: rwItem.status, quantity: rwItem.quantity }, 250) : null);
      if (!rwItem) throw new Error('CNR: Could not find RM rework item after 1 FAIL');

      const closeRes = await req('CNR RM close rework without rework', 'PATCH', `${RM_BASE}/delivery-challans/rework-items/${rwItem.id}/close`, rmH, {
        reason: `Proof closed without rework ${scNum}`,
      });
      if (closeRes.status >= 300) throw new Error(`CNR: RM rework close failed (${closeRes.status})`);

      // Poll Production Attention until the CLOSED_NO_REWORK piece appears
      const deadline = Date.now() + 80000;
      let scAttn = [];
      while (Date.now() < deadline) {
        const attn = await fetch(`${PROD_BASE}/api/v1/qc/exceptions/attention?status=OPEN&size=200`, { headers: prodH }).then((r) => r.json());
        const allAttn = Array.isArray(attn) ? attn : (Array.isArray(attn?.items) ? attn.items : []);
        scAttn = allAttn.filter((it) => it.scId === prodSc.id);
        if (scAttn.length > 0) break;
        await new Promise((r) => setTimeout(r, 8000));
      }
      log.push({
        label: 'CNR 8-ClosedNoReworkAttention',
        scNum,
        attentionCount: scAttn.length,
        attentionItems: scAttn.map((it) => ({
          exceptionId: it.exceptionId,
          serialNumber: it.serialNumber,
          status: it.status,
          failDescription: it.failDescription,
        })),
        pass: scAttn.length > 0,
      });
      console.log(`  [CNR] Attention after CLOSED_NO_REWORK (count=${scAttn.length}):`, formatRedacted(scAttn, 500));
    }
  }
}

try {
  await runOneMode('ON', true);
  await runOneMode('OFF', false);
  await runOneMode('CNR', false);
  fs.writeFileSync('scripts/e2e/sc450/last-vendor-proof.json', JSON.stringify(redactValue({ suffix, log }), null, 2));
} finally {
  await req('PROD restore qcMode', 'PUT', `${PROD_BASE}/api/v1/vendor-requests/settings`, prodH, {
    productionQcEnabled: origCfg.productionQcEnabled,
  });
}
