import test from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import {
  planStoragePlacement,
  MIN_NODE_QUOTA_BYTES,
  MAX_NODE_QUOTA_BYTES
} from "../src/storage-node-pool.mjs";

const now = 1_800_000_000_000;
const node = (nodeId, usedBytes = 0, quotaBytes = MIN_NODE_QUOTA_BYTES, overrides = {}) => ({
  nodeId, role: "USER", enabled: true, status: "online", quotaBytes, usedBytes, heartbeatAt: now, ...overrides
});

test("places a payload on one opted-in node when capacity is sufficient", () => {
  const plan = planStoragePlacement([node("node00001")], 4096, now);
  assert.deepEqual(plan, {
    requiredBytes: 4096,
    allocations: [{ nodeId: "node00001", role: "USER", bytes: 4096 }]
  });
});

test("splits a payload across multiple nodes and never exceeds their free capacity", () => {
  const plan = planStoragePlacement([
    node("node00001", MIN_NODE_QUOTA_BYTES - 1024),
    node("node00002", MIN_NODE_QUOTA_BYTES - 2048)
  ], 3072, now);
  assert.deepEqual(plan.allocations, [
    { nodeId: "node00002", role: "USER", bytes: 2048 },
    { nodeId: "node00001", role: "USER", bytes: 1024 }
  ]);
});

test("returns no partial plan when the community pool is too small", () => {
  assert.equal(planStoragePlacement([node("node00001", MIN_NODE_QUOTA_BYTES - 10)], 11, now), null);
});

test("ignores opted-out, offline, stale, future-heartbeat and invalid-quota nodes", () => {
  const nodes = [
    node("node00001", 0, MIN_NODE_QUOTA_BYTES, { enabled: false }),
    node("node00002", 0, MIN_NODE_QUOTA_BYTES, { status: "offline" }),
    node("node00003", 0, MIN_NODE_QUOTA_BYTES, { heartbeatAt: now - 90_001 }),
    node("node00004", 0, MIN_NODE_QUOTA_BYTES, { heartbeatAt: now + 1 }),
    node("node00005", 0, MIN_NODE_QUOTA_BYTES - 1),
    node("node00006", 0, MAX_NODE_QUOTA_BYTES + 1, { role: "ADMIN" })
  ];
  assert.equal(planStoragePlacement(nodes, 1, now), null);
});

test("prefers lower utilization and enforces role-specific quotas", () => {
  const plan = planStoragePlacement([
    node("node00001", MIN_NODE_QUOTA_BYTES / 2),
    node("node00002", 0)
  ], 100, now);
  assert.equal(plan.allocations[0].nodeId, "node00002");
  assert.equal(MIN_NODE_QUOTA_BYTES, 1024 ** 3);
  assert.equal(MAX_NODE_QUOTA_BYTES, Number.MAX_SAFE_INTEGER);
});

test("rejects invalid payload sizes", () => {
  assert.throws(() => planStoragePlacement([], 0, now), RangeError);
  assert.throws(() => planStoragePlacement([], Number.MAX_SAFE_INTEGER + 1, now), RangeError);
});

test("ordinary users are limited to exactly one GiB while elevated roles may contribute more", () => {
  const ordinaryTooSmall = node("node00007", 0, MIN_NODE_QUOTA_BYTES - 1);
  const ordinaryTooLarge = node("node00008", 0, MIN_NODE_QUOTA_BYTES + 1);
  const moderator = node("node00009", 0, 8 * 1024 ** 3, { role: "MODERATOR" });
  const admin = node("node00010", 0, 12 * 1024 ** 3, { role: "ADMIN" });
  const plan = planStoragePlacement([
    ordinaryTooSmall, ordinaryTooLarge, moderator, admin
  ], 20 * 1024 ** 3, now);
  assert.deepEqual(plan.allocations, [
    { nodeId: "node00010", role: "ADMIN", bytes: 12 * 1024 ** 3 },
    { nodeId: "node00009", role: "MODERATOR", bytes: 8 * 1024 ** 3 }
  ]);
});

test("rejects unknown elevated role labels", () => {
  assert.equal(planStoragePlacement([
    node("node00011", 0, 4 * 1024 ** 3, { role: "SUPERUSER" })
  ], 1, now), null);
});


test("simulates sender delivery through unrelated nodes, split storage, recipient retrieval and acknowledged cleanup", () => {
  const senderId = "sender-user";
  const recipientId = "recipient-user";
  const storageNodes = [
    node("unrelated-node-a", MIN_NODE_QUOTA_BYTES - 12),
    node("unrelated-node-b", MIN_NODE_QUOTA_BYTES - 12)
  ];
  const ciphertext = Buffer.from("opaque-encrypted-message");
  const plan = planStoragePlacement(storageNodes, ciphertext.length, now);
  assert.ok(plan);
  assert.equal(plan.allocations.every((allocation) => allocation.nodeId !== senderId &&
    allocation.nodeId !== recipientId), true);

  const physicalStores = new Map(storageNodes.map((item) => [item.nodeId, new Map()]));
  const expectedHash = createHash("sha256").update(ciphertext).digest("hex");
  let offset = 0;
  for (const allocation of plan.allocations) {
    const part = ciphertext.subarray(offset, offset + allocation.bytes);
    const blockId = createHash("sha256").update(part).digest("hex");
    physicalStores.get(allocation.nodeId).set(blockId, Buffer.from(part));
    offset += allocation.bytes;
  }
  assert.equal(offset, ciphertext.length);

  // The recipient is offline while encrypted blocks remain on two unrelated phones.
  let recipientOnline = false;
  assert.equal(recipientOnline, false);
  assert.equal([...physicalStores.values()].reduce((total, store) => total + store.size, 0), 2);

  recipientOnline = true;
  assert.equal(recipientOnline, true);
  const retrievedParts = [];
  for (const allocation of plan.allocations) {
    const stored = [...physicalStores.get(allocation.nodeId).values()][0];
    retrievedParts.push(stored);
  }
  const reassembled = Buffer.concat(retrievedParts);
  assert.equal(createHash("sha256").update(reassembled).digest("hex"), expectedHash);
  // Only after recipient persistence acknowledgement are temporary replicas deleted.
  const recipientPersisted = true;
  if (recipientPersisted) {
    for (const store of physicalStores.values()) store.clear();
  }
  assert.equal([...physicalStores.values()].every((store) => store.size === 0), true);
});
