export const FREE_TIER_STORAGE_BYTES = 10 * 1024 * 1024 * 1024;
export const MAX_ENVELOPE_BYTES = 25 * 1024 * 1024;
export const DEFAULT_TTL_SECONDS = 7 * 24 * 60 * 60;

export function validateEnvelope({ id, ciphertext, expiresAt }, now = Date.now()) {
  if (typeof id !== "string" || !/^[a-zA-Z0-9_-]{16,128}$/.test(id)) {
    throw new TypeError("Invalid opaque envelope id");
  }
  if (!(ciphertext instanceof Uint8Array) || ciphertext.byteLength === 0) {
    throw new TypeError("Ciphertext must be a non-empty byte array");
  }
  if (ciphertext.byteLength > MAX_ENVELOPE_BYTES) {
    throw new RangeError("Envelope exceeds the configured per-file limit");
  }
  if (!Number.isFinite(expiresAt) || expiresAt <= now) {
    throw new TypeError("Envelope expiry must be in the future");
  }
  return true;
}

export function validateDeliveryWindow({ scheduledAt, expiresAt }, now = Date.now()) {
  if (!Number.isFinite(scheduledAt) || scheduledAt < now - 60_000) {
    throw new TypeError("Scheduled delivery time must be now or in the future");
  }
  if (!Number.isFinite(expiresAt) || scheduledAt >= expiresAt) {
    throw new TypeError("Scheduled delivery must occur before envelope expiry");
  }
  return true;
}

export function isDeliveryDue(scheduledAt, now = Date.now()) {
  return Number.isFinite(scheduledAt) && scheduledAt <= now;
}

export function isExpired(expiresAt, now = Date.now()) {
  return !Number.isFinite(expiresAt) || expiresAt <= now;
}


/**
 * Bounded in-memory fixed-window limiter. This is an application-layer guard,
 * not a substitute for a CDN/WAF or network-level DDoS protection.
 */
export function createFixedWindowRateLimiter({
  limit,
  windowMs,
  maxKeys = 10_000,
  now = () => Date.now()
}) {
  if (!Number.isSafeInteger(limit) || limit < 1) throw new RangeError("limit must be a positive safe integer");
  if (!Number.isSafeInteger(windowMs) || windowMs < 1) throw new RangeError("windowMs must be a positive safe integer");
  if (!Number.isSafeInteger(maxKeys) || maxKeys < 1) throw new RangeError("maxKeys must be a positive safe integer");

  const windows = new Map();
  let calls = 0;

  return key => {
    if (typeof key !== "string" || key.length === 0) return false;
    const timestamp = now();
    const current = windows.get(key);

    if (current && timestamp >= current.startedAt && timestamp - current.startedAt < windowMs) {
      if (current.count >= limit) return false;
      current.count += 1;
      return true;
    }

    if (!current && windows.size >= maxKeys) {
      // Opportunistically discard expired entries before evicting an active one.
      for (const [candidate, entry] of windows) {
        if (timestamp < entry.startedAt || timestamp - entry.startedAt >= windowMs) {
          windows.delete(candidate);
        }
        if (windows.size < maxKeys) break;
      }
      if (windows.size >= maxKeys) {
        const oldestKey = windows.keys().next().value;
        if (oldestKey !== undefined) windows.delete(oldestKey);
      }
    }

    windows.set(key, { startedAt: timestamp, count: 1 });
    calls += 1;
    if ((calls & 255) === 0) {
      for (const [candidate, entry] of windows) {
        if (timestamp < entry.startedAt || timestamp - entry.startedAt >= windowMs) {
          windows.delete(candidate);
        }
      }
    }
    return true;
  };
}
