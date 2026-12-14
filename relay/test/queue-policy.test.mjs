import test from "node:test";
import assert from "node:assert/strict";
import { validateEnvelope, isExpired, MAX_ENVELOPE_BYTES, DEFAULT_TTL_SECONDS, FREE_TIER_STORAGE_BYTES } from "../src/queue-policy.mjs";

test("accepts a bounded ciphertext envelope with future expiry", () => {
  const now = Date.now();
  assert.equal(validateEnvelope({ id: "0123456789abcdef", ciphertext: new Uint8Array([1]), expiresAt: now + 1000 }, now), true);
});

test("rejects malformed IDs, empty ciphertext and expired records", () => {
  const now = Date.now();
  assert.throws(() => validateEnvelope({ id: "bad", ciphertext: new Uint8Array([1]), expiresAt: now + 1000 }, now));
  assert.throws(() => validateEnvelope({ id: "0123456789abcdef", ciphertext: new Uint8Array(), expiresAt: now + 1000 }, now));
  assert.throws(() => validateEnvelope({ id: "0123456789abcdef", ciphertext: new Uint8Array([1]), expiresAt: now }, now));
});

test("enforces the configured per-envelope ceiling", () => {
  const now = Date.now();
  assert.throws(() => validateEnvelope({ id: "0123456789abcdef", ciphertext: new Uint8Array(MAX_ENVELOPE_BYTES + 1), expiresAt: now + 1000 }, now), RangeError);
});

test("expiry helper and capacity constants are explicit", () => {
  assert.equal(isExpired(Date.now() - 1), true);
  assert.equal(DEFAULT_TTL_SECONDS, 7 * 24 * 60 * 60);
  assert.equal(FREE_TIER_STORAGE_BYTES, 10 * 1024 * 1024 * 1024);
});
