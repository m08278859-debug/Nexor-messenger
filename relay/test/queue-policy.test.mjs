import test from "node:test";
import assert from "node:assert/strict";
import { validateEnvelope, validateDeliveryWindow, isDeliveryDue, isExpired, MAX_ENVELOPE_BYTES, DEFAULT_TTL_SECONDS, FREE_TIER_STORAGE_BYTES } from "../src/queue-policy.mjs";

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


test("scheduled envelopes are hidden until their delivery time", () => {
  const now = 1_800_000_000_000;
  assert.equal(validateDeliveryWindow({ scheduledAt: now + 60_000, expiresAt: now + 86_400_000 }, now), true);
  assert.equal(isDeliveryDue(now + 60_000, now), false);
  assert.equal(isDeliveryDue(now + 60_000, now + 60_000), true);
});

test("rejects schedules before now or at/after expiry", () => {
  const now = 1_800_000_000_000;
  assert.throws(() => validateDeliveryWindow({ scheduledAt: now - 120_000, expiresAt: now + 86_400_000 }, now));
  assert.throws(() => validateDeliveryWindow({ scheduledAt: now + 86_400_000, expiresAt: now + 86_400_000 }, now));
});


test("fixed-window limiter blocks excess requests and resets after the window", async () => {
  const { createFixedWindowRateLimiter } = await import("../src/queue-policy.mjs");
  let clock = 1_800_000_000_000;
  const allow = createFixedWindowRateLimiter({ limit: 2, windowMs: 1_000, maxKeys: 4, now: () => clock });
  assert.equal(allow("user-a"), true);
  assert.equal(allow("user-a"), true);
  assert.equal(allow("user-a"), false);
  clock += 1_000;
  assert.equal(allow("user-a"), true);
});

test("fixed-window limiter bounds memory for many distinct keys", async () => {
  const { createFixedWindowRateLimiter } = await import("../src/queue-policy.mjs");
  const allow = createFixedWindowRateLimiter({ limit: 1, windowMs: 60_000, maxKeys: 3, now: () => 1_800_000_000_000 });
  assert.equal(allow("a"), true);
  assert.equal(allow("b"), true);
  assert.equal(allow("c"), true);
  assert.equal(allow("d"), true);
  assert.equal(allow("d"), false);
});
