import test from "node:test";
import assert from "node:assert/strict";
import { createP2PFirstFallback } from "../src/p2p-first-fallback.mjs";

function store() {
  const values = new Map();
  return {
    values,
    async putEnvelope(e) { values.set(e.id, e); return { id: e.id }; },
    async getEnvelope(id) { return values.get(id) ?? null; },
    async deleteEnvelope(id) { values.delete(id); }
  };
}
const envelope = { id: "0123456789abcdef", ciphertext: new Uint8Array([1,2]), expiresAt: Date.now()+60000 };

test("uses P2P first and never writes cloud storage on direct success", async () => {
  const fallback = store(), policy = createP2PFirstFallback({ fallbackStorage: fallback });
  const result = await policy.deliver({ envelope, tryP2P: async () => ({ delivered: true }) });
  assert.equal(result.route, "p2p");
  assert.equal(fallback.values.size, 0);
});

test("queues ciphertext only when P2P delivery is unavailable", async () => {
  const fallback = store(), policy = createP2PFirstFallback({ fallbackStorage: fallback });
  const result = await policy.deliver({ envelope, tryP2P: async () => ({ delivered: false }) });
  assert.equal(result.queued, true);
  assert.equal(result.route, "fallback-storage");
  assert.equal(fallback.values.has(envelope.id), true);
});

test("deletes fallback copy only after receipt verification", async () => {
  const fallback = store(), policy = createP2PFirstFallback({ fallbackStorage: fallback });
  await fallback.putEnvelope(envelope);
  await assert.rejects(policy.acknowledgeAfterRecipientPersists(envelope.id, async () => false));
  assert.equal(fallback.values.has(envelope.id), true);
  await policy.acknowledgeAfterRecipientPersists(envelope.id, async () => true);
  assert.equal(fallback.values.has(envelope.id), false);
});
