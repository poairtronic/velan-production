const LOCAL_HOSTS = new Set(['localhost', '127.0.0.1', '::1', '[::1]']);

function extractHost(rawUrl) {
  if (!rawUrl || typeof rawUrl !== 'string') return '';
  const trimmed = rawUrl.trim().replace(/^jdbc:/i, '');
  try {
    return new URL(trimmed).hostname.toLowerCase();
  } catch {
    const m = trimmed.match(/^[a-z0-9+.-]+:\/\/(?:\[([^\]]+)\]|([^/:?#]+))/i);
    return (m ? (m[1] || m[2] || '') : '').toLowerCase();
  }
}

export function assertLocalHost(label, rawUrl) {
  if (!rawUrl || !String(rawUrl).trim()) {
    throw new Error(`[SAFETY] Refusing to start: ${label} is missing or empty.`);
  }
  const host = extractHost(String(rawUrl));
  if (!LOCAL_HOSTS.has(host)) {
    throw new Error(
      `[SAFETY] Refusing to start: ${label} host "${host || rawUrl}" is NOT local (expected localhost/127.0.0.1).`,
    );
  }
}

/**
 * Fails fast unless RM, DB, and Production URLs are all local.
 */
export function assertAllLocal({ rmBase, prodBase, dbUrl, env = {} }) {
  const effectiveRm = rmBase || process.env.RM_API_BASE_URL || env.RM_API_BASE_URL || '';
  const effectiveEnvRm = process.env.RM_API_BASE_URL || env.RM_API_BASE_URL || effectiveRm;
  const effectiveProd = prodBase || process.env.E2E_API_BASE || env.VITE_API_BASE_URL || '';
  const effectiveDb =
    dbUrl ||
    process.env.DATABASE_URL ||
    process.env.DATABASE_DIRECT_URL ||
    env.DATABASE_URL ||
    env.DATABASE_DIRECT_URL ||
    '';

  assertLocalHost('RM_BASE', effectiveRm);
  assertLocalHost('RM_API_BASE_URL', effectiveEnvRm);
  assertLocalHost('PROD_BASE', effectiveProd);
  assertLocalHost('DATABASE_URL', effectiveDb);
}
