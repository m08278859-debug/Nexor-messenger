export const FREE_TIER_STORAGE_BYTES = 1536 * 1024 * 1024; // 1.5 GiB (1536 MiB) shared queue quota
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

export function isExpired(expiresAt, now = Date.now()) {
  return !Number.isFinite(expiresAt) || expiresAt <= now;
}
