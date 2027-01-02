import fs from 'node:fs';
import crypto from 'node:crypto';

const RM_BASE = 'http://localhost:3002/api';
const PROD_BASE = 'http://localhost:8085';
const suffix = (process.env.E2E_RUN_SUFFIX || 'S3FIN').toUpperCase();

const env = {};
for (const l of fs.readFileSync('.env', 'utf8').split(/\r?\n/)) {
  const m = l.match(/^\s*([A-Za-z0-9_]+)\s*=\s*(.*)\s*$/);
  if (m) env[m[1]] = m[2].replace(/^"|"$/g, '');
}
const rmKey = fs
  .readFileSync('C:\\Users\\Admin\\OneDrive\\Desktop\\rm-workflow-system\\backend\\.env', 'utf8')
  .split(/\r?\n/)
  .map((l) => l.match(/^\s*INTEGRATION_API_KEY\s*=\s*(.*)\s*$/))
  .filter(Boolean)[0][1]
  .replace(/^"|"$/g, '');

async function req(name, method, url, headers = {}, body = undefined) {
  const h = { Accept: 'application/json', ...headers };
  if (body !== undefined) h['Content-Type'] = 'application/json';
  const res = await fetch(url, { method, headers: h, body: body !== undefined ? JSON.stringify(body) : undefined });
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { json = { raw: text }; }
  console.log(`\n[${name}] ${method} ${url}`);
  if (body !== undefined) console.log('  REQ:', JSON.stringify(body));
  console.log(`  RES: HTTP ${res.status}`, text.slice(0, 600));
  return { status: res.status, json, text };
}

const rmAuth = await req('RM dev-token', 'POST', `${RM_BASE}/auth/dev-token`, {}, {});
const rmH = { Authorization: `Bearer ${rmAuth.json.accessToken}` };
const prodAuth = await req('PROD login', 'POST', `${PROD_BASE}/api/v1/auth/login`, {}, {
  login: env.E2E_ADMIN_LOGIN,
  password: env.E2E_ADMIN_PASSWORD,
});
const prodH = { Authorization: `Bearer ${prodAuth.json.accessToken}` };

// 1. Create PO in local RM
const poNum = `RM-PO-${suffix}-${crypto.randomBytes(2).toString('hex').toUpperCase()}`;
const scNum = `SC-450-RM-${suffix}`;
const poRes = await req('RM create PO', 'POST', `${RM_BASE}/po`, rmH, { poNumber: poNum });
if (poRes.status >= 300) process.exit(2);
const rmPoId = poRes.json.id;

// 2. Create SC in local RM
const scBody = {
  poId: rmPoId,
  scNumber: scNum,
  productName: 'APG 45',
  quantity: 4,
};
const scRes = await req('RM create SC', 'POST', `${RM_BASE}/sc`, rmH, scBody);
if (scRes.status >= 300) {
  console.error('\nSTOPPED: RM create SC failed — exact request & response printed above.');
  process.exit(3);
}
const rmScId = scRes.json.id || scRes.json.data?.id;

// 3. Verify RM integration endpoint sees it
const intSc = await req('RM integration/sc check', 'GET', `${RM_BASE}/integration/sc?page=1&pageSize=10`, { 'x-integration-key': rmKey });

// 4. Trigger Production RM sync refresh
const syncRes = await req('PROD rm refresh', 'POST', `${PROD_BASE}/api/v1/admin/integrations/rm/refresh`, prodH, { entityTypes: ['SC'] });
console.log('Done step 1–4. rmPoId:', rmPoId, 'rmScId:', rmScId);
