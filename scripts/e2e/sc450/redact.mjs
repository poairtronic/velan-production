const SECRET_KEY_RE = /(pass(word)?|temporaryPassword|currentPassword|newPassword|accessToken|refreshToken|idToken|api[-_]?key|authorization|secret|token)$/i;

export function redactValue(value) {
  if (value === null || value === undefined) return value;
  if (typeof value === 'string') {
    return value.replace(/Bearer\s+[A-Za-z0-9._\-]+/gi, 'Bearer ***REDACTED***');
  }
  if (Array.isArray(value)) {
    return value.map((item) => redactValue(item));
  }
  if (typeof value === 'object') {
    const out = {};
    for (const [k, v] of Object.entries(value)) {
      out[k] = SECRET_KEY_RE.test(k) ? '***REDACTED***' : redactValue(v);
    }
    return out;
  }
  return value;
}

export function formatRedacted(value, maxLen = 500) {
  let str;
  if (typeof value === 'string') {
    try {
      str = JSON.stringify(redactValue(JSON.parse(value)));
    } catch {
      str = redactValue(value);
    }
  } else {
    str = JSON.stringify(redactValue(value));
  }
  return str.slice(0, maxLen);
}
