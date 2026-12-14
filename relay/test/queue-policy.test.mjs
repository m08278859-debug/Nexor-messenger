import test from "node:test";
import assert from "node:assert/strict";
import {
  FREE_TIER_STORAGE_BYTES,
  MAX_ENVELOPE_BYTES,
  DEFAULT_TTL_SECONDS,
  validateEnvelope,
  isExpired
} from "../src/queue-policy.mjs";

test("free storage allowance is capped at 10 GiB", () => {
  assert.equal(FREE_TIER_STORAGE_BYTES, 10 * 1024 ** 3);
});

test("accepts a valid opaque ciphertext envelope", () => {
  assert.equal(validateEnvelope({
    id: "0123456789abcdef",
    ciphertext: new Uint8Array([1, 2, 3]),
    expiresAt: Date.now() + DEFAULT_TTL_SECONDS * 1000
  }), true);
});

test("rejects plaintext-shaped or invalid envelope input", () => {
  assert.throws(() => validateEnvelope({
    id: "short",
    ciphertext: new Uint8Array([1]),
    expiresAt: Date.now() + 1000
  }));
  assert.throws(() => validateEnvelope({
    id: "0123456789abcdef",
    ciphertext: new Uint8Array(0),
    expiresAt: Date.now() + 1000
  }));
});

test("rejects envelopes larger than the per-object limit", () => {
  assert.throws(() => validateEnvelope({
    id: "0123456789abcdef",
    ciphertext: new Uint8Array(MAX_ENVELOPE_BYTES + 1),
    expiresAt: Date.now() + 1000
  }), RangeError);
});

test("expired envelopes are recognized", () => {
  assert.equal(isExpired(Date.now() - 1), true);
  assert.equal(isExpired(Date.now() + 10000), false);
});
